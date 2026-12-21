package dev.migzu.handyphone.client.phone;

import com.mojang.blaze3d.platform.NativeImage;
import dev.migzu.handyphone.client.mixin.NativeImageAccessor;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.os.PhoneClock;
import dev.migzu.handyphone.client.os.PhoneOS;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryUtil;

/**
 * A "tela" do celular como textura do jogo. O sistema ({@link PhoneOS}) é desenhado
 * em uma thread separada para não derrubar o FPS; a thread do jogo só copia o
 * último quadro pronto para a placa de vídeo.
 */
public final class PhoneDisplay {
	public static final ResourceLocation SCREEN_TEXTURE = HandyPhoneMc.id("dynamic/phone_screen");
	public static final ResourceLocation BODY_TEXTURE = HandyPhoneMc.id("dynamic/phone_body");
	public static final ResourceLocation BACK_TEXTURE = HandyPhoneMc.id("dynamic/phone_back");
	/** O quadro do clipe desenhado no vidro, por baixo do furo da tela (1.6, {@link PhoneOS.VideoSurface}). */
	public static final ResourceLocation VIDEO_TEXTURE = HandyPhoneMc.id("dynamic/phone_video");
	/** Cursor de mão (Ajustes > Destaque e cursor > Cursor), desenhado uma vez pela mesma arte da figurinha ({@code CursorArt}). */
	/** Cursor de mão em pixels (1.5): aberta e fechada (botão apertado), com filtro sem suavizar (pixel nítido). */
	public static final ResourceLocation CURSOR_HAND_TEXTURE = HandyPhoneMc.id("dynamic/phone_cursor_hand");
	public static final ResourceLocation CURSOR_FIST_TEXTURE = HandyPhoneMc.id("dynamic/phone_cursor_fist");
	/** O cartão "tocando agora" ao lado do aparelho (1.7, {@link PhoneSide}): imagem própria, refeita só quando o que ele mostra muda. */
	public static final ResourceLocation CARD_TEXTURE = HandyPhoneMc.id("dynamic/phone_side_card");
	private static final float PIXEL_SCALE = 2.5f;
	private static final int CARD_W = Math.round((PhoneOS.SIDE_CARD_W + 2 * PhoneOS.SIDE_CARD_MARGIN) * PIXEL_SCALE);
	private static final int CARD_H = Math.round((PhoneOS.SIDE_CARD_H + 2 * PhoneOS.SIDE_CARD_MARGIN) * PIXEL_SCALE);
	public static final int WIDTH = Math.round(PhoneOS.FACE_W * PIXEL_SCALE);
	public static final int HEIGHT = Math.round(PhoneOS.FACE_H * PIXEL_SCALE);

	private final PhoneOS os;
	private LinearTexture screen;
	private LinearTexture body;
	private LinearTexture back;

	// Cartão da música: desenhado pela thread de desenho (com a trava do celular) quando a assinatura muda, subido pela de render.
	private LinearTexture card;
	private int[] readyCard, spareCard;
	/** Há algo tocando ou pausado (decidido pela thread de desenho). */
	private volatile boolean cardWanted;
	/** Thread de render: a textura do cartão já recebeu uma imagem. */
	private boolean cardUploaded;
	private BufferedImage cardImage;
	private long cardStamp;
	private boolean cardFirst = true;

	private final Object frameLock = new Object();
	private int[] readyFrame;
	private int[] spareFrame = new int[WIDTH * HEIGHT];
	private volatile long lastRequestNanos;
	private Thread worker;

	// Vídeo no vidro (1.6): a área do vídeo anda junto com a imagem da tela em que o furo foi aberto (senão, rolando uma lista, o vídeo
	// escorregaria um quadro dentro do furo); o quadro do clipe é convertido na thread de desenho e só subido aqui.
	private PhoneOS.VideoSurface readySurface;
	/** Thread de render: a área do vídeo da imagem da tela que está na textura agora. */
	private PhoneOS.VideoSurface shownSurface;
	private int[] readyVideo, spareVideo;
	private int readyVideoW, readyVideoH;
	private long readyVideoClip;
	private LinearTexture video;
	private int videoW, videoH;
	/** Thread de render: de que clipe é o quadro na textura do vídeo (-1 = nenhum). */
	private long videoClip = -1;

	public PhoneDisplay(PhoneOS os) {
		this.os = os;
	}

	/** Corpo e traseira prontos (thread de render), para desenhar o celular de outro jogador sem ter puxado o próprio. */
	public void ensureTextures() {
		if (screen == null) {
			createTextures();
		}
	}

	// Tela vista de fora (terceira pessoa): uma imagem parada por tema (PhoneOS.renderStill), desenhada numa thread à parte na primeira vez
	// que alguém com aquele tema aparece e de novo a cada minuto (o relógio dos widgets), e subida na thread de render. Até a primeira ficar
	// pronta, a tela sai preta.
	private static final int THEMES = PhoneOS.THEME_IDS.size();
	/** 1.7: uma imagem por tema e por atividade (o que a tela mostra, {@code PhonePayloads.ACTIVITY_*}). */
	private static final int ACTS = dev.migzu.handyphone.net.PhonePayloads.MAX_ACTIVITY + 1, SLOTS = THEMES * ACTS;
	private static final ResourceLocation[] STILL_IDS = new ResourceLocation[SLOTS];
	private static final LinearTexture[] STILL_TEXTURES = new LinearTexture[SLOTS];
	private static final int[][] STILL_READY = new int[SLOTS][];
	private static final boolean[] STILL_PENDING = new boolean[SLOTS];
	private static final long[] STILL_MINUTE = new long[SLOTS];
	private static final float STILL_SCALE = 1f;
	static final int STILL_W = Math.round(PhoneOS.FACE_W * STILL_SCALE), STILL_H = Math.round(PhoneOS.FACE_H * STILL_SCALE);

	/** Textura da tela parada: {@code code} = índice do tema (ordem de {@link PhoneOS#THEME_IDS}) + atividade << 8; null se ainda não está pronta. Thread de render. */
	public static ResourceLocation stillTexture(int code) {
		// O código traz o tema nos 8 bits de baixo e a atividade acima (PhoneWorldModel.screenCode).
		int theme = code & 0xFF, act = code >> 8;
		if (theme >= THEMES) {
			theme = PhoneOS.THEME_IDS.indexOf("flat");
		}
		if (act < 0 || act >= ACTS) {
			act = 0;
		}
		int index = theme * ACTS + act;
		// A tela inicial tem o relógio dos widgets: refeita a cada minuto. As outras só uma vez.
		long minute = act == 0 ? System.currentTimeMillis() / 60_000L : 1;
		int[] ready;
		synchronized (STILL_READY) {
			ready = STILL_READY[index];
			STILL_READY[index] = null;
			if (ready == null && !STILL_PENDING[index] && STILL_MINUTE[index] != minute) {
				STILL_PENDING[index] = true;
				STILL_MINUTE[index] = minute;
				drawStill(index);
			}
		}
		if (ready != null) {
			if (STILL_TEXTURES[index] == null) {
				ResourceLocation id = HandyPhoneMc.id("dynamic/phone_still_" + PhoneOS.THEME_IDS.get(index / ACTS) + (index % ACTS == 0 ? "" : "_" + index % ACTS));
				LinearTexture texture = new LinearTexture(STILL_W, STILL_H);
				Minecraft.getInstance().getTextureManager().register(id, texture);
				STILL_TEXTURES[index] = texture;
				STILL_IDS[index] = id;
			}
			upload(STILL_TEXTURES[index], ready);
		}
		// Enquanto a imagem da atividade é desenhada (outra thread, a primeira vez), a da tela inicial no lugar do vidro escuro.
		return STILL_IDS[index] != null ? STILL_IDS[index] : STILL_IDS[theme * ACTS];
	}

	private static void drawStill(int index) {
		Thread t = new Thread(() -> {
			int[] px;
			try {
				BufferedImage img = PhoneOS.renderStill(PhoneOS.THEME_IDS.get(index / ACTS), index % ACTS, STILL_SCALE);
				px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
				toAbgr(px, px);
			} catch (RuntimeException | LinkageError e) {
				HandyPhoneCore.LOGGER.warn("Couldn't draw the phone screen seen by others", e);
				px = new int[STILL_W * STILL_H];
				Arrays.fill(px, 0xFF000000);
			}
			synchronized (STILL_READY) {
				STILL_READY[index] = px;
				STILL_PENDING[index] = false;
			}
		}, "HandyPhone-Still");
		t.setDaemon(true);
		t.start();
	}

	/** Chamado na thread de render a cada quadro em que o celular aparece. */
	public void prepare() {
		lastRequestNanos = System.nanoTime();
		if (screen == null) {
			createTextures();
		}
		if (PhoneClock.VIRTUAL) {
			prepareVirtual();
			return;
		}
		syncVideoOnGlass();
		if (worker == null || !worker.isAlive()) {
			worker = new Thread(this::drawLoop, "HandyPhone-Display");
			worker.setDaemon(true);
			worker.start();
		}
		int[] frame;
		PhoneOS.VideoSurface surface;
		synchronized (frameLock) {
			frame = readyFrame;
			surface = readySurface;
			readyFrame = null;
		}
		if (frame != null) {
			long t0 = System.nanoTime();
			upload(screen, frame);
			PhoneStats.displayUploadNanos += System.nanoTime() - t0;
			PhoneStats.displayUploads++;
			shownSurface = surface;
			if (surface == null) {
				videoClip = -1;
			}
			synchronized (frameLock) {
				spareFrame = frame;
			}
		}
		uploadVideo();
		uploadCard();
	}

	/** Último valor passado ao {@code PhoneOS.setVideoOnGlass}; null = ainda nenhum. */
	private Boolean videoOnGlass;

	/**
	 * Vídeo no vidro (textura própria atrás de um furo da tela) só sem pacote de shaders. Com o Iris/Oculus a mão é desenhada com a
	 * profundidade achatada (1/8) e o furo transparente da tela passa pelo programa do pacote, que não o descarta: o vídeo, logo atrás,
	 * brigava com a tela (pontos escuros, metade do quadro desbotada na diagonal). Com shader o quadro vai dentro da imagem da tela, como a foto
	 * (mais redesenhos, só enquanto um clipe toca). Conferido a cada quadro: a tecla do shader troca na hora.
	 */
	private void syncVideoOnGlass() {
		boolean glass = !PhoneCameraSource.shaderPackInUse();
		if (videoOnGlass == null || videoOnGlass != glass) {
			videoOnGlass = glass;
			synchronized (os) {
				os.setVideoOnGlass(glass);
			}
		}
	}

	/** Thread de render: há cartão para desenhar ao lado do aparelho. */
	public boolean cardVisible() {
		return cardWanted && cardUploaded;
	}

	/**
	 * Com a trava do celular: se o que o cartão mostra mudou, desenha de novo e devolve os pixels (já na ordem da textura); senão null.
	 * Sem música, só marca que não há cartão.
	 */
	private int[] drawCardIfChanged() {
		long stamp = os.sideCardStamp();
		if (stamp == cardStamp && !cardFirst) {
			return null;
		}
		cardFirst = false;
		cardStamp = stamp;
		if (stamp == 0) {
			cardWanted = false;
			return null;
		}
		if (cardImage == null) {
			cardImage = new BufferedImage(CARD_W, CARD_H, BufferedImage.TYPE_INT_ARGB);
		}
		int[] src = ((DataBufferInt) cardImage.getRaster().getDataBuffer()).getData();
		Arrays.fill(src, 0);
		Graphics2D g = cardImage.createGraphics();
		g.scale(PIXEL_SCALE, PIXEL_SCALE);
		os.renderSideCard(g);
		g.dispose();
		int[] out;
		synchronized (frameLock) {
			out = spareCard != null ? spareCard : new int[CARD_W * CARD_H];
			spareCard = null;
		}
		toAbgr(src, out);
		return out;
	}

	private void publishCard(int[] px) {
		synchronized (frameLock) {
			if (readyCard != null) {
				spareCard = readyCard;
			}
			readyCard = px;
		}
		cardWanted = true;
	}

	/** A imagem nova do cartão, se a thread de desenho deixou uma (thread de render). */
	private void uploadCard() {
		int[] px;
		synchronized (frameLock) {
			px = readyCard;
			readyCard = null;
		}
		if (px == null) {
			return;
		}
		upload(card, px);
		cardUploaded = true;
		synchronized (frameLock) {
			spareCard = px;
		}
	}

	/** O quadro novo do clipe, se a thread de desenho deixou um (thread de render). */
	private void uploadVideo() {
		int[] px;
		int w, h;
		long clip;
		synchronized (frameLock) {
			px = readyVideo;
			readyVideo = null;
			w = readyVideoW;
			h = readyVideoH;
			clip = readyVideoClip;
		}
		if (px == null) {
			return;
		}
		if (video == null || videoW != w || videoH != h) {
			// O tamanho vem do clipe (320x180 na gravação; outro tamanho troca a textura, e o gerenciador fecha a antiga).
			video = new LinearTexture(w, h);
			videoW = w;
			videoH = h;
			Minecraft.getInstance().getTextureManager().register(VIDEO_TEXTURE, video);
		}
		long uploadStart = System.nanoTime();
		upload(video, px);
		PhoneStats.videoUploadNanos += System.nanoTime() - uploadStart;
		videoClip = clip;
		PhoneStats.videoUploads++;
		synchronized (frameLock) {
			spareVideo = px;
		}
	}

	/** Thread de render: o vídeo a desenhar no vidro com a imagem da tela deste quadro, ou null. */
	public PhoneOS.VideoSurface videoSurface() {
		return shownSurface;
	}

	/** Thread de render: a textura do vídeo já tem um quadro do clipe de {@code surface} (senão, o furo sai preto). */
	public boolean videoReady(PhoneOS.VideoSurface surface) {
		return surface != null && videoClip == surface.clipId();
	}

	// Modo de gravação das cenas (PhoneClock.VIRTUAL): sem thread própria; a tela é desenhada aqui mesmo, na thread de render, com o tempo
	// virtual, para que cada captura mostre exatamente o passo de tempo que o teste mandou (a thread solta andaria com o relógio de verdade).
	private BufferedImage virtualImage;
	private double lastVirtualSeconds = -1;
	private boolean virtualFirst = true;

	private void prepareVirtual() {
		if (virtualImage == null) {
			virtualImage = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		}
		double now = PhoneClock.seconds();
		double dt = lastVirtualSeconds < 0 ? 0 : now - lastVirtualSeconds;
		lastVirtualSeconds = now;
		synchronized (os) {
			os.step(dt);
			if (os.consumeDirty() || virtualFirst) {
				virtualFirst = false;
				Graphics2D g = virtualImage.createGraphics();
				g.scale(PIXEL_SCALE, PIXEL_SCALE);
				os.render(g, PIXEL_SCALE);
				g.dispose();
				int[] src = ((DataBufferInt) virtualImage.getRaster().getDataBuffer()).getData();
				int[] out = new int[WIDTH * HEIGHT];
				toAbgr(src, out);
				upload(screen, out);
			}
			int[] cardPx = drawCardIfChanged();
			if (cardPx != null) {
				publishCard(cardPx);
				uploadCard();
			}
		}
	}

	private void createTextures() {
		long probe = dev.migzu.handyphone.client.os.OpenProbe.begin();
		try {
			createTextures0();
		} finally {
			dev.migzu.handyphone.client.os.OpenProbe.end("createTextures", probe);
		}
	}

	private void createTextures0() {
		screen = new LinearTexture(WIDTH, HEIGHT);
		body = new LinearTexture(WIDTH, HEIGHT);
		Minecraft.getInstance().getTextureManager().register(SCREEN_TEXTURE, screen);
		Minecraft.getInstance().getTextureManager().register(BODY_TEXTURE, body);
		card = new LinearTexture(CARD_W, CARD_H);
		Minecraft.getInstance().getTextureManager().register(CARD_TEXTURE, card);
		back = new LinearTexture(WIDTH, HEIGHT);
		Minecraft.getInstance().getTextureManager().register(BACK_TEXTURE, back);
		for (boolean closed : new boolean[] {false, true}) {
			BufferedImage art = dev.migzu.handyphone.client.os.CursorArt.pixelHandImage(closed);
			NearestTexture tex = new NearestTexture(art.getWidth(), art.getHeight());
			Minecraft.getInstance().getTextureManager().register(closed ? CURSOR_FIST_TEXTURE : CURSOR_HAND_TEXTURE, tex);
			int[] artPx = art.getRGB(0, 0, art.getWidth(), art.getHeight(), null, 0, art.getWidth());
			toAbgr(artPx, artPx);
			upload(tex, artPx);
		}

		// Textura toda branca: a malha do corpo usa só a cor dos vértices.
		int[] white = new int[WIDTH * HEIGHT];
		Arrays.fill(white, 0xFFFFFFFF);
		upload(body, white);

		BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.scale(PIXEL_SCALE, PIXEL_SCALE);
		drawBack(g);
		g.dispose();
		int[] px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
		toAbgr(px, px);
		upload(back, px);
	}

	/** Logo da traseira em pixels: um bloco de grama mordido, em tons de cinza. G/g = grama, D/d = terra. */
	private static final String[] LOGO = {
		".....GG...",
		"....GG....",
		"GGGGGGGG..",
		"GgGGgGGG..",
		"gDgGDgG...",
		"DDDdDDD...",
		"DdDDDDDD..",
		"DDDDdDDDDD",
		"DDdDDDDdDD",
		"dDDDDdDDDD",
		"DDDdDDDDDD",
	};

	/** Traseira do aparelho: cor lisa do corpo e o logo. As câmeras são geometria (ver PhoneMesh). */
	private static void drawBack(Graphics2D g) {
		g.setColor(new Color(0x4B4F5C));
		g.fill(new RoundRectangle2D.Float(0, 0, PhoneOS.FACE_W, PhoneOS.FACE_H, PhoneOS.FACE_R * 2, PhoneOS.FACE_R * 2));

		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
		int cell = 5;
		int left = PhoneOS.FACE_W / 2 - LOGO[0].length() * cell / 2, top = PhoneOS.FACE_H / 2 - LOGO.length * cell / 2;
		for (int row = 0; row < LOGO.length; row++) {
			for (int col = 0; col < LOGO[row].length(); col++) {
				int color = switch (LOGO[row].charAt(col)) {
					case 'G' -> 0xB4B8C4;
					case 'g' -> 0x9A9EAB;
					case 'D' -> 0x7C808D;
					case 'd' -> 0x6A6E7B;
					default -> -1;
				};
				if (color >= 0) {
					g.setColor(new Color(color));
					g.fillRect(left + col * cell, top + row * cell, cell, cell);
				}
			}
		}
	}

	private void drawLoop() {
		BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		int[] src = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
		long last = System.nanoTime();
		boolean first = true;
		PhoneOS.VideoSurface surface = null;
		BufferedImage lastVideo = null;
		// A thread recomeça (o celular voltou à mão): o cartão é conferido de novo.
		cardFirst = true;
		try {
			while (System.nanoTime() - lastRequestNanos < 3_000_000_000L) {
				long start = System.nanoTime();
				PhoneStats.displayWakeups++;
				double dt = (start - last) / 1e9;
				last = start;
				boolean drew = false;
				int[] cardPx;
				long probeLock = dev.migzu.handyphone.client.os.OpenProbe.begin();
				synchronized (os) {
					os.step(dt);
					if (os.consumeDirty() || first) {
						Graphics2D g = img.createGraphics();
						g.scale(PIXEL_SCALE, PIXEL_SCALE);
						long probe = dev.migzu.handyphone.client.os.OpenProbe.begin();
						os.render(g, PIXEL_SCALE);
						dev.migzu.handyphone.client.os.OpenProbe.end(first ? "osRenderFirst" : "osRender", probe);
						g.dispose();
						PhoneStats.displayDrawNanos += System.nanoTime() - start;
						PhoneStats.displayDraws++;
						drew = true;
						first = false;
						surface = os.videoSurface();
					}
					cardPx = drawCardIfChanged();
				}
				dev.migzu.handyphone.client.os.OpenProbe.end("drawLoopLocked", probeLock);
				if (cardPx != null) {
					publishCard(cardPx);
				}
				// O quadro do clipe da vez (o decodificador troca a imagem a cada quadro): convertido aqui, subido pela thread de render.
				// Antes de publicar a imagem da tela: a tela com o furo nunca chega sem o quadro (o furo sairia preto por um quadro do jogo).
				BufferedImage clipFrame = surface != null ? surface.frames().get() : null;
				if (clipFrame != null && clipFrame != lastVideo) {
					lastVideo = clipFrame;
					int w = clipFrame.getWidth(), h = clipFrame.getHeight();
					int[] px;
					synchronized (frameLock) {
						px = spareVideo != null && spareVideo.length == w * h ? spareVideo : new int[w * h];
						spareVideo = null;
					}
					clipFrame.getRGB(0, 0, w, h, px, 0, w);
					toAbgr(px, px);
					synchronized (frameLock) {
						if (readyVideo != null && readyVideo.length == w * h) {
							spareVideo = readyVideo;
						}
						readyVideo = px;
						readyVideoW = w;
						readyVideoH = h;
						readyVideoClip = surface.clipId();
					}
				} else if (clipFrame == null) {
					lastVideo = null;
				}
				if (drew) {
					int[] out;
					synchronized (frameLock) {
						out = spareFrame != null ? spareFrame : new int[WIDTH * HEIGHT];
						spareFrame = null;
					}
					toAbgr(src, out);
					synchronized (frameLock) {
						if (readyFrame != null) {
							spareFrame = readyFrame;
						}
						readyFrame = out;
						readySurface = surface;
					}
				}
				long sleepMs = 16 - (System.nanoTime() - start) / 1_000_000L;
				Thread.sleep(Math.max(1, sleepMs));
			}
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
		} catch (Throwable t) {
			HandyPhoneCore.LOGGER.error("Failed to draw the phone screen", t);
		}
	}

	private static void toAbgr(int[] argb, int[] out) {
		for (int i = 0; i < argb.length; i++) {
			int c = argb[i];
			out[i] = (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16);
		}
	}

	/**
	 * Copia os pixels para a imagem da textura e sobe para a placa. No 1.21.1 o {@code DynamicTexture.upload()} sempre volta o filtro para
	 * "nítido" e a borda para "repetir"; aqui a subida diz o filtro de cada textura e prende a borda.
	 */
	private static void upload(PhoneTexture texture, int[] abgr) {
		NativeImage pixels = texture.getPixels();
		MemoryUtil.memIntBuffer(((NativeImageAccessor) (Object) pixels).handyphone$pixels(), abgr.length).put(abgr, 0, abgr.length);
		texture.bind();
		pixels.upload(0, 0, 0, 0, 0, pixels.getWidth(), pixels.getHeight(), texture.linear, true, false, false);
	}

	/** Textura dinâmica do celular, com o filtro escolhido (linear = suave). */
	private abstract static class PhoneTexture extends DynamicTexture {
		final boolean linear;

		PhoneTexture(int width, int height, boolean linear) {
			super(width, height, true);
			this.linear = linear;
		}
	}

	/** Textura com pixels nítidos (sem suavizar): a mão em pixels do cursor. */
	private static final class NearestTexture extends PhoneTexture {
		NearestTexture(int width, int height) {
			super(width, height, false);
		}
	}

	private static final class LinearTexture extends PhoneTexture {
		LinearTexture(int width, int height) {
			super(width, height, true);
		}
	}
}
