package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.os.PhoneOS;
import dev.migzu.handyphone.client.os.VideoCallEncoder;
import dev.migzu.handyphone.net.PhonePayloads;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL32;

/**
 * A câmera da videochamada (1.8) no OpenGL direto (1.21.1 e 1.20.1; o mesmo arquivo nos dois): do mesmo ponto do quadro que a foto e os
 * clipes (mundo desenhado, sem a mão e sem a interface), reduzida na placa por {@code glBlitFramebuffer} para o tamanho que o servidor pediu
 * e lida por PBO + {@code glFenceSync}, como o {@link ClipCapture}. O boneco da câmera da frente ({@link VideoCallDoll}) é desenhado no
 * começo do quadro seguinte (longe do pipeline do Iris), num alvo próprio, e lido do mesmo jeito. O JPEG sai pelo {@link VideoCallEncoder}
 * (common, igual em todas as versões) e vai ao servidor pela thread do jogo. Tudo aqui roda na thread de render, menos o codificador.
 */
public final class VideoCallCapture {
	public static final VideoCallCapture INSTANCE = new VideoCallCapture();

	private static final int RING = 3, DOLL_RING = 2;
	private static final int GL_READ_FRAMEBUFFER = 0x8CA8, GL_DRAW_FRAMEBUFFER = 0x8CA9;
	private static final int GL_COLOR_BUFFER_BIT = 0x4000, GL_LINEAR = 0x2601;
	private static final int GL_PIXEL_PACK_BUFFER = 0x88EB, GL_STREAM_READ = 0x88E1, GL_READ_ONLY = 0x88B8;
	private static final int GL_RGBA = 0x1908, GL_UNSIGNED_BYTE = 0x1401, GL_PACK_ALIGNMENT = 0x0D05;

	// O que o tick do cliente decidiu (lido na thread de render).
	private volatile boolean active, doll;
	private volatile long call;
	private volatile int width = PhonePayloads.VIDEO_W, height = PhonePayloads.VIDEO_H, fps = PhonePayloads.VIDEO_FPS;

	// Thread de render: o quadro de trás.
	private TextureTarget small;
	private final int[] pbo = new int[RING];
	private final long[] fence = new long[RING];
	private final long[] order = new long[RING];
	private final long[] callOf = new long[RING];
	private final boolean[] dollOf = new boolean[RING];
	private long orderCounter;
	private int texW, texH, sourceW, sourceH, outW, outH;
	private long nextNanos;

	// Thread de render: o boneco.
	private final VideoCallDoll dollRenderer = new VideoCallDoll();
	private final int[] dollPbo = new int[DOLL_RING];
	private final long[] dollFence = new long[DOLL_RING];
	private int dollW, dollH;
	private long dollNextNanos;

	// Medição.
	public volatile long captures, sentBytes, skipped;

	public final VideoCallEncoder encoder = new VideoCallEncoder((id, seq, jpeg) -> Minecraft.getInstance().execute(() -> {
		if (active && call == id) {
			dev.migzu.handyphone.client.net.PhoneClientNet.sendVideoFrame(id, seq, jpeg);
			sentBytes += jpeg.length;
		}
	}));

	private VideoCallCapture() {
	}

	/** A cada tick do cliente: a câmera manda agora? Em que tamanho e com qual teto? */
	public void tick(PhoneOS phone) {
		boolean on, front;
		long id;
		int[] format;
		int kbps;
		synchronized (phone) {
			on = phone.callVideoSending();
			front = phone.callDoll();
			id = phone.activeCallId();
			format = phone.callVideoFormat();
			kbps = phone.callVideoMaxKBps();
		}
		encoder.os = phone;
		width = Math.max(16, Math.min(PhonePayloads.VIDEO_W, format[0]));
		height = Math.max(9, Math.min(PhonePayloads.VIDEO_H, format[1]));
		fps = Math.max(1, Math.min(PhonePayloads.VIDEO_FPS, format[2]));
		encoder.fps = fps;
		encoder.maxKBps = Math.max(16, kbps);
		call = id;
		active = on && id != 0;
		doll = active && front;
	}

	/** A câmera de trás está mandando (com shader, a mão sai do pipeline do Iris para o quadro sair sem o celular). */
	public boolean sendingRear() {
		return active && !dev.migzu.handyphone.client.phone.PhoneLens.selfie();
	}

	public boolean active() {
		return active;
	}

	/** Quadros codificados (medição). */
	public long encoded() {
		return encoder.encoded;
	}

	/**
	 * Começo de cada quadro (thread de render, antes do mundo; o Iris ainda não está desenhando): lê o boneco que a placa já entregou e, na
	 * hora, desenha o próximo.
	 */
	public void beginFrame() {
		if (dollW != 0) {
			collectDoll();
		}
		if (!doll) {
			if (dollW != 0 && !anyBusy(dollFence)) {
				closeDoll();
			}
			dollNextNanos = 0;
			return;
		}
		long now = System.nanoTime();
		if (now < dollNextNanos) {
			return;
		}
		long interval = 1_000_000_000L / fps;
		dollNextNanos = dollNextNanos == 0 || now - dollNextNanos > interval ? now + interval : dollNextNanos + interval;
		int w = width, h = height;
		if (dollW != w || dollH != h) {
			if (anyBusy(dollFence)) {
				return;
			}
			closeDoll();
			for (int i = 0; i < DOLL_RING; i++) {
				dollPbo[i] = GlStateManager._glGenBuffers();
				GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, dollPbo[i]);
				GlStateManager._glBufferData(GL_PIXEL_PACK_BUFFER, (long) w * h * 4, GL_STREAM_READ);
			}
			GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
			dollW = w;
			dollH = h;
		}
		int slot = dollFence[0] == 0 ? 0 : dollFence[1] == 0 ? 1 : -1;
		if (slot < 0) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		try {
			TextureTarget target = dollRenderer.render(w, h);
			if (target == null) {
				return;
			}
			GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER, target.frameBufferId);
			GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, dollPbo[slot]);
			try {
				GlStateManager._pixelStore(GL_PACK_ALIGNMENT, 4);
				GlStateManager._readPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
			} finally {
				GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
			}
			dollFence[slot] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't draw the video call doll", e);
		} finally {
			mc.getMainRenderTarget().bindWrite(true);
		}
	}

	private void collectDoll() {
		for (int slot = 0; slot < DOLL_RING; slot++) {
			if (dollFence[slot] == 0) {
				continue;
			}
			int status = GL32.glClientWaitSync(dollFence[slot], 0, 0L);
			if (status == GL32.GL_TIMEOUT_EXPIRED) {
				continue;
			}
			if (status != GL32.GL_WAIT_FAILED) {
				int bytes = dollW * dollH * 4;
				GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, dollPbo[slot]);
				try {
					ByteBuffer mapped = GlStateManager._glMapBuffer(GL_PIXEL_PACK_BUFFER, GL_READ_ONLY);
					if (mapped != null) {
						byte[] rgba = new byte[bytes];
						mapped.get(0, rgba, 0, bytes);
						GlStateManager._glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
						encoder.offerDoll(rgba, dollW, dollH);
					}
				} catch (RuntimeException e) {
					HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't read the video call doll", e);
				} finally {
					GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
				}
			}
			GL32.glDeleteSync(dollFence[slot]);
			dollFence[slot] = 0;
		}
	}

	private void closeDoll() {
		for (int i = 0; i < DOLL_RING; i++) {
			if (dollFence[i] != 0) {
				GL32.glDeleteSync(dollFence[i]);
				dollFence[i] = 0;
			}
			if (dollPbo[i] != 0) {
				GlStateManager._glDeleteBuffers(dollPbo[i]);
				dollPbo[i] = 0;
			}
		}
		dollW = dollH = 0;
		dollRenderer.close();
	}

	/**
	 * Chamado a cada quadro pelo {@code PhoneCameraSource}, com o mundo desenhado e a mão ainda não (com shader, só nos quadros em que a mão
	 * saiu do pipeline do Iris).
	 */
	public void onWorldRendered(RenderTarget target) {
		if (small != null) {
			collect();
		}
		if (!active) {
			if (small != null && !anyBusy(fence)) {
				close();
			}
			nextNanos = 0;
			return;
		}
		if (target.width < 16 || target.height < 16) {
			return;
		}
		long now = System.nanoTime();
		if (now < nextNanos) {
			return;
		}
		long interval = 1_000_000_000L / fps;
		nextNanos = nextNanos == 0 || now - nextNanos > interval ? now + interval : nextNanos + interval;
		ensureResources(target.width, target.height, width, height);
		if (small == null) {
			return;
		}
		int slot = freeSlot();
		if (slot < 0) {
			skipped++;
			return;
		}
		try {
			GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER, target.frameBufferId);
			GlStateManager._glBindFramebuffer(GL_DRAW_FRAMEBUFFER, small.frameBufferId);
			GlStateManager._glBlitFrameBuffer(0, 0, target.width, target.height, 0, 0, texW, texH, GL_COLOR_BUFFER_BIT, GL_LINEAR);
			GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER, small.frameBufferId);
			GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[slot]);
			try {
				GlStateManager._pixelStore(GL_PACK_ALIGNMENT, 4);
				GlStateManager._readPixels(0, 0, texW, texH, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
			} finally {
				GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
				// O jogo segue desenhando (a mão, a interface) no alvo principal.
				target.bindWrite(true);
			}
			fence[slot] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
			order[slot] = ++orderCounter;
			callOf[slot] = call;
			dollOf[slot] = doll;
			captures++;
		} catch (RuntimeException e) {
			release(slot);
			HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't capture a video call frame", e);
		}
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
			if (active && callOf[slot] == call) {
				int bytes = texW * texH * 4;
				GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[slot]);
				try {
					ByteBuffer mapped = GlStateManager._glMapBuffer(GL_PIXEL_PACK_BUFFER, GL_READ_ONLY);
					if (mapped != null) {
						byte[] dst = encoder.buffer(bytes);
						mapped.get(0, dst, 0, bytes);
						GlStateManager._glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
						encoder.submit(dst, texW, texH, outW, outH, true, callOf[slot], dollOf[slot]);
					}
				} catch (RuntimeException e) {
					HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't read a video call frame", e);
				} finally {
					GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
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

	private static boolean anyBusy(long[] fences) {
		for (long f : fences) {
			if (f != 0) {
				return true;
			}
		}
		return false;
	}

	private void ensureResources(int sourceWidth, int sourceHeight, int w, int h) {
		if (small != null && sourceW == sourceWidth && sourceH == sourceHeight && outW == w && outH == h) {
			return;
		}
		if (anyBusy(fence)) {
			return;
		}
		close();
		// A redução cobre o tamanho pedido mantendo a proporção da janela; o codificador corta o centro (exatamente w x h: o servidor
		// recusa quadro maior que o pedido).
		int[] reduced = VideoCallEncoder.reducedSize(sourceWidth, sourceHeight, w, h);
		texW = reduced[0];
		texH = reduced[1];
		sourceW = sourceWidth;
		sourceH = sourceHeight;
		outW = w;
		outH = h;
		small = new TextureTarget(texW, texH, false, Minecraft.ON_OSX);
		for (int i = 0; i < RING; i++) {
			pbo[i] = GlStateManager._glGenBuffers();
			GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[i]);
			GlStateManager._glBufferData(GL_PIXEL_PACK_BUFFER, (long) texW * texH * 4, GL_STREAM_READ);
		}
		GlStateManager._glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
		// Criar o alvo pequeno muda a área de desenho; ela volta para a do alvo principal.
		Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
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
		sourceW = sourceH = outW = outH = 0;
	}
}
