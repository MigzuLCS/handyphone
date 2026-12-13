package dev.migzu.handyphone.client.phone;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.clip.ClipCapture;
import dev.migzu.handyphone.client.os.PhoneCamera;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/**
 * A câmera do celular dentro do jogo, versão do Minecraft 1.21.1 (OpenGL direto). Captura o alvo de renderização principal em um ponto exato do
 * quadro: depois de desenhado o mundo e <b>antes</b> da mão (com o celular e o braço) e da interface ({@code GameRendererMixin}, no começo de
 * {@code renderItemInHand}).
 *
 * <p><b>Visor ao vivo:</b> o quadro inteiro é reduzido na própria placa de vídeo ({@code glBlitFramebuffer} com filtro linear) para uma textura
 * pequena, e só essa miniatura é lida, a poucos quadros por segundo e só enquanto o app Câmera está aberto. Fora disso a câmera não custa nada.
 * <b>Disparo:</b> uma única leitura do quadro inteiro. As leituras são síncronas (o 1.21.1 não tem a leitura com retorno do 26.3): a miniatura
 * custa pouco e a foto, um quadro.
 *
 * <p>Fora da foto, de propósito: o contorno de entidades brilhando, os efeitos de pós-processamento de fim de quadro e os efeitos de tela (fogo,
 * água), que o jogo desenha depois deste ponto. Clipes de vídeo: {@link ClipCapture}, no mesmo ponto.
 *
 * <p><b>Com shader (Iris):</b> a mão é desenhada dentro do desenho do mundo, antes deste ponto, e o visor, a foto e o clipe mostrariam o
 * próprio celular. Enquanto o app Câmera está aberto ou há disparo esperando, as mãos saem do desenho do Iris ({@link #shouldDeferHands}) e
 * voltam depois da captura pelo caminho do jogo puro ({@code GameRendererMixin}), como no 26.3: o celular segue na tela, só sem o sombreamento
 * do shader enquanto a Câmera está aberta.
 */
public final class PhoneCameraSource implements PhoneCamera {
	public static final PhoneCameraSource INSTANCE = new PhoneCameraSource();

	/** Intervalo entre quadros do visor (cerca de 6 por segundo). */
	private static final long PREVIEW_INTERVAL_NANOS = 160_000_000L;
	/** Tamanho máximo da textura reduzida do visor. */
	private static final int PREVIEW_MAX_W = 320, PREVIEW_MAX_H = 240;
	/** Quanto esperar por uma captura antes de desistir. */
	private static final long SHOT_TIMEOUT_NANOS = 3_000_000_000L;
	private static final int GL_READ_FRAMEBUFFER = 0x8CA8, GL_DRAW_FRAMEBUFFER = 0x8CA9;
	private static final int GL_COLOR_BUFFER_BIT = 0x4000, GL_LINEAR = 0x2601;

	private volatile boolean previewActive;
	private volatile boolean previewVideo;
	private volatile BufferedImage preview;
	private long lastPreviewNanos;

	private Consumer<BufferedImage> shotCallback;
	private long shotRequestedNanos;

	/** Quadros seguidos sem a mão adiada depois dos quais se captura assim mesmo (o Iris nem desenha a mão: F1, terceira pessoa). */
	private static final int MAX_WAIT_FRAMES = 3;
	/** As mãos deste quadro foram tiradas do desenho do Iris e esperam o caminho do jogo puro (só a thread de render mexe). */
	private boolean handsDeferredThisFrame;
	/** Dentro do desenho das mãos adiadas: o mixin das mãos não pode adiá-las de novo. */
	private boolean inDeferredPass;
	private int framesWithoutDeferral;
	private static Object irisApi;
	private static java.lang.reflect.Method irisShaderPackInUse;
	private static boolean irisChecked;

	/** Alvo pequeno do visor; só a thread de render mexe. */
	private TextureTarget small;
	private int sourceW, sourceH;

	private PhoneCameraSource() {
	}

	@Override
	public BufferedImage preview() {
		return preview;
	}

	@Override
	public void setPreviewActive(boolean active) {
		previewActive = active;
		if (!active) {
			preview = null;
		}
	}

	@Override
	public void setPreviewVideo(boolean video) {
		previewVideo = video;
	}

	@Override
	public boolean canRecord() {
		return true;
	}

	@Override
	public void startRecording() {
		ClipCapture.INSTANCE.start();
	}

	@Override
	public boolean recordingFull() {
		return ClipCapture.INSTANCE.full();
	}

	@Override
	public void stopRecording(Consumer<byte[]> result) {
		// Parar espera o codificador e monta o som (alguns décimos de segundo): numa thread à parte, nunca na de desenho nem na do jogo.
		Thread worker = new Thread(() -> {
			byte[] clip = null;
			try {
				ClipCapture.Result r = ClipCapture.INSTANCE.stop();
				clip = r != null ? r.clip() : null;
			} catch (RuntimeException | LinkageError e) {
				HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't finish a video clip", e);
			}
			result.accept(clip);
		}, "HandyPhone-ClipStop");
		worker.setDaemon(true);
		worker.start();
	}

	@Override
	public synchronized void shoot(Consumer<BufferedImage> result) {
		if (shotCallback != null) {
			result.accept(null);
			return;
		}
		shotCallback = result;
		shotRequestedNanos = System.nanoTime();
	}

	/** Chamado a cada tick do cliente: desiste de um disparo que não foi atendido (por exemplo, mundo sem renderizar). */
	public void tick() {
		Consumer<BufferedImage> expired = null;
		synchronized (this) {
			if (shotCallback != null && System.nanoTime() - shotRequestedNanos > SHOT_TIMEOUT_NANOS) {
				expired = shotCallback;
				shotCallback = null;
			}
		}
		if (expired != null) {
			expired.accept(null);
		}
	}

	/** Início de cada quadro (thread de renderização): o que foi adiado no quadro anterior não vale mais. */
	public void beginFrame() {
		handsDeferredThisFrame = false;
	}

	/**
	 * Chamado pelo mixin antes de o Iris desenhar as mãos em primeira pessoa (thread de renderização). Com shader e a câmera precisando de um
	 * quadro limpo (app Câmera aberto, gravando ou disparo esperando), devolve true: o Iris não desenha as mãos e elas voltam depois da captura,
	 * em {@link #takeDeferredHands}.
	 */
	public boolean shouldDeferHands() {
		if (inDeferredPass) {
			return false;
		}
		synchronized (this) {
			// A câmera de trás da videochamada (1.8) também precisa do quadro sem o celular.
			if (!previewActive && shotCallback == null && !ClipCapture.INSTANCE.recording()
				&& !dev.migzu.handyphone.client.clip.VideoCallCapture.INSTANCE.sendingRear()) {
				return false;
			}
		}
		if (!shaderPackInUse()) {
			return false;
		}
		if (!handsDeferredThisFrame) {
			// O Iris chama duas vezes por quadro (parte sólida e parte translúcida); conta-se o quadro.
			PhoneStats.handsDeferred++;
		}
		handsDeferredThisFrame = true;
		return true;
	}

	/** O caminho do jogo puro (depois da captura) deve desenhar agora as mãos adiadas deste quadro? Vale uma vez por quadro. */
	public boolean takeDeferredHands() {
		boolean deferred = handsDeferredThisFrame;
		handsDeferredThisFrame = false;
		if (deferred) {
			PhoneStats.handsDrawnLate++;
		}
		return deferred;
	}

	/**
	 * Selfie com shader: a câmera do jogo fica solta e o Iris não desenha a mão em primeira pessoa nesse caso; o celular (com o visor)
	 * sumiria da tela. Então o caminho do jogo puro o desenha, como as mãos adiadas.
	 */
	public boolean selfieHandsWithShader() {
		return PhoneLens.selfie() && shaderPackInUse();
	}

	/** O mixin marca o desenho das mãos adiadas, para {@link #shouldDeferHands} não as adiar de novo. */
	public void deferredHandsPass(boolean on) {
		inDeferredPass = on;
	}

	/** Se há um pacote de shaders do Iris ligado. Lido por reflexão, já que o Iris é opcional. */
	static boolean shaderPackInUse() {
		if (!irisChecked) {
			irisChecked = true;
			try {
				Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
				irisApi = api.getMethod("getInstance").invoke(null);
				irisShaderPackInUse = api.getMethod("isShaderPackInUse");
			} catch (ReflectiveOperationException | LinkageError e) {
				irisApi = null;
			}
		}
		if (irisApi == null) {
			return false;
		}
		try {
			return (Boolean) irisShaderPackInUse.invoke(irisApi);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	/** Com shader, este quadro ainda tem o celular (as mãos não foram adiadas): espera alguns quadros antes de capturar. */
	private boolean handsStillIn() {
		if (handsDeferredThisFrame || !shaderPackInUse()) {
			framesWithoutDeferral = 0;
			return false;
		}
		if (framesWithoutDeferral < MAX_WAIT_FRAMES) {
			framesWithoutDeferral++;
			return true;
		}
		return false;
	}

	/** Chamado pelo mixin, na thread de renderização, com o mundo já desenhado no alvo principal e a mão ainda não. */
	public void onWorldRendered(RenderTarget target) {
		long hookStart = System.nanoTime();
		try {
			// Com shader, só um quadro em que as mãos foram mesmo tiradas do desenho do Iris (senão o celular apareceria na captura).
			if (!handsStillIn()) {
				onWorldRenderedImpl(target);
				// Clipe de vídeo (1.6): os quadros saem do mesmo ponto, sem a mão e sem a interface.
				ClipCapture.INSTANCE.onWorldRendered(target);
				// Videochamada (1.8): do mesmo ponto (com shader, só os quadros sem a mão).
				dev.migzu.handyphone.client.clip.VideoCallCapture.INSTANCE.onWorldRendered(target);
			}
		} finally {
			PhoneStats.hookNanos += System.nanoTime() - hookStart;
			PhoneStats.hookCalls++;
		}
	}

	private void onWorldRenderedImpl(RenderTarget target) {
		if (!previewActive && small != null) {
			small.destroyBuffers();
			small = null;
		}
		Consumer<BufferedImage> shot;
		boolean wantPreview;
		synchronized (this) {
			shot = shotCallback;
			shotCallback = null;
			long now = System.nanoTime();
			wantPreview = shot == null && previewActive && now - lastPreviewNanos >= PREVIEW_INTERVAL_NANOS;
			if (wantPreview) {
				lastPreviewNanos = now;
			}
		}
		boolean usable = target.width >= 16 && target.height >= 16;
		if (shot != null) {
			BufferedImage image = null;
			if (usable) {
				try (NativeImage frame = read(target.getColorTextureId(), target.width, target.height)) {
					image = convert(frame, PhoneCamera.ASPECT_W, PhoneCamera.ASPECT_H);
				} catch (RuntimeException e) {
					HandyPhoneCore.LOGGER.warn("Couldn't capture the camera photo", e);
				}
			}
			// Quem recebe repassa o trabalho pesado (JPEG) para outra thread; aqui ainda é a de renderização.
			shot.accept(image);
		}
		if (wantPreview && usable) {
			try {
				long t0 = System.nanoTime();
				capturePreview(target);
				PhoneStats.previewCaptureNanos += System.nanoTime() - t0;
				PhoneStats.previewCaptures++;
			} catch (RuntimeException e) {
				HandyPhoneCore.LOGGER.warn("Couldn't capture the camera viewfinder", e);
			}
		}
	}

	private void capturePreview(RenderTarget target) {
		if (small == null || sourceW != target.width || sourceH != target.height) {
			if (small != null) {
				small.destroyBuffers();
			}
			float aspect = (float) target.width / target.height;
			int w = PREVIEW_MAX_W, h = Math.round(w / aspect);
			if (h > PREVIEW_MAX_H) {
				h = PREVIEW_MAX_H;
				w = Math.round(h * aspect);
			}
			small = new TextureTarget(Math.max(4, w / 4 * 4), Math.max(4, h / 4 * 4), false, Minecraft.ON_OSX);
			sourceW = target.width;
			sourceH = target.height;
		}
		GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER, target.frameBufferId);
		GlStateManager._glBindFramebuffer(GL_DRAW_FRAMEBUFFER, small.frameBufferId);
		GlStateManager._glBlitFrameBuffer(0, 0, target.width, target.height, 0, 0, small.width, small.height, GL_COLOR_BUFFER_BIT, GL_LINEAR);
		// O jogo segue desenhando (a mão, a interface) no alvo principal; criar o alvo pequeno neste quadro mudou a área de desenho, que
		// volta junto.
		target.bindWrite(true);
		try (NativeImage frame = read(small.getColorTextureId(), small.width, small.height)) {
			BufferedImage image = previewVideo ? convert(frame, PhoneCamera.VIDEO_W, PhoneCamera.VIDEO_H) : convert(frame, PhoneCamera.ASPECT_W, PhoneCamera.ASPECT_H);
			if (previewActive) {
				preview = image;
			}
		}
	}

	/** Lê uma textura de cor inteira (a leitura vem de cabeça para baixo e em ABGR, como no {@code Screenshot} do jogo). */
	private static NativeImage read(int textureId, int width, int height) {
		NativeImage image = new NativeImage(width, height, false);
		RenderSystem.bindTexture(textureId);
		image.downloadTexture(0, true);
		return image;
	}

	/** Converte para uma imagem RGB cortada no centro na proporção {@code aspectW}:{@code aspectH} (4:3 na foto, 16:9 no modo Vídeo). */
	private static BufferedImage convert(NativeImage frame, int aspectW, int aspectH) {
		int width = frame.getWidth(), height = frame.getHeight();
		int cropW = width, cropH = height;
		if ((long) width * aspectH > (long) height * aspectW) {
			cropW = height * aspectW / aspectH;
		} else {
			cropH = width * aspectH / aspectW;
		}
		int x0 = (width - cropW) / 2, y0 = (height - cropH) / 2;
		BufferedImage out = new BufferedImage(cropW, cropH, BufferedImage.TYPE_INT_RGB);
		int[] pixels = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
		for (int oy = 0; oy < cropH; oy++) {
			// A linha 0 da leitura é a de baixo da imagem.
			int srcY = height - 1 - (y0 + oy);
			int dst = oy * cropW;
			for (int ox = 0; ox < cropW; ox++) {
				int abgr = frame.getPixelRGBA(x0 + ox, srcY);
				pixels[dst + ox] = (abgr & 0x0000FF00) | ((abgr >> 16) & 0xFF) | ((abgr & 0xFF) << 16);
			}
		}
		return out;
	}
}
