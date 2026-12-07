package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.clip.HpClip;
import java.nio.ByteBuffer;
import java.util.List;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL32;

/**
 * Grava os quadros de um clipe (1.6 B), versão do Minecraft 1.21.1 (OpenGL direto), do mesmo ponto do quadro que a foto e o visor (mundo
 * desenhado, sem a mão e sem a interface; ver {@code PhoneCameraSource}): o quadro inteiro é reduzido na placa de vídeo
 * ({@code glBlitFramebuffer} linear) para cerca de 320x180 e lido de forma assíncrona, num anel de 3 buffers de leitura (PBO) com uma cerca
 * ({@code glFenceSync}) cada, a 20 quadros por segundo: o {@code glReadPixels} só agenda a cópia, e o buffer é lido num quadro seguinte, quando
 * a cerca diz que a placa terminou. Sem buffer livre ou com o codificador atrasado, o quadro é pulado; nada espera a placa nem a CPU. Tudo
 * aqui roda na thread de renderização, menos {@link ClipEncoder} e {@link #stop}.
 */
public final class ClipCapture {
	public static final ClipCapture INSTANCE = new ClipCapture();

	public static final int FPS = 20;
	/** Tamanho máximo do clipe (decisão do Migzu: 320x180). */
	public static final int MAX_W = 320, MAX_H = 180;
	private static final long INTERVAL_NANOS = 1_000_000_000L / FPS;
	private static final int RING = 3;
	private static final int GL_READ_FRAMEBUFFER = 0x8CA8, GL_DRAW_FRAMEBUFFER = 0x8CA9;
	private static final int GL_COLOR_BUFFER_BIT = 0x4000, GL_LINEAR = 0x2601;
	private static final int GL_PIXEL_PACK_BUFFER = 0x88EB, GL_STREAM_READ = 0x88E1, GL_READ_ONLY = 0x88B8;
	private static final int GL_RGBA = 0x1908, GL_UNSIGNED_BYTE = 0x1401, GL_PACK_ALIGNMENT = 0x0D05;

	/** Só para medições: recebe uma cópia de cada quadro cru (RGBA de baixo para cima), na thread do codificador. Null = nada. */
	public static volatile java.util.function.Consumer<byte[]> rawSink;

	private volatile boolean recording;
	/** Os recursos do jogo (para ler os OGG ao misturar), guardados na thread de renderização ao começar. */
	private volatile net.minecraft.server.packs.resources.ResourceManager resources;
	private long startNanos;
	private long nextIndex;
	private ClipEncoder encoder;

	/** O alvo pequeno da redução e o anel de leitura; só a thread de renderização mexe. */
	private TextureTarget small;
	private final int[] pbo = new int[RING];
	private final long[] fence = new long[RING];
	/** De cada vaga em uso: a ordem em que foi pedida, o instante do quadro e o codificador da gravação que a pediu. */
	private final long[] order = new long[RING];
	private final int[] timeMs = new int[RING];
	private final ClipEncoder[] owner = new ClipEncoder[RING];
	private long orderCounter;
	private int width, height, sourceW, sourceH;

	// Medição.
	public volatile long captures, captureNanos, readbackNanos, droppedRing, droppedPool, lastFrames;

	private ClipCapture() {
	}

	public boolean recording() {
		return recording;
	}

	/** O clipe chegou perto do teto de bytes (quem grava deve parar). */
	public boolean full() {
		ClipEncoder current = encoder;
		return current != null && current.full();
	}

	/** Tempo gasto codificando até agora, na gravação atual (medição). */
	public long encodeNanos() {
		ClipEncoder current = encoder;
		return current != null ? current.encodeNanos : 0;
	}

	/** A qualidade do JPEG que o codificador está usando agora (medição). */
	public float quality() {
		ClipEncoder current = encoder;
		return current != null ? current.qualityNow : 0;
	}

	/** Começa a gravar (thread de renderização ou qualquer outra: só liga a chave; os recursos nascem no próximo quadro). */
	public synchronized void start() {
		if (recording) {
			return;
		}
		startNanos = 0;
		nextIndex = 0;
		recording = true;
	}

	/** O resultado de uma gravação: o clipe e o que foi medido. */
	public record Result(byte[] clip, int frames, int width, int height, int durationMs, long encodeNanos, long encoded, long dropped,
		int sounds, long mixNanos, long opusNanos, int audioBytes) {
	}

	/** Para de gravar e monta o clipe (espera o codificador esvaziar a fila; chamar fora da thread de renderização). */
	public Result stop() {
		ClipEncoder current;
		ClipSounds.Session sounds;
		List<ClipVoice.Chunk> voices;
		synchronized (this) {
			recording = false;
			current = encoder;
			encoder = null;
			sounds = ClipSounds.endSession(System.nanoTime());
			voices = ClipVoice.stop();
		}
		if (current == null) {
			return null;
		}
		List<HpClip.Frame> frames = current.finish();
		if (frames == null || frames.isEmpty()) {
			return null;
		}
		int duration = frames.get(frames.size() - 1).timeMs() + 1000 / FPS;
		// O som: o que o jogo tocou, misturado e codificado agora (alguns décimos de segundo, fora da thread de renderização). Se falhar,
		// o clipe sai mudo em vez de não sair.
		List<byte[]> packets = List.of();
		int preSkip = 0, audioBytes = 0;
		long mixNanos = 0, opusNanos = 0;
		if (sounds != null && resources != null) {
			try {
				long t0 = System.nanoTime();
				short[] pcm = ClipAudioMix.mix(sounds, voices, duration, resources);
				long t1 = System.nanoTime();
				ClipOpus.Encoded opus = ClipOpus.encode(pcm, duration);
				opusNanos = System.nanoTime() - t1;
				mixNanos = t1 - t0;
				packets = opus.packets();
				preSkip = opus.preSkip();
				for (byte[] p : packets) {
					audioBytes += p.length;
				}
			} catch (Exception | LinkageError e) {
				HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't record the sound of a video clip; it will be silent", e);
				packets = List.of();
			}
		}
		byte[] clip = HpClip.write(current.width, current.height, FPS, duration, frames, ClipOpus.CHANNELS, preSkip, packets);
		lastFrames = frames.size();
		return new Result(clip, frames.size(), current.width, current.height, duration, current.encodeNanos, current.encoded,
			current.droppedQueue + droppedRing + droppedPool, sounds != null ? sounds.tracks().size() : 0, mixNanos, opusNanos, audioBytes);
	}

	/** Chamado a cada quadro pelo {@code PhoneCameraSource}, com o mundo desenhado e sem a mão. */
	public void onWorldRendered(RenderTarget target) {
		if (small != null) {
			// Os quadros pedidos antes, que a placa já entregou (da gravação atual ou de uma que acabou de parar: estes são jogados fora).
			collect();
		}
		if (!recording) {
			if (small != null && !anyBusy()) {
				close();
			}
			return;
		}
		if (target.width < 16 || target.height < 16) {
			return;
		}
		long now = System.nanoTime();
		ClipEncoder current;
		synchronized (this) {
			if (!recording) {
				return;
			}
			if (startNanos == 0) {
				startNanos = now;
				ClipSounds.startSession(now);
				ClipVoice.start();
				resources = Minecraft.getInstance().getResourceManager();
			}
			if (now < startNanos + nextIndex * INTERVAL_NANOS) {
				return;
			}
			ensureResources(target.width, target.height);
			if (small == null) {
				return;
			}
			if (encoder == null) {
				encoder = new ClipEncoder(width, height, MAX_W, MAX_H, FPS);
			}
			current = encoder;
		}
		// Quadro atrasado (FPS baixo): o índice pula para o instante de agora, e o tempo do quadro é o do índice.
		long index = Math.max(nextIndex, (now - startNanos) / INTERVAL_NANOS);
		nextIndex = index + 1;
		int slot = freeSlot();
		if (slot < 0) {
			droppedRing++;
			return;
		}
		long t0 = System.nanoTime();
		try {
			capture(target, slot, current, (int) (index * 1000 / FPS));
		} catch (RuntimeException e) {
			release(slot);
			HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't capture a video clip frame", e);
		}
		Minecraft mc = Minecraft.getInstance();
		ClipSounds.sampleListener(mc.gameRenderer.getMainCamera());
		if (mc.level != null) {
			for (var player : mc.level.players()) {
				ClipVoice.position(player.getUUID(), player.getX(), player.getEyeY(), player.getZ());
			}
		}
		captureNanos += System.nanoTime() - t0;
		captures++;
	}

	/** Reduz o quadro para o alvo pequeno e agenda a cópia para o buffer da vaga (sem esperar a placa). */
	private void capture(RenderTarget target, int slot, ClipEncoder current, int frameMs) {
		GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER, target.frameBufferId);
		GlStateManager._glBindFramebuffer(GL_DRAW_FRAMEBUFFER, small.frameBufferId);
		GlStateManager._glBlitFrameBuffer(0, 0, target.width, target.height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_LINEAR);
		GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER, small.frameBufferId);
		GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[slot]);
		try {
			GlStateManager._pixelStore(GL_PACK_ALIGNMENT, 4);
			GlStateManager._readPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
		} finally {
			GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
			// O jogo segue desenhando (a mão, a interface) no alvo principal; criar o alvo pequeno neste quadro mudou a área de desenho, que
			// volta junto.
			target.bindWrite(true);
		}
		fence[slot] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
		order[slot] = ++orderCounter;
		timeMs[slot] = frameMs;
		owner[slot] = current;
	}

	/** Lê, na ordem em que foram pedidas, as vagas que a placa já terminou; para na primeira que ainda não terminou. */
	private void collect() {
		while (true) {
			int slot = oldestBusy();
			if (slot < 0) {
				return;
			}
			int status = GL32.glClientWaitSync(fence[slot], 0, 0L);
			if (status != GL32.GL_ALREADY_SIGNALED && status != GL32.GL_CONDITION_SATISFIED) {
				if (status == GL32.GL_WAIT_FAILED) {
					release(slot);
					continue;
				}
				return;
			}
			ClipEncoder current = owner[slot];
			if (current != null && current == encoder) {
				long t0 = System.nanoTime();
				int bytes = width * height * 4;
				GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[slot]);
				try {
					ByteBuffer mapped = GlStateManager._glMapBuffer(GL_PIXEL_PACK_BUFFER, GL_READ_ONLY);
					if (mapped != null) {
						byte[] rgba = current.borrow();
						if (rgba == null) {
							droppedPool++;
						} else {
							mapped.get(0, rgba, 0, bytes);
							current.offer(rgba, timeMs[slot]);
						}
						GlStateManager._glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
					}
				} catch (RuntimeException e) {
					HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't read a video clip frame", e);
				} finally {
					GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
					readbackNanos += System.nanoTime() - t0;
				}
			}
			release(slot);
		}
	}

	private void release(int slot) {
		if (fence[slot] != 0) {
			GL32.glDeleteSync(fence[slot]);
		}
		fence[slot] = 0;
		owner[slot] = null;
	}

	private int freeSlot() {
		for (int i = 0; i < RING; i++) {
			if (fence[i] == 0) {
				return i;
			}
		}
		return -1;
	}

	private int oldestBusy() {
		int best = -1;
		for (int i = 0; i < RING; i++) {
			if (fence[i] != 0 && (best < 0 || order[i] < order[best])) {
				best = i;
			}
		}
		return best;
	}

	private boolean anyBusy() {
		for (long f : fence) {
			if (f != 0) {
				return true;
			}
		}
		return false;
	}

	private void ensureResources(int sourceWidth, int sourceHeight) {
		if (small != null && (sourceW == sourceWidth && sourceH == sourceHeight || encoder != null)) {
			// O tamanho do clipe é fixado no primeiro quadro (redimensionar a janela no meio só muda a escala da redução).
			return;
		}
		if (anyBusy()) {
			return;
		}
		close();
		// A redução cobre 320x180 mantendo a proporção da janela; o codificador corta o centro: o clipe sai sempre 320x180 (16:9), como o
		// visor do modo Vídeo mostra.
		float scale = Math.max((float) MAX_W / sourceWidth, (float) MAX_H / sourceHeight);
		width = Math.max(MAX_W, Math.round(sourceWidth * scale) + 1 & ~1);
		height = Math.max(MAX_H, Math.round(sourceHeight * scale) + 1 & ~1);
		sourceW = sourceWidth;
		sourceH = sourceHeight;
		small = new TextureTarget(width, height, false, Minecraft.ON_OSX);
		for (int i = 0; i < RING; i++) {
			pbo[i] = GlStateManager._glGenBuffers();
			GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[i]);
			GlStateManager._glBufferData(GL_PIXEL_PACK_BUFFER, (long) width * height * 4, GL_STREAM_READ);
		}
		GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
	}

	private void close() {
		if (small != null) {
			for (int i = 0; i < RING; i++) {
				release(i);
				GlStateManager._glDeleteBuffers(pbo[i]);
				pbo[i] = 0;
			}
			small.destroyBuffers();
		}
		small = null;
		sourceW = sourceH = 0;
	}
}
