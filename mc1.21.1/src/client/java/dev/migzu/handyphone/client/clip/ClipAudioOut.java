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
	private static final AudioFormat FORMAT = new AudioFormat(48_000, 16, 2, true, false);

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
	public static final class Playing extends AbstractSoundInstance {
		final long fromMs;
		final short[] pcm;
		final int fromFrame;
		volatile Channel channel;
		volatile long startNanos;

		Playing(short[] pcm, long fromMs) {
			super(ResourceLocation.fromNamespaceAndPath(HandyPhoneCore.MOD_ID, "clip.audio"), SoundSource.MASTER, RandomSource.create());
			this.pcm = pcm;
			this.fromMs = fromMs;
			this.fromFrame = (int) Math.min(pcm.length / 2, fromMs * 48);
			this.relative = true;
			this.attenuation = SoundInstance.Attenuation.NONE;
			this.volume = PhoneSounds.volume();
		}

		/**
		 * O fluxo deste som, no lugar do arquivo do {@code sounds.json}. O Minecraft 1.21.1 puro não tem como entregar um fluxo próprio: cada
		 * carregador acrescenta o seu método ao {@code SoundInstance}, e este módulo não pode citar nenhum. Por isso sem {@code @Override}: no
		 * NeoForge este método substitui o {@code SoundInstance.getStream} (mesma assinatura); um Fabric 1.21.1 chama {@link #getAudioStream}.
		 */
		public CompletableFuture<AudioStream> getStream(SoundBufferLibrary soundBuffers, Sound sound, boolean looping) {
			return CompletableFuture.completedFuture(new Stream(pcm, fromFrame));
		}

		/** O mesmo, com a assinatura do Fabric API 1.21.1 ({@code FabricSoundInstance.getAudioStream}). */
		public CompletableFuture<AudioStream> getAudioStream(SoundBufferLibrary loader, ResourceLocation id, boolean repeat) {
			return CompletableFuture.completedFuture(new Stream(pcm, fromFrame));
		}
	}

	/** O PCM (16 bits, estéreo, little-endian) entregue em pedaços; {@code null} no fim. */
	private static final class Stream implements AudioStream {
		private final short[] pcm;
		private int frame;

		Stream(short[] pcm, int fromFrame) {
			this.pcm = pcm;
			this.frame = fromFrame;
		}

		@Override
		public AudioFormat getFormat() {
			return FORMAT;
		}

		@Override
		public ByteBuffer read(int size) {
			int total = pcm.length / 2;
			if (frame >= total) {
				return null;
			}
			int frames = Math.max(1, Math.min(total - frame, size / 4));
			ByteBuffer out = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN);
			for (int i = 0; i < frames; i++) {
				out.putShort(pcm[2 * (frame + i)]);
				out.putShort(pcm[2 * (frame + i) + 1]);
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
		Playing playing = INSTANCE.current;
		if (playing != null && playing.channel == channel && playing.startNanos == 0) {
			playing.startNanos = System.nanoTime();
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
}
