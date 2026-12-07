package dev.migzu.handyphone.client.clip;

import dev.migzu.handyphone.HandyPhoneCore;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.mojang.blaze3d.audio.OggAudioStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Mistura o som do jogo de uma gravação (1.6 B) em estéreo a 48 kHz, como o jogo tocaria: decodifica os mesmos OGG (o decodificador do
 * próprio jogo, {@code JOrbisAudioStream}) e aplica volume e tom (o tom muda a velocidade, como no OpenAL), atenuação linear até o alcance
 * do som e o lado pela posição em relação ao ouvinte (lei de potência constante). Sons relativos ao ouvinte (interface, música) entram sem
 * posição; arquivos estéreo (música, discos) mantêm os dois canais. É uma aproximação: sem reverberação de mods de som e sem efeito Doppler.
 * Roda fora da thread de renderização, ao parar a gravação.
 */
final class ClipAudioMix {
	static final int RATE = 48_000;
	/** A mistura é feita em blocos de 10 ms (estado do som e do ouvinte constantes dentro do bloco). */
	private static final int BLOCK = RATE / 100;
	/** Maior trecho de um OGG decodificado (em segundos): um som longo que começou antes da gravação é lido só até onde precisa. */
	private static final int MAX_DECODE_SECONDS = 600;

	private ClipAudioMix() {
	}

	/** Um OGG decodificado: amostras intercaladas em −1..1. */
	private record Pcm(float[] samples, int channels, float rate) {
		int frames() {
			return samples.length / channels;
		}
	}

	/** O som da gravação, intercalado (esquerdo, direito), {@code durationMs} de comprimento. */
	static short[] mix(ClipSounds.Session session, List<ClipVoice.Chunk> voices, int durationMs, ResourceManager resources) {
		int frames = (int) ((long) durationMs * RATE / 1000);
		float[] left = new float[frames], right = new float[frames];
		Map<ResourceLocation, Pcm> cache = new HashMap<>();
		long t0 = session.startNanos();
		for (ClipSounds.Track track : session.tracks()) {
			try {
				mixTrack(track, t0, frames, left, right, session.listener(), resources, cache);
			} catch (Exception | LinkageError e) {
				HandyPhoneCore.LOGGER.debug("HandyPhone: couldn't mix {} into a clip", track.file, e);
			}
		}
		mixVoices(voices, t0, frames, left, right, session.listener());
		short[] out = new short[frames * 2];
		for (int i = 0; i < frames; i++) {
			out[2 * i] = toShort(left[i]);
			out[2 * i + 1] = toShort(right[i]);
		}
		return out;
	}

	private static short toShort(float v) {
		// Limite suave: muitos sons juntos não "estouram" de forma áspera.
		float s = v > 1f || v < -1f ? (float) Math.tanh(v) : v;
		return (short) Math.round(Math.max(-1f, Math.min(1f, s)) * 32767f);
	}

	private static void mixTrack(ClipSounds.Track track, long t0, int frames, float[] left, float[] right, List<ClipSounds.Listener> listener,
		ResourceManager resources, Map<ResourceLocation, Pcm> cache) throws Exception {
		long start = track.startNanos, end = track.endNanos;
		int from = (int) Math.max(0, (start - t0) * RATE / 1_000_000_000L);
		int to = end == Long.MAX_VALUE ? frames : (int) Math.min(frames, Math.max(0, (end - t0) * RATE / 1_000_000_000L));
		if (from >= to) {
			return;
		}
		List<ClipSounds.State> states = track.states();
		// Quanto do som já tinha tocado quando a gravação começou (sons que já tocavam: música, chuva, laços).
		double alreadySeconds = Math.max(0, (t0 - start) / 1e9);
		Pcm pcm = cache.get(track.file);
		if (pcm == null) {
			pcm = decode(resources, track.file);
			cache.put(track.file, pcm);
		}
		if (pcm.frames() == 0) {
			return;
		}
		double pitch0 = states.get(0).pitch();
		double position = alreadySeconds * pcm.rate() * pitch0;
		int length = pcm.frames();
		if (!track.looping && position >= length) {
			return;
		}
		int stateIndex = 0, listenerIndex = 0;
		for (int block = from; block < to; block += BLOCK) {
			int blockEnd = Math.min(to, block + BLOCK);
			long blockNanos = t0 + (long) block * 1_000_000_000L / RATE;
			while (stateIndex + 1 < states.size() && states.get(stateIndex + 1).nanos() <= blockNanos) {
				stateIndex++;
			}
			while (listenerIndex + 1 < listener.size() && listener.get(listenerIndex + 1).nanos() <= blockNanos) {
				listenerIndex++;
			}
			ClipSounds.State state = states.get(stateIndex);
			float gainL, gainR;
			float volume = Math.max(0f, Math.min(1f, state.volume()));
			if (track.relative || listener.isEmpty()) {
				gainL = volume;
				gainR = volume;
			} else {
				ClipSounds.Listener ear = listener.get(listenerIndex);
				double dx = state.x() - ear.x(), dy = state.y() - ear.y(), dz = state.z() - ear.z();
				double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
				double attenuation = track.attenuated ? Math.max(0, 1 - distance / Math.max(1e-3, track.range)) : 1;
				// Lado: componente na direção "direita" do ouvinte, −1 (esquerda) a 1 (direita).
				// (Até 85% para um lado: totalmente de lado, o outro ouvido não fica mudo, o que soa estranho no fone.)
				double side = distance < 1e-3 ? 0 : 0.85 * (dx * ear.rx() + dy * ear.ry() + dz * ear.rz()) / distance;
				double angle = (side + 1) * Math.PI / 4;
				gainL = (float) (volume * attenuation * Math.min(1, Math.cos(angle) * Math.sqrt(2)));
				gainR = (float) (volume * attenuation * Math.min(1, Math.sin(angle) * Math.sqrt(2)));
			}
			double step = pcm.rate() * Math.max(0.5, Math.min(2.0, state.pitch())) / RATE;
			float[] s = pcm.samples();
			int ch = pcm.channels();
			for (int i = block; i < blockEnd; i++) {
				if (position >= length) {
					if (!track.looping) {
						return;
					}
					position %= length;
				}
				int a = (int) position;
				int b = a + 1 < length ? a + 1 : track.looping ? 0 : a;
				float frac = (float) (position - a);
				if (ch == 1 || !track.relative) {
					float va = mono(s, a, ch), vb = mono(s, b, ch);
					float v = va + (vb - va) * frac;
					left[i] += v * gainL;
					right[i] += v * gainR;
				} else {
					float la = s[a * ch], lb = s[b * ch], ra = s[a * ch + 1], rb = s[b * ch + 1];
					left[i] += (la + (lb - la) * frac) * gainL;
					right[i] += (ra + (rb - ra) * frac) * gainR;
				}
				position += step;
			}
		}
	}

	/** Um trecho chegando mais de tanto depois do fim do anterior da mesma pessoa é uma fala nova (a pessoa parou de falar). */
	private static final int NEW_PHRASE_FRAMES = RATE / 5;

	/**
	 * As vozes do Simple Voice Chat: a própria no centro; as dos outros com atenuação linear até o alcance da voz e o lado pela posição
	 * (como os sons). Os trechos de 20 ms chegam pela rede com atraso irregular: colocar cada um no instante em que chegou deixava buracos e
	 * sobreposições (voz "robótica" e craquelada, achado do Migzu no teste com dois clientes). Como o SVC faz ao tocar, os trechos de cada
	 * pessoa são colados um depois do outro; só uma pausa de verdade (mais de 200 ms sem nada) recomeça no instante em que chegou.
	 */
	private static void mixVoices(List<ClipVoice.Chunk> voices, long t0, int frames, float[] left, float[] right, List<ClipSounds.Listener> listener) {
		int listenerIndex = 0;
		java.util.Map<Object, Integer> cursor = new java.util.HashMap<>();
		for (ClipVoice.Chunk chunk : voices) {
			int arrived = (int) ((chunk.nanos() - t0) * RATE / 1_000_000_000L);
			Object who = chunk.own() ? "me" : chunk.speaker();
			Integer end = cursor.get(who);
			int at = end != null && arrived - end < NEW_PHRASE_FRAMES && arrived - end > -NEW_PHRASE_FRAMES ? end : arrived;
			cursor.put(who, at + chunk.pcm().length);
			if (at >= frames || at + chunk.pcm().length <= 0) {
				continue;
			}
			float gainL = 0.8f, gainR = 0.8f;
			if (!chunk.own() && !listener.isEmpty()) {
				while (listenerIndex + 1 < listener.size() && listener.get(listenerIndex + 1).nanos() <= chunk.nanos()) {
					listenerIndex++;
				}
				while (listenerIndex > 0 && listener.get(listenerIndex).nanos() > chunk.nanos()) {
					listenerIndex--;
				}
				ClipSounds.Listener ear = listener.get(listenerIndex);
				double dx = chunk.x() - ear.x(), dy = chunk.y() - ear.y(), dz = chunk.z() - ear.z();
				double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
				double attenuation = Math.max(0, 1 - distance / Math.max(1, chunk.distance()));
				double side = distance < 1e-3 ? 0 : 0.85 * (dx * ear.rx() + dy * ear.ry() + dz * ear.rz()) / distance;
				double angle = (side + 1) * Math.PI / 4;
				gainL = (float) (attenuation * Math.min(1, Math.cos(angle) * Math.sqrt(2)));
				gainR = (float) (attenuation * Math.min(1, Math.sin(angle) * Math.sqrt(2)));
			}
			short[] pcm = chunk.pcm();
			for (int i = 0; i < pcm.length; i++) {
				int o = at + i;
				if (o < 0 || o >= frames) {
					continue;
				}
				float v = pcm[i] / 32768f;
				left[o] += v * gainL;
				right[o] += v * gainR;
			}
		}
	}

	private static float mono(float[] s, int frame, int channels) {
		if (channels == 1) {
			return s[frame];
		}
		return (s[frame * channels] + s[frame * channels + 1]) * 0.5f;
	}

	private static Pcm decode(ResourceManager resources, ResourceLocation file) throws Exception {
		// O 1.20.1 não tem o JOrbisAudioStream (amostras em float): o OggAudioStream entrega PCM de 16 bits na ordem da máquina, lido em pedaços
		// até o fim (ou o teto).
		try (InputStream in = resources.open(file); OggAudioStream stream = new OggAudioStream(in)) {
			int channels = stream.getFormat().getChannels();
			float rate = stream.getFormat().getSampleRate();
			long max = (long) (MAX_DECODE_SECONDS * rate * channels);
			FloatArrayList samples = new FloatArrayList();
			while (samples.size() < max) {
				ByteBuffer chunk = stream.read(64 * 1024);
				if (!chunk.hasRemaining()) {
					break;
				}
				ShortBuffer pcm = chunk.order(ByteOrder.nativeOrder()).asShortBuffer();
				while (pcm.hasRemaining() && samples.size() < max) {
					samples.add(pcm.get() / 32768f);
				}
			}
			return new Pcm(samples.toFloatArray(), Math.max(1, channels), rate);
		}
	}
}
