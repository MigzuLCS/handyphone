package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.migzu.handyphone.HandyPhone;
import dev.migzu.handyphone.client.os.PhoneOS;
import dev.migzu.handyphone.client.os.VideoCallEncoder;
import dev.migzu.handyphone.net.PhonePayloads;
import java.util.Optional;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.RenderPassLayouts;

/**
 * A câmera da videochamada (1.8): do mesmo ponto do quadro que a foto e os clipes (mundo desenhado, sem a mão e sem a interface; com a
 * câmera da frente, a vista solta da selfie), reduzida na placa para o tamanho que o servidor pediu (240x135 a 15 fps; 160x90 a 10 fps
 * na grade) e lida de forma assíncrona num anel de 3 buffers, como o {@link ClipCapture}. O JPEG sai pelo {@link VideoCallEncoder}
 * (common, igual em todas as versões) e vai ao servidor pela thread do jogo.
 */
public final class VideoCallCapture {
	public static final VideoCallCapture INSTANCE = new VideoCallCapture();

	private static final int RING = 3;

	// O que o tick do cliente decidiu (lido na thread de render).
	private volatile boolean active, doll;
	private volatile long call;
	private volatile int width = PhonePayloads.VIDEO_W, height = PhonePayloads.VIDEO_H, fps = PhonePayloads.VIDEO_FPS;

	// Thread de render.
	private GpuTexture texture;
	private GpuTextureView view;
	private final GpuBuffer[] ring = new GpuBuffer[RING];
	private final boolean[] busy = new boolean[RING];
	private int texW, texH, sourceW, sourceH, outW, outH;
	private long nextNanos;
	// O boneco da câmera da frente: desenhado fora da tela e lido num anel próprio.
	private final VideoCallDoll dollRenderer = new VideoCallDoll();
	private final GpuBuffer[] dollRing = new GpuBuffer[2];
	private final boolean[] dollBusy = new boolean[2];
	private int dollW, dollH;
	// 26.4: a textura do retrato não tem USAGE_COPY_SRC (a cópia direta falha); o boneco passa por um desenho na textura própria (como no 1.21.11).
	private GpuTexture dollTexture;
	private GpuTextureView dollView;
	private GpuTexture portraitTexture;
	private GpuTextureView portraitView;

	// Medição.
	public volatile long captures, sentBytes, skipped;

	public final VideoCallEncoder encoder = new VideoCallEncoder((id, seq, jpeg) -> net.minecraft.client.Minecraft.getInstance().execute(() -> {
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
	 * Chamado a cada quadro pelo {@code PhoneCameraSource}, com o mundo desenhado. {@code clean} = o quadro não tem a mão (sem shader,
	 * ou a mão foi adiada, ou a vista está solta na selfie).
	 */
	public void onWorldRendered(RenderTarget target, boolean clean) {
		if (!active) {
			if (texture != null && !anyBusy()) {
				close();
			}
			if (dollW != 0 && !dollBusy[0] && !dollBusy[1]) {
				closeDoll();
			}
			nextNanos = 0;
			return;
		}
		if (!clean || target.getColorTexture() == null || target.width < 16 || target.height < 16) {
			return;
		}
		long now = System.nanoTime();
		if (now < nextNanos) {
			return;
		}
		long interval = 1_000_000_000L / fps;
		nextNanos = nextNanos == 0 || now - nextNanos > interval ? now + interval : nextNanos + interval;
		ensureResources(target.width, target.height, width, height);
		int slot = freeSlot();
		if (slot < 0) {
			skipped++;
			return;
		}
		try {
			if (doll) {
				captureDoll(outW, outH);
			}
			capture(target, slot, call);
			captures++;
		} catch (RuntimeException e) {
			busy[slot] = false;
			HandyPhone.LOGGER.warn("HandyPhone: couldn't capture a video call frame", e);
		}
	}

	private void capture(RenderTarget target, int slot, long callId) {
		GpuDevice device = RenderSystem.getDevice();
		try (RenderPass pass = device.createCommandEncoder().createRenderPass(() -> "HandyPhone video call blit", RenderPassLayouts.COLOR_ONLY, view, Optional.empty())) {
			RenderSystem.bindDefaultUniforms(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT, pass.activeSubpass()));
			pass.setUniform("InSampler", target.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
		GpuBuffer buffer = ring[slot];
		busy[slot] = true;
		int w = texW, h = texH, ow = outW, oh = outH;
		int bytes = w * h * 4;
		boolean dollNow = doll;
		device.createCommandEncoder().copyTextureToBuffer(texture, buffer, 0L, 0);
		RenderSystem.queueFencedTask(() -> {
			try (GpuBufferSlice.MappedView mapped = buffer.map(true, false)) {
				byte[] dst = encoder.buffer(bytes);
				mapped.data().get(0, dst, 0, bytes);
				encoder.submit(dst, w, h, ow, oh, true, callId, dollNow);
			} catch (RuntimeException e) {
				HandyPhone.LOGGER.warn("HandyPhone: couldn't read a video call frame", e);
			} finally {
				busy[slot] = false;
			}
		});
	}

	/** O boneco (câmera da frente): desenha no retrato próprio e lê de forma assíncrona; o codificador junta com o quadro de trás. */
	private void captureDoll(int w, int h) {
		int slot = !dollBusy[0] ? 0 : !dollBusy[1] ? 1 : -1;
		if (slot < 0) {
			return;
		}
		if (dollW != w || dollH != h) {
			if (dollBusy[0] || dollBusy[1]) {
				return;
			}
			closeDoll();
			GpuDevice device = RenderSystem.getDevice();
			dollTexture = device.createTexture("HandyPhone video call doll", GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT, GpuFormat.RGBA8_UNORM, w, h, 1, 1);
			dollView = device.createTextureView(dollTexture);
			for (int i = 0; i < 2; i++) {
				dollRing[i] = device.createBuffer(() -> "HandyPhone video call doll", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) w * h * 4);
			}
			dollW = w;
			dollH = h;
		}
		GpuTexture tex = dollRenderer.render(w, h, net.minecraft.client.Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
		if (tex == null || tex.getWidth(0) != w || tex.getHeight(0) != h) {
			return;
		}
		GpuDevice device = RenderSystem.getDevice();
		if (portraitTexture != tex) {
			if (portraitView != null) {
				portraitView.close();
			}
			portraitTexture = tex;
			portraitView = device.createTextureView(tex);
		}
		try (RenderPass pass = device.createCommandEncoder().createRenderPass(() -> "HandyPhone video call doll blit", RenderPassLayouts.COLOR_ONLY, dollView,
			Optional.of(new org.joml.Vector4f(0f, 0f, 0f, 0f)))) {
			RenderSystem.bindDefaultUniforms(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT, pass.activeSubpass()));
			pass.setUniform("InSampler", portraitView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.draw(3, 1, 0, 0);
		}
		GpuBuffer buffer = dollRing[slot];
		dollBusy[slot] = true;
		int bytes = w * h * 4;
		try {
			device.createCommandEncoder().copyTextureToBuffer(dollTexture, buffer, 0L, 0);
		RenderSystem.queueFencedTask(() -> {
			try (GpuBufferSlice.MappedView mapped = buffer.map(true, false)) {
				byte[] rgba = new byte[bytes];
				mapped.data().get(0, rgba, 0, bytes);
				encoder.offerDoll(rgba, w, h);
			} catch (RuntimeException e) {
				HandyPhone.LOGGER.warn("HandyPhone: couldn't read the video call doll", e);
			} finally {
				dollBusy[slot] = false;
			}
		});
		} catch (RuntimeException e) {
			dollBusy[slot] = false;
			throw e;
		}
	}

	private void closeDoll() {
		for (int i = 0; i < 2; i++) {
			if (dollRing[i] != null) {
				dollRing[i].close();
				dollRing[i] = null;
			}
		}
		if (dollView != null) {
			dollView.close();
			dollTexture.close();
			dollView = null;
			dollTexture = null;
		}
		if (portraitView != null) {
			portraitView.close();
			portraitView = null;
			portraitTexture = null;
		}
		dollW = dollH = 0;
		dollRenderer.close();
	}

	private int freeSlot() {
		for (int i = 0; i < RING; i++) {
			if (!busy[i]) {
				return i;
			}
		}
		return -1;
	}

	private boolean anyBusy() {
		for (boolean b : busy) {
			if (b) {
				return true;
			}
		}
		return false;
	}

	private void ensureResources(int sourceWidth, int sourceHeight, int w, int h) {
		if (texture != null && sourceW == sourceWidth && sourceH == sourceHeight && outW == w && outH == h) {
			return;
		}
		if (anyBusy()) {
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
		GpuDevice device = RenderSystem.getDevice();
		texture = device.createTexture("HandyPhone video call", GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT, GpuFormat.RGBA8_UNORM, texW, texH, 1, 1);
		view = device.createTextureView(texture);
		for (int i = 0; i < RING; i++) {
			ring[i] = device.createBuffer(() -> "HandyPhone video call buffer", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) texW * texH * 4);
		}
	}

	private void close() {
		if (view != null) {
			view.close();
			texture.close();
			for (int i = 0; i < RING; i++) {
				ring[i].close();
				ring[i] = null;
			}
		}
		view = null;
		texture = null;
		sourceW = sourceH = outW = outH = 0;
	}
}
