package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.audio.Channel;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.os.ClipAudio;
import dev.migzu.handyphone.client.phone.PhoneSounds;
import dev.migzu.handyphone.clip.HpClip;
import io.github.jaredmdobson.concentus.OpusDecoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CompletableFuture;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/**
 * O som de um clipe tocando no celular (1.6 C), pelo motor de som do jogo: o Opus é decodificado (Concentus) e entregue como um fluxo
 * ({@code handyphone:clip.audio}, marcado como {@code stream} no {@code sounds.json}; o arquivo de lá nunca é lido, o Fabric pega o fluxo
 * daqui; no NeoForge, pelo {@code getStream} de {@link Playing}). Sem posição (relativo ao ouvinte), categoria Geral (MASTER, como o {@code SimpleSoundInstance.forUI} do 1.21.1, que não tem a Interface), volume do celular. O jogo lê o fluxo adiantado (até 4 s), então o relógio
 * do vídeo conta a partir do momento em que o canal começou a tocar ({@code Channel.play}), não do que foi lido.
 */
public final class ClipAudioOut implements ClipAudio {
	public static final ClipAudioOut INSTANCE = new ClipAudioOut();
	/** Mensagens de voz (1.7): o mesmo caminho do som dos clipes, numa saída própria (o PhoneOS já entrega o PCM decodificado). */
	public static final ClipAudioOut VOICE = new ClipAudioOut();
	public static final dev.migzu.handyphone.client.os.VoiceAudio VOICE_AUDIO = new dev.migzu.handyphone.client.os.VoiceAudio() {
		@Override
		public void play(short[] mono) {
			short[] stereo = new short[mono.length * 2];
			for (int i = 0; i < mono.length; i++) {
				stereo[2 * i] = mono[i];
				stereo[2 * i + 1] = mono[i];
			}
			VOICE.playPcm(stereo);
		}

		@Override
		public void stop() {
			VOICE.stop();
		}

		@Override
		public long positionMs() {
			return VOICE.positionMs();
		}
	};
	/** Toques deste computador (1.7): outra saída, para não cortar uma mensagem de voz nem o som de um clipe. */
	public static final ClipAudioOut TONE = new ClipAudioOut();
	public static final dev.migzu.handyphone.client.os.ToneAudio TONE_AUDIO = new dev.migzu.handyphone.client.os.ToneAudio() {
		@Override
		public void play(dev.migzu.handyphone.client.os.LocalTones.Pcm pcm, boolean loop) {
			TONE.playPcm(pcm.samples(), new AudioFormat(pcm.rate(), 16, pcm.channels(), true, false), loop, PhoneSounds.volume());
		}

		@Override
		public void stop() {
			TONE.stop();
		}

		@Override
		public boolean playing() {
			return TONE.current != null;
		}
	};
	private static final AudioFormat FORMAT = new AudioFormat(48_000, 16, 2, true, false);
	/** Volume geral de mídia do celular (1.7: clipes, mensagens de voz e música), 0 a 1; os toques seguem o volume do celular. */
	public static volatile float mediaVolume = 0.7f;

	private volatile Playing current;
	/** O pedido de tocar mais recente (o som é decodificado fora da thread do jogo; um pedido mais novo ou parar descarta o anterior). */
	private volatile Object request;
	/** Decodifica o Opus fora da thread do jogo e da trava do celular (um clipe hostil não pode travar o jogo de quem o abre). */
	private static final java.util.concurrent.ExecutorService DECODER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HandyPhone-ClipSound");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY - 1);
		return t;
	});
	/** O último clipe decodificado (pausar e voltar a tocar não decodifica de novo). */
	private byte[] decodedFor;
	private short[] decoded;

	private ClipAudioOut() {
	}

	/** Um som de clipe tocando: o fluxo e quando o canal começou de fato. */
	public static final class Playing extends AbstractSoundInstance implements TickableSoundInstance {
		final long fromMs;
		final short[] pcm;
		final int fromFrame;
		volatile Channel channel;
		volatile long startNanos;
		final AudioFormat format;
		final boolean loop;
		final boolean media;

		Playing(short[] pcm, long fromMs) {
			this(pcm, fromMs, FORMAT, false, -1f);
		}

		Playing(short[] pcm, long fromMs, AudioFormat format, boolean loop, float volume) {
			super(new ResourceLocation(HandyPhoneCore.MOD_ID, "clip.audio"), SoundSource.MASTER, RandomSource.create());
			this.pcm = pcm;
			this.format = format;
			this.loop = loop;
			this.fromMs = fromMs;
			this.fromFrame = (int) Math.min(pcm.length / 2, fromMs * 48);
			this.relative = true;
			this.attenuation = SoundInstance.Attenuation.NONE;
			this.media = volume < 0;
			this.volume = media ? mediaVolume : volume;
		}

		/** Mídia (clipe, mensagem de voz): o volume de mídia do celular, relido a cada tick pelo jogo (1.8.1: as teclas da lateral
		 * mudam o som que já está tocando). Toque deste computador: o volume fixo de quando começou. */
		@Override
		public float getVolume() {
			return media ? mediaVolume : volume;
		}

		@Override
		public boolean isStopped() {
			return false;
		}

		@Override
		public void tick() {
		}

		/**
		 * O fluxo deste som, no lugar do arquivo do {@code sounds.json}. O Minecraft 1.21.1 puro não tem como entregar um fluxo próprio: cada
		 * carregador acrescenta o seu método ao {@code SoundInstance}, e este módulo não pode citar nenhum. Por isso sem {@code @Override}: no
		 * NeoForge este método substitui o {@code SoundInstance.getStream} (mesma assinatura); um Fabric 1.21.1 chama {@link #getAudioStream}.
		 */
		public CompletableFuture<AudioStream> getStream(SoundBufferLibrary soundBuffers, Sound sound, boolean looping) {
			return CompletableFuture.completedFuture(new Stream(pcm, fromFrame, format, loop));
		}

		/** O mesmo, com a assinatura do Fabric API 1.21.1 ({@code FabricSoundInstance.getAudioStream}). */
		public CompletableFuture<AudioStream> getAudioStream(SoundBufferLibrary loader, ResourceLocation id, boolean repeat) {
			return CompletableFuture.completedFuture(new Stream(pcm, fromFrame, format, loop));
		}
	}

	/** O PCM (16 bits, estéreo, little-endian) entregue em pedaços; {@code null} no fim. */
	private static final class Stream implements AudioStream {
		private final short[] pcm;
		private final AudioFormat format;
		private final int channels;
		private final boolean loop;
		private int frame;

		Stream(short[] pcm, int fromFrame, AudioFormat format, boolean loop) {
			this.pcm = pcm;
			this.frame = fromFrame;
			this.format = format;
			this.channels = Math.max(1, format.getChannels());
			this.loop = loop;
		}

		@Override
		public AudioFormat getFormat() {
			return format;
		}

		@Override
		public ByteBuffer read(int size) {
			int total = pcm.length / channels;
			if (frame >= total) {
				// Em laço (o toque de uma ligação), recomeça do início até alguém parar o som.
				if (!loop || total == 0) {
					return null;
				}
				frame = 0;
			}
			int frames = Math.max(1, Math.min(total - frame, size / (2 * channels)));
			ByteBuffer out = ByteBuffer.allocateDirect(frames * 2 * channels).order(ByteOrder.LITTLE_ENDIAN);
			for (int i = frame * channels; i < (frame + frames) * channels; i++) {
				out.putShort(pcm[i]);
			}
			frame += frames;
			out.flip();
			return out;
		}

		@Override
		public void close() {
		}
	}

	@Override
	public void play(byte[] clip, HpClip.Index index, long fromMs) {
		stop();
		Object me = new Object();
		request = me;
		long asked = System.nanoTime();
		DECODER.execute(() -> {
			short[] pcm;
			try {
				pcm = decode(clip, index);
			} catch (Throwable e) {
				HandyPhoneCore.LOGGER.debug("HandyPhone: couldn't decode the sound of a clip", e);
				return;
			}
			if (request != me) {
				return;
			}
			// O vídeo andou pelo relógio do celular enquanto o som era decodificado: o som começa de onde o vídeo está.
			Playing playing = new Playing(pcm, fromMs + (System.nanoTime() - asked) / 1_000_000L);
			Minecraft mc = Minecraft.getInstance();
			mc.execute(() -> {
				if (request == me) {
					current = playing;
					mc.getSoundManager().play(playing);
				}
			});
		});
	}

	/** Toca PCM estéreo já pronto, desde o começo (mensagens de voz). */
	private void playPcm(short[] pcm) {
		playPcm(pcm, FORMAT, false, -1f);
	}

	/** Toca PCM já pronto, no formato dado, desde o começo; {@code loop} = recomeça no fim até parar (toques); {@code volume} &lt; 0 = mídia. */
	private void playPcm(short[] pcm, AudioFormat format, boolean loop, float volume) {
		stop();
		Object me = new Object();
		request = me;
		Playing playing = new Playing(pcm, 0, format, loop, volume);
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (request == me) {
				current = playing;
				mc.getSoundManager().play(playing);
			}
		});
	}

	/** O volume que o jogo lê agora do som tocando nesta saída; -1 sem som (para os testes). */
	public float playingVolume() {
		Playing playing = current;
		return playing == null ? -1f : playing.getVolume();
	}

	@Override
	public void stop() {
		request = null;
		Playing playing = current;
		current = null;
		if (playing != null) {
			Minecraft mc = Minecraft.getInstance();
			mc.execute(() -> mc.getSoundManager().stop(playing));
		}
	}

	@Override
	public long positionMs() {
		Playing playing = current;
		if (playing == null || playing.startNanos == 0) {
			return -1;
		}
		return playing.fromMs + (System.nanoTime() - playing.startNanos) / 1_000_000L;
	}

	/** Gancho: o jogo configurou o canal de um som (thread de som). */
	public static void onChannel(SoundInstance instance, Channel channel) {
		if (instance instanceof Playing playing) {
			playing.channel = channel;
		}
	}

	/** Gancho: um canal começou a tocar (thread de som). */
	public static void onChannelPlay(Channel channel) {
		for (ClipAudioOut out : new ClipAudioOut[] {INSTANCE, VOICE, TONE}) {
			Playing playing = out.current;
			if (playing != null && playing.channel == channel && playing.startNanos == 0) {
				playing.startNanos = System.nanoTime();
			}
		}
	}

	/** O som do clipe inteiro, estéreo 48 kHz, já sem o pré-skip (decodificado uma vez por clipe). */
	private synchronized short[] decode(byte[] clip, HpClip.Index index) throws Exception {
		if (decodedFor == clip && decoded != null) {
			return decoded;
		}
		HpClip.Info info = index.info();
		OpusDecoder decoder = new OpusDecoder(48_000, 2);
		// Do tamanho da duração conferida (o som bate com ela, ± 200 ms), não do número de pacotes: 1500 pacotes minúsculos pediriam 35 MB.
		int cap = (int) Math.min(Integer.MAX_VALUE - 16, ((long) info.durationMs() + 500) * 48 * 2 + (long) info.preSkip() * 2 + 5760L * 2);
		short[] all = new short[cap];
		int written = 0;
		for (int i = 0; i < index.packetSize().length && written + 5760 * 2 <= cap; i++) {
			written += decoder.decode(clip, index.packetOffset()[i], index.packetSize()[i], all, written, 5760, false) * 2;
		}
		int skip = Math.min(written, info.preSkip() * 2);
		decoded = java.util.Arrays.copyOfRange(all, skip, written);
		decodedFor = clip;
		return decoded;
	}

	/** Decodifica um toque OGG deste computador (1.7) com o decodificador do jogo (no 1.20.1, o {@code OggAudioStream}, PCM de 16 bits). */
	public static dev.migzu.handyphone.client.os.LocalTones.Pcm decodeOgg(java.io.InputStream in, int maxSamples) throws Exception {
		try (com.mojang.blaze3d.audio.OggAudioStream stream = new com.mojang.blaze3d.audio.OggAudioStream(in)) {
			int channels = stream.getFormat().getChannels();
			int rate = Math.round(stream.getFormat().getSampleRate());
			it.unimi.dsi.fastutil.shorts.ShortArrayList out = new it.unimi.dsi.fastutil.shorts.ShortArrayList();
			while (out.size() < maxSamples) {
				ByteBuffer chunk = stream.read(64 * 1024);
				if (chunk == null || !chunk.hasRemaining()) {
					break;
				}
				java.nio.ShortBuffer pcm = chunk.order(ByteOrder.nativeOrder()).asShortBuffer();
				while (pcm.hasRemaining() && out.size() < maxSamples) {
					out.add(pcm.get());
				}
			}
			return new dev.migzu.handyphone.client.os.LocalTones.Pcm(out.toShortArray(), channels, rate);
		}
	}
}
