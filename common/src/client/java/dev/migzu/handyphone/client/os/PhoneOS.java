package dev.migzu.handyphone.client.os;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.photo.PhotoCodec;

/**
 * O "sistema operacional" do celular: estado, animações e toques. O desenho fica
 * por conta do {@link Theme} escolhido e dos apps ({@link AppContent}). Tudo é
 * Java2D puro, sem nenhuma classe do Minecraft, para ficar estável entre versões
 * do jogo e poder ser testado fora dele.
 *
 * <p>Coordenadas lógicas: a face inteira do aparelho mede {@link #FACE_W} x {@link #FACE_H}.
 */
public final class PhoneOS {
	public static final int FACE_W = 192;
	public static final int FACE_H = 402;
	/** Raio dos cantos da face; pequeno, pois o corpo é um bloco com os cantos só suavizados. */
	public static final float FACE_R = 7f;

	/** Formato da hora (barra de status e tela de bloqueio): vem do idioma, para quem quiser 12 h. */
	static DateTimeFormatter timeFormat() {
		return Lang.format("handyphone.format.time");
	}
	/** Quanto tempo um aviso fica na tela, em segundos. */
	private static final double BANNER_SECONDS = 4.0;
	/** Intervalo mínimo entre tiques de rolagem, para não virar metralhadora. */
	private static final double SCROLL_SOUND_INTERVAL = 0.055;
	/** Velocidade com que a rolagem pendente é entregue (1/s); 18 = 95% em ~170 ms. */
	private static final double SCROLL_RATE = 18;
	/** Abaixo disto (em cliques, ~0,8 ponto) o resto sai de uma vez. */
	private static final float SCROLL_SNAP = 0.02f;

	/** Teclas especiais repassadas pelo jogo quando um campo de texto está em uso. */
	public enum Key { BACKSPACE, ENTER, TAB }

	/** {@code nameKey} é a chave de texto do nome; {@link #name()} o traduz no idioma em uso. */
	public record App(String id, String nameKey, Color c1, Color c2, boolean dock) {
		public String name() {
			return Lang.t(nameKey);
		}
	}

	/** Todos os apps, na ordem da tela inicial; o scroll.in só aparece quando o servidor diz que ele existe ({@link #applyFeedInfo}). */
	private static final List<App> ALL_APPS = List.of(
		new App("map", "handyphone.app.map", new Color(0x4FC3F7), new Color(0x1976D2), false),
		new App("contacts", "handyphone.app.contacts", new Color(0xFFB74D), new Color(0xF4511E), false),
		new App("settings", "handyphone.app.settings", new Color(0xB0BEC5), new Color(0x546E7A), false),
		new App("about", "handyphone.app.about", new Color(0xB388FF), new Color(0x5E35B1), false),
		new App("feed", "handyphone.app.feed", new Color(0xFF7B72), new Color(0xD32F2F), false),
		new App("weather", "handyphone.app.weather", new Color(0x8FD3FF), new Color(0x3F6FD8), false),
		new App("music", "handyphone.app.music", new Color(0x64E3C8), new Color(0x0E8C7A), false),
		new App("phone", "handyphone.app.phone", new Color(0x69F0AE), new Color(0x00A152), true),
		new App("messages", "handyphone.app.messages", new Color(0x7CF07A), new Color(0x1FAF38), true),
		new App("camera", "handyphone.app.camera", new Color(0xE0E0E0), new Color(0x8E8E93), true),
		new App("gallery", "handyphone.app.gallery", new Color(0xFF8A80), new Color(0xD81B60), true)
	);

	/** O app com este id (cores e nome), mesmo fora da tela inicial; null se não existe. */
	static App appInfo(String id) {
		for (App a : ALL_APPS) {
			if (a.id().equals(id)) {
				return a;
			}
		}
		return null;
	}

	/** Todos os apps disponíveis (em todas as páginas da tela inicial). */
	private List<App> allApps = visibleApps(false, false, true);
	/** A página da tela inicial à vista. */
	int homePage;
	/** Os apps à vista na tela inicial: os da página atual + o dock (o índice de {@link #openApp} é nesta lista). */
	List<App> apps = pageApps(allApps, 0, 16);

	private static List<App> pageApps(List<App> all, int page, int perPage) {
		List<App> out = new ArrayList<>();
		int grid = 0;
		for (App a : all) {
			if (a.dock()) {
				out.add(a);
			} else {
				if (grid / perPage == page) {
					out.add(a);
				}
				grid++;
			}
		}
		return List.copyOf(out);
	}

	/** Todos os apps disponíveis, de todas as páginas. */
	List<App> allApps() {
		return allApps;
	}

	/** Quantas páginas a tela inicial tem. */
	public int homePages() {
		long grid = allApps.stream().filter(a -> !a.dock()).count();
		int per = theme.pageGrid();
		return (int) Math.max(1, (grid + per - 1) / per);
	}

	/** A página onde o app está (o dock está em todas: a atual); -1 se o app não existe. */
	private int pageOf(String appId) {
		int grid = 0;
		for (App a : allApps) {
			if (a.id().equals(appId)) {
				return a.dock() ? homePage : grid / theme.pageGrid();
			}
			if (!a.dock()) {
				grid++;
			}
		}
		return -1;
	}

	/** Refaz os apps à vista (página ou lista mudou), mantendo o app aberto pelo id. */
	private void rebuildApps(boolean closeMissing) {
		homePage = Math.max(0, Math.min(homePage, homePages() - 1));
		List<App> next = pageApps(allApps, homePage, theme.pageGrid());
		if (next.equals(apps)) {
			return;
		}
		String open = openApp >= 0 ? apps.get(openApp).id() : null;
		apps = next;
		openApp = -1;
		if (open != null) {
			for (int i = 0; i < apps.size(); i++) {
				if (apps.get(i).id().equals(open)) {
					openApp = i;
				}
			}
			if (openApp < 0 && closeMissing) {
				appOpen.snap(0);
				modal = null;
			}
		}
		for (Spring sp : press) {
			if (sp != null) {
				sp.snap(0);
			}
		}
		homeFocus = null;
		pressedIcon = -1;
		dirty = true;
	}

	/** Vai para uma página da tela inicial (roda, arrastar, bolinhas). false se não mudou. */
	public boolean showHomePage(int page) {
		int p = Math.max(0, Math.min(page, homePages() - 1));
		if (p == homePage || isAppOpen()) {
			return false;
		}
		homePage = p;
		rebuildApps(true);
		playSound(PhoneSound.SCROLL_TICK);
		return true;
	}

	private static List<App> visibleApps(boolean feed, boolean weather, boolean map) {
		return ALL_APPS.stream().filter(a -> (feed || !a.id().equals("feed")) && (weather || !a.id().equals("weather"))
			&& (map || !a.id().equals("map"))).toList();
	}

	private final MessagesApp messages = new MessagesApp();
	private final ContactsApp contacts = new ContactsApp();
	private final GalleryApp gallery = new GalleryApp();
	private final FeedApp feed = new FeedApp();
	private final MapApp map = new MapApp();
	private final PhoneApp phone = new PhoneApp();
	private final WeatherApp weatherApp = new WeatherApp();
	/** A tela da ligação (sobre tudo, menos o aviso) e a barra verde de quando ela está minimizada. */
	private final CallScreen callScreen = new CallScreen();
	private boolean pressedCall;
	// Assistente de boas-vindas (1.5): camada de tela cheia, abaixo da ligação e da janela de confirmação.
	final WelcomeScreen welcome = new WelcomeScreen();
	private boolean welcomeOpen;
	/** Só o jogo liga (os testes sem jogo e os de jogo não querem o assistente na frente da tela inicial). */
	private boolean welcomeEnabled;
	private boolean pressedWelcome;
	private long pressedCallId;
	/** Apps que já têm conteúdo de verdade; os outros mostram "Em breve". */
	private final Map<String, AppContent> contents = Map.ofEntries(
		Map.entry("settings", new SettingsApp()), Map.entry("messages", messages), Map.entry("contacts", contacts), Map.entry("camera", new CameraApp()),
		Map.entry("gallery", gallery), Map.entry("map", map), Map.entry("phone", phone), Map.entry("about", new AboutApp()), Map.entry("feed", feed),
		Map.entry("weather", weatherApp), Map.entry("music", new MusicApp())
	);

	/** Reduzir e comprimir imagem custa CPU: nunca na thread de desenho nem na do jogo. */
	private static final ExecutorService IMAGE_WORK = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "HandyPhone-ImageWork");
		thread.setDaemon(true);
		return thread;
	});
	/** Uma imagem do computador já reduzida e recodificada, esperando a confirmação do jogador. */
	/** @param clip um GIF animado convertido em clipe (1.6 D; {@code jpeg} null), ou null para uma foto */
	private record PendingImport(byte[] jpeg, BufferedImage preview, String label, GifClip.Result clip) {
	}

	/** Fotos em processamento ou na fila de envio que o celular aceita ao mesmo tempo. */
	private static final int MAX_PENDING_PHOTOS = 12;

	/** Estilos disponíveis, na ordem em que aparecem nos Ajustes (do mais antigo ao mais novo). */
	final List<Theme> themes = List.of(new RetroTheme(), new AeroTheme(), new FlatTheme(), new ModernTheme());
	/** Tema de quem nunca escolheu um: o Minimalista (decisão do Migzu, 2026-11-19; antes era o Clássico). */
	Theme theme = themes.get(2);
	static final String DEFAULT_THEME = "flat";
	private Consumer<String> themeListener = id -> { };
	private Runnable settingsListener = () -> { };
	private Consumer<PhoneSound> soundListener = s -> { };
	/** Opções do app Ajustes (ver {@link PhoneSettings}); mudam só por {@link #changeSettings}. */
	private final PhoneSettings settings = new PhoneSettings();

	/** Espelho do que o servidor sabe sobre este jogador. */
	final PhoneData data = new PhoneData();
	PhoneBackend backend = PhoneBackend.OFFLINE;

	// Câmera e fotos.
	private PhoneCamera camera = PhoneCamera.NONE;
	private boolean previewWanted;
	private BufferedImage lastPreview;
	/** Fotos sendo reduzidas/codificadas agora. */
	private int photoJobs;
	/** Imagens do computador prontas para enviar, esperando o jogador confirmar (nada sai do computador sem isso). */
	private final java.util.ArrayDeque<PendingImport> pendingImports = new java.util.ArrayDeque<>();
	/** Janela de confirmação aberta sobre a tela, ou null. */
	private ConfirmDialog modal;
	private boolean pressedModal;
	/** Fotos já entregues ao envio e ainda sem resposta do servidor. */
	private int uploadsInFlight;
	/** Momento do último disparo, para a animação do visor. */
	double flashAt = -10;
	/** O quadro do visor no disparo (voa até a miniatura da galeria e fica nela até a foto chegar do servidor), ou null. */
	BufferedImage shotFrame;
	/** A primeira foto da galeria no momento do disparo: quando ela muda, a foto nova chegou e a miniatura de verdade assume. */
	long shotGalleryTop = -1;
	/** Duração da animação do disparo no visor (cortina + voo até a miniatura), em segundos. */
	static final double SHOT_ANIMATION = 0.55;

	/** Câmera (1.3): zoom pedido (1 a {@link #CAMERA_MAX_ZOOM}) e câmera frontal, só nesta sessão do app (voltam ao abrir a Câmera). */
	float cameraZoom = 1f;
	boolean cameraSelfie;
	public static final float CAMERA_MAX_ZOOM = 4f;

	/**
	 * Zoom da Câmera que o jogo deve aplicar ao campo de visão (1 = nenhum). Só vale com o app Câmera aberto e à vista; fora dele, 1.
	 * Lido pela thread do jogo (sincronizar no PhoneOS, como o resto).
	 */
	public float cameraZoom() {
		return "camera".equals(openAppId()) && !cameraSelfie ? cameraZoom : 1f;
	}

	/** A câmera frontal (selfie) está em uso: o jogo põe a vista na frente do jogador. Só com o app Câmera aberto. */
	public boolean cameraSelfie() {
		return cameraSelfie && "camera".equals(openAppId());
	}

	/** 0 = tela de bloqueio, 1 = desbloqueado. */
	final Spring unlock = Spring.smooth(0);
	/** 0 = tela inicial, 1 = app aberto. */
	final Spring appOpen = new Spring(0, 300, 27);
	final Spring[] press = new Spring[ALL_APPS.size()];
	/** Instantâneo para o HUD do jogo (lido sem trava). */
	private volatile PhoneData.HudView hud = PhoneData.HudView.NONE;
	/** Instantâneo da ligação para o áudio e o HUD (lido sem trava). */
	private volatile PhoneData.CallView callView = PhoneData.CallView.NONE;
	// Bolinhas de notificação na tela do jogo (1.5).
	private volatile PhoneData.Badges badges = PhoneData.Badges.NONE;
	/** Ordem das bolinhas, a mais nova primeiro (vai para a esquerda e empurra as outras): o tipo que acabou de crescer vai para a frente. */
	private final List<Integer> badgeOrder = new ArrayList<>();
	/** Quem começou a compartilhar a localização ao vivo e ainda não foi visto no Mapa. */
	private final java.util.Set<String> liveUnseen = new java.util.LinkedHashSet<>();
	/** Curtidas, comentários (e denúncias, para administradores) no scroll.in desde a última vez no app. */
	private int feedUnseen;
	private long lastCallSecondShown = -1;
	/** Já avisamos o servidor que estamos olhando posições ao vivo? */
	private boolean watchSent;
	/** Já chegou a primeira lista de quem compartilha (a primeira não vira aviso: pode ser só a reconexão). */
	private boolean liveReceived;
	private long lastLocationRefresh;
	/** Pressão no controle de voltar/início. */
	final Spring homeBarPress = Spring.bouncy(0);
	int openApp = -1;
	String lastClock = "";
	/** O minuto (em relação ao relógio do sistema) em que a hora acima foi lida. */
	private long lastClockMinute = -1;
	double time;

	// Aviso no topo da tela (mensagem nova ou recado do servidor).
	private final Spring banner = Spring.smooth(0);
	private String bannerTitle = "", bannerText = "";
	private long bannerConversation = -1;
	/** O que tocar no aviso do topo faz, quando não é abrir uma conversa (por exemplo, abrir a pasta das fotos salvas). */
	private Runnable bannerAction;
	private String bannerGlyph = "messages";
	private double bannerUntil;
	private boolean pressedBanner;

	private int pressedIcon = -1;
	/** O dedo apertou o relógio da tela inicial (abre o Clima ao soltar em cima). */
	private boolean pressedClock;
	private boolean pressedHomeBar;
	private boolean pressedPhysicalHome;
	private boolean pressedContent;
	private boolean awake;
	private volatile boolean dirty = true;
	private boolean caretOn;
	private double lastScrollSoundTime = -1;
	/** Rolagem da roda ainda por entregar ao app, em cliques; sai aos poucos em {@link #step} para a lista deslizar. */
	private float pendingScroll;
	/** App que recebe a rolagem pendente; se outro app (ou nenhum) estiver à vista, o resto é descartado. */
	private AppContent pendingScrollTarget;
	/** Um clique da roda chegou e ainda não tocou o "tic" (um por clique, não um por fração entregue). */
	private boolean scrollTickArmed;

	// ------------------------------------------------------------------ papel de parede e enfeite de dezembro (1.5)

	/** Dezembro no computador do jogador; refeito a cada minuto (o mês vira com o jogo aberto). */
	private boolean christmas = Season.christmasNow();
	/** Último quadro da neve já pedido (a neve anda {@link #SNOW_FPS} vezes por segundo, só na tela inicial e de bloqueio). */
	private long snowFrame = -1;
	/** Quadros de neve por segundo. Cada um só cola a tela pronta e desenha os flocos por cima (ver {@link #render}). */
	static final int SNOW_FPS = 12;
	/** Um quadro de neve pedido (sem mais nada mudado: a tela pronta serve). */
	private boolean snowDirty;
	/** A tela pronta sem a neve, e se ela ficou velha (algo mudou desde que foi desenhada). */
	private BufferedImage snowBase;
	private boolean snowBaseStale = true;

	/** A foto do papel de parede (neste computador, vale em todo servidor) e o arquivo onde fica; null = sem foto / sem disco. */
	private volatile BufferedImage wallpaperPhoto;
	private volatile java.nio.file.Path wallpaperFile;
	/** Muda a cada foto nova, para o tema refazer a imagem pronta. */
	private volatile int wallpaperPhotoVersion;
	/** Foto esperando chegar inteira do servidor para virar papel de parede (-1 = nenhuma) e desde quando. */
	private long wallpaperPending = -1;
	private double wallpaperPendingSince;
	/** Lado maior da foto guardada (a tela tem ~400 pontos x 2,5 pixels). */
	static final int WALLPAPER_MAX_DIM = 1024;

	/** O papel de parede que vale agora (o id que o tema desenha). */
	String wallpaperKey() {
		String w = settings.wallpaper();
		if (Wallpapers.AUTO.equals(w)) {
			return seasonalActive() ? Wallpapers.CHRISTMAS : Wallpapers.DEFAULT;
		}
		if (Wallpapers.THEME.equals(w) || Wallpapers.CHRISTMAS.equals(w) && !seasonalActive()) {
			return Wallpapers.DEFAULT;
		}
		if (Wallpapers.PHOTO.equals(w)) {
			return wallpaperPhoto == null ? Wallpapers.DEFAULT : Wallpapers.PHOTO + ":" + wallpaperPhotoVersion;
		}
		return w;
	}

	/** A escolha que aparece marcada nos Ajustes (o "auto" aparece como o que está valendo: Natal em dezembro, senão o do tema). */
	String wallpaperChoice() {
		String key = wallpaperKey();
		return key.startsWith(Wallpapers.PHOTO) ? Wallpapers.PHOTO : key;
	}

	BufferedImage wallpaperPhoto() {
		return wallpaperPhoto;
	}

	/** Dezembro e o enfeite ligado: neve na tela inicial e de bloqueio, pisca-pisca embaixo da barra de status. */
	boolean seasonalActive() {
		return settings.seasonal() && christmas && !still;
	}

	/** Dezembro (para os Ajustes mostrarem a chave do enfeite e o papel de parede de Natal). */
	boolean isChristmasSeason() {
		return christmas;
	}

	void setWallpaper(String id) {
		changeSettings(s -> s.setWallpaper(id));
	}

	void setSeasonal(boolean on) {
		changeSettings(s -> s.setSeasonal(on));
	}

	/**
	 * Arquivo da foto do papel de parede (no jogo, {@code <jogo>/handyphone/wallpaper.jpg}); lê a que já existe fora da thread de
	 * desenho. O arquivo é tratado como suspeito: tamanho máximo, sem link e só JPEG básico ({@code PhotoCodec.decodeStored}).
	 */
	public void setWallpaperFile(java.nio.file.Path file) {
		wallpaperFile = file;
		if (file == null) {
			return;
		}
		IMAGE_WORK.execute(() -> {
			try {
				if (java.nio.file.Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS) && java.nio.file.Files.size(file) <= 4L << 20) {
					BufferedImage img = dev.migzu.handyphone.photo.PhotoCodec.decodeStored(java.nio.file.Files.readAllBytes(file));
					synchronized (PhoneOS.this) {
						wallpaperPhoto = img;
						wallpaperPhotoVersion++;
						dirty = true;
					}
				}
			} catch (IOException | RuntimeException | dev.migzu.handyphone.photo.PhotoCodec.PhotoException e) {
				// Arquivo estragado ou estranho: fica o papel de parede do tema.
			}
		});
	}

	/** Usa uma foto (da galeria ou de uma conversa) como papel de parede: baixa inteira, guarda neste computador e troca. */
	void useAsWallpaper(long photoId) {
		wallpaperPending = photoId;
		wallpaperPendingSince = time;
		dirty = true;
	}

	/** Troca a foto do papel de parede, escolhe "Foto" e grava o arquivo (se houver disco), fora da thread de desenho. */
	void setWallpaperImage(BufferedImage img) {
		BufferedImage copy = fitWallpaper(img);
		wallpaperPhoto = copy;
		wallpaperPhotoVersion++;
		changeSettings(s -> s.setWallpaper(Wallpapers.PHOTO));
		dirty = true;
		java.nio.file.Path file = wallpaperFile;
		if (file != null) {
			IMAGE_WORK.execute(() -> {
				try {
					java.nio.file.Files.createDirectories(file.getParent());
					java.nio.file.Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
					if (javax.imageio.ImageIO.write(copy, "jpg", tmp.toFile())) {
						java.nio.file.Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					}
				} catch (IOException | RuntimeException e) {
					// Sem disco: vale só até fechar o jogo.
				}
			});
		}
	}

	/** Cópia RGB, reduzida se passar de {@link #WALLPAPER_MAX_DIM}. */
	private static BufferedImage fitWallpaper(BufferedImage img) {
		float k = Math.min(1f, WALLPAPER_MAX_DIM / (float) Math.max(img.getWidth(), img.getHeight()));
		int w = Math.max(1, Math.round(img.getWidth() * k)), h = Math.max(1, Math.round(img.getHeight() * k));
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.drawImage(img, 0, 0, w, h, null);
		g.dispose();
		return out;
	}

	private void stepWallpaper() {
		if (wallpaperPending < 0) {
			return;
		}
		long id = wallpaperPending;
		BufferedImage full = data.photos.full(id, backend, time);
		if (full != null) {
			wallpaperPending = -1;
			setWallpaperImage(full);
			photoNotice(Lang.t("handyphone.photo.wallpaper_set"), false);
		} else if (data.photos.isGone(id) || time - wallpaperPendingSince > EXPORT_TIMEOUT) {
			wallpaperPending = -1;
			photoNotice(Lang.t("handyphone.photo.wallpaper_failed"), true);
		}
	}

	/** Pisca-pisca logo abaixo da barra de status (o tema chama depois da barra), some com um app aberto. */
	void drawGarland(Graphics2D g, float x, float y, float w, float appOpen) {
		if (seasonalActive()) {
			Wallpapers.garland(g, x, y, w, 1f - Ui.clamp01(appOpen * 1.6f));
		}
	}

	/** Quanto da neve aparece: some com um app aberto, uma janela de confirmação ou o aviso do topo. */
	private float snowAlpha() {
		if (!seasonalActive() || modal != null || callScreenVisible() || welcomeOpen) {
			return 0f;
		}
		return (1f - Ui.clamp01(openApp >= 0 ? appOpen.f() : 0f)) * (1f - Ui.clamp01(banner.f()));
	}

	public PhoneOS() {
		for (int i = 0; i < press.length; i++) {
			press[i] = Spring.bouncy(0);
		}
	}

	// ------------------------------------------------------------------ estado

	/** Acordado = jogador levantou o celular para usar. Dormindo = tela de bloqueio. */
	boolean isAwake() {
		return awake;
	}

	public void setAwake(boolean awake) {
		if (this.awake == awake) {
			return;
		}
		this.awake = awake;
		unlock.target = awake ? 1 : 0;
		if (awake) {
			// Celular puxado: o clima pode ter mudado com ele guardado (outra dimensão, outro bioma); pede no próximo passo.
			weatherAskedAt = Long.MIN_VALUE / 2;
		}
		playSound(awake ? PhoneSound.SCREEN_ON : PhoneSound.SCREEN_OFF);
		if (!awake) {
			releasePointer();
			if (welcomeOpen && (welcome.showingNews() || welcome.showingTour())) {
				// As Novidades e o tour não esperam a próxima puxada: guardou, acabou (nunca aparecem duas vezes).
				welcomeOpen = false;
			}
		} else if (content() != null) {
			content().resumed(this);
		}
		if (awake && welcomeEnabled && !welcomeOpen) {
			if (!settings.welcomeDone()) {
				showWelcome();
			} else if (!NEWS_VERSION.equals(settings.newsSeen())) {
				showNews();
			} else if (!settings.tourOffered()) {
				// Quem já usava o mod (1.8.1): a oferta do tour uma vez, numa puxada depois das Novidades.
				offerTour();
			}
		}
		dirty = true;
	}

	// ------------------------------------------------------------------ assistente de boas-vindas (1.5)

	/** O jogo liga o assistente na primeira puxada (com o handyphone.json já lido). */
	public void setWelcomeEnabled(boolean enabled) {
		welcomeEnabled = enabled;
	}

	boolean welcomeVisible() {
		return welcomeOpen;
	}

	/** Abre o assistente do começo (primeira puxada, ou Ajustes > Rever introdução). Quem começa pelo assistente não vê as Novidades. */
	void showWelcome() {
		welcome.reset();
		welcomeOpen = true;
		changeSettings(s -> s.setNewsSeen(NEWS_VERSION));
		releasePointer();
		dirty = true;
	}

	/** A versão das Novidades de agora: aparecem uma vez para quem atualizou (marcadas já ao aparecer: fechar no meio não as repete). */
	public static final String NEWS_VERSION = "1.8";

	/** Abre as Novidades (sozinho, uma vez; ou pelo app Sobre, quantas vezes o jogador quiser). */
	void showNews() {
		welcome.reset();
		welcome.startNews(this);
		welcomeOpen = true;
		changeSettings(s -> s.setNewsSeen(NEWS_VERSION));
		releasePointer();
		dirty = true;
	}

	/** Terminou ou pulou: não aparece de novo. */
	void finishWelcome() {
		shortcutKeys().cancelCapture();
		welcomeOpen = false;
		boolean wizard = !welcome.showingNews() && !welcome.showingTour();
		if (wizard) {
			changeSettings(s -> s.setWelcomeDone(true));
		}
		playSound(PhoneSound.APP_CLOSE);
		dirty = true;
		if (wizard && !settings.tourOffered()) {
			offerTour();
		}
	}

	// ------------------------------------------------------------------ tour e dicas de primeira vez (1.8.1)

	/** Pergunta uma vez se o jogador quer conhecer o celular (ao fim das boas-vindas, ou uma puxada depois de atualizar). */
	void offerTour() {
		if (modal != null || callScreenVisible()) {
			return;
		}
		changeSettings(s -> s.setTourOffered(true));
		modal = new ConfirmDialog(Lang.t("handyphone.tour.offer.title"), Lang.t("handyphone.tour.offer.text"), Lang.t("handyphone.tour.offer.yes"),
			false, null, () -> showTour(0), () -> { }).noLabel(Lang.t("handyphone.tour.offer.no"));
		dirty = true;
	}

	/** Abre o tour no capítulo dado (pela oferta, ou pelo app Sobre, quantas vezes o jogador quiser). */
	void showTour(int chapter) {
		welcome.reset();
		welcome.startTour(this, chapter);
		welcomeOpen = true;
		changeSettings(s -> s.setTourOffered(true));
		releasePointer();
		dirty = true;
	}

	/** O app que acabou de abrir e ainda pode ganhar a dica de primeira vez (mostrada quando a abertura termina). */
	private String pendingTip;

	private void queueTip(String appId) {
		boolean want = welcomeEnabled && settings.controlsHint() && !settings.tipSeen(appId) && TipCard.APPS.contains(appId)
			&& !TipCard.items(appId).isEmpty();
		pendingTip = want ? appId : null;
	}

	/** Mostra a dica pendente quando o app terminou de abrir e nada está por cima; saiu do app antes, perdeu a vez (e volta na próxima). */
	private void stepTip() {
		String id = pendingTip;
		if (id == null) {
			return;
		}
		if (!id.equals(openAppId())) {
			pendingTip = null;
			return;
		}
		if (!awake || appOpen.value < 0.97 || modal != null || callScreenVisible() || welcomeOpen) {
			return;
		}
		pendingTip = null;
		App app = apps.get(openApp);
		changeSettings(s -> s.setTipSeen(id));
		modal = new TipCard(id, app.c1(), app.c2(), () -> { });
		dirty = true;
	}

	/** A janela aberta agora (para os testes); null sem janela. */
	ConfirmDialog modalShown() {
		return modal;
	}

	/** A dica aberta agora (para os testes); null sem dica. */
	TipCard tipShown() {
		return modal instanceof TipCard t ? t : null;
	}

	/**
	 * Papel de parede escolhido no assistente. "Padrão" deixa o "nunca escolheu" (o Natal automático continua valendo nos próximos
	 * dezembros); em dezembro, com o de Natal à vista, "Padrão" é uma recusa clara do de Natal e fica o do tema.
	 */
	void welcomeWallpaper(String id) {
		if (Wallpapers.THEME.equals(id)) {
			setWallpaper(seasonalActive() ? Wallpapers.THEME : Wallpapers.AUTO);
		} else {
			setWallpaper(id);
		}
	}

	/** Espaço livre no alto e embaixo da tela para o assistente (a ilha do Moderno, a barra de início). */
	float welcomeTopInset() {
		return "modern".equals(theme.id()) ? 26f : 4f;
	}

	float welcomeBottomInset() {
		return "modern".equals(theme.id()) ? 12f : 2f;
	}

	private void drawWelcome(Graphics2D g) {
		if (!welcomeOpen) {
			return;
		}
		float[] screen = theme.screen();
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(screen[0], screen[1], screen[2], screen[3]));
		welcome.render(g, this, screen[0], screen[1], screen[2], screen[3], accentOr(theme.accent()));
		g.setClip(oldClip);
	}

	public boolean isAppOpen() {
		return openApp >= 0 && appOpen.target > 0.5;
	}

	/** Id do app aberto, ou null na tela inicial. */
	public String openAppId() {
		return isAppOpen() ? apps.get(openApp).id() : null;
	}

	/** Conteúdo do app aberto, ou null (tela inicial ou app ainda sem conteúdo). */
	AppContent content() {
		if (still && isAppOpen() && stillActivity != PhonePayloads.ACTIVITY_HOME) {
			return stillContent;
		}
		return isAppOpen() ? contents.get(apps.get(openApp).id()) : null;
	}

	/**
	 * O que a tela mostra agora, para os outros verem (1.7, Ajustes > Privacidade > "O que faço"): ligação na tela, câmera (gravando ou não),
	 * mensagens ou mapa; o resto (tela inicial, outros apps, boas-vindas) é a tela inicial. Quem chama segura a trava.
	 */
	public int activity() {
		if (!awake) {
			return PhonePayloads.ACTIVITY_HOME;
		}
		if (data.call.state != PhoneData.CALL_NONE && callScreenVisible()) {
			return PhonePayloads.ACTIVITY_CALL;
		}
		// O alvo, não a animação: com o celular fora da vista (F5) a tela não é desenhada e a animação fica parada.
		if (welcomeOpen || !isAppOpen()) {
			return PhonePayloads.ACTIVITY_HOME;
		}
		return switch (openAppId()) {
			case "camera" -> recording() ? PhonePayloads.ACTIVITY_RECORDING : PhonePayloads.ACTIVITY_CAMERA;
			case "messages" -> PhonePayloads.ACTIVITY_MESSAGES;
			case "map" -> PhonePayloads.ACTIVITY_MAP;
			case "feed" -> PhonePayloads.ACTIVITY_FEED;
			default -> PhonePayloads.ACTIVITY_HOME;
		};
	}

	/** Botão "voltar"/início. Retorna false se já estava na tela inicial. */
	public boolean back() {
		focusBack = true;
		if (modal != null) {
			cancelModal();
			playSound(PhoneSound.APP_CLOSE);
			return true;
		}
		if (callScreenVisible()) {
			// A ligação não se desfaz ao voltar: a tela é minimizada (ou, encerrada, dispensada). Quem está tocando não minimiza.
			int state = data.call.state;
			if (state == PhoneData.CALL_INCOMING) {
				return false;
			}
			if (state == PhoneData.CALL_ENDED) {
				dismissCall();
			} else {
				data.call.minimized = true;
				dirty = true;
			}
			playSound(PhoneSound.APP_CLOSE);
			return true;
		}
		if (welcomeOpen) {
			welcome.back(this);
			playSound(PhoneSound.APP_CLOSE);
			dirty = true;
			return true;
		}
		if (!isAppOpen()) {
			return false;
		}
		dirty = true;
		AppContent content = content();
		if (content == null || !content.back(this)) {
			appOpen.target = 0;
		}
		playSound(PhoneSound.APP_CLOSE);
		return true;
	}

	/** Abre um app direto, sem a animação de abertura (usado para ir de um app a outro). */
	void launch(String appId) {
		if ("music".equals(appId)) {
			sideCardDismissed = null; // abrir a Música traz o cartão fechado de volta
		}
		int page = pageOf(appId);
		if (page >= 0 && page != homePage) {
			homePage = page;
			rebuildApps(false);
		}
		for (int i = 0; i < apps.size(); i++) {
			if (apps.get(i).id().equals(appId)) {
				boolean changing = !isAppOpen() || openApp != i;
				boolean switching = isAppOpen();
				openApp = i;
				appOpen.target = 1;
				if (switching) {
					appOpen.snap(1);
				}
				AppContent content = contents.get(appId);
				// Destaque da roda: o app recomeça do jeito de sempre e a tela inicial volta para o ícone dele.
				homeFocus = "icon:" + appId;
				focusTrail.removeIf(e -> e.getKey() == content);
				seenApp(appId);
				if (changing) {
					queueTip(appId);
				}
				if (content != null) {
					content.opened(this);
				}
				if (changing) {
					playSound(PhoneSound.APP_OPEN);
				}
				dirty = true;
			}
		}
	}

	// ------------------------------------------------------------------ bolinhas de notificação na tela do jogo (1.5)

	/** O que o HUD mostra; pode ser lido a qualquer momento, sem a trava. */
	public PhoneData.Badges badges() {
		PhoneData.Badges b = badges;
		if (!settings.hudIcons()) {
			return PhoneData.Badges.NONE;
		}
		// Só os tipos escolhidos em Ajustes > Notificações (os outros continuam contando, para voltarem certos ao religar).
		boolean all = true;
		for (int type = 0; type < 4; type++) {
			all &= settings.hudShows(type);
		}
		if (all) {
			return b;
		}
		List<Integer> order = b.order().stream().filter(settings::hudShows).toList();
		return new PhoneData.Badges(settings.hudShows(0) ? b.messages() : 0, settings.hudShows(1) ? b.missed() : 0,
			settings.hudShows(2) ? b.live() : 0, settings.hudShows(3) ? b.feed() : 0, order);
	}

	/** Refaz os contadores (barato: soma das não lidas e uma passada nos recentes). Chamado a cada mudança e a cada passo. */
	private void publishBadges() {
		long seen = settings.callsSeenAt();
		int missed = 0;
		for (PhoneData.CallLogEntry e : data.callLog) {
			if (!e.outgoing() && !e.answered() && e.time() > seen) {
				missed++;
			}
		}
		int[] counts = {data.unreadTotal() + data.invites.size(), missed, liveUnseen.size(), feedUnseen};
		PhoneData.Badges old = badges;
		boolean changed = false;
		for (int type = counts.length - 1; type >= 0; type--) {
			// De trás para frente: se várias crescem juntas (a lista inteira ao entrar), a de mensagens fica na frente.
			if (counts[type] > old.count(type)) {
				badgeOrder.remove(Integer.valueOf(type));
				badgeOrder.add(0, type);
				changed = true;
			}
		}
		changed |= badgeOrder.removeIf(type -> counts[type] <= 0);
		if (changed || counts[0] != old.messages() || counts[1] != old.missed() || counts[2] != old.live() || counts[3] != old.feed()) {
			badges = new PhoneData.Badges(counts[0], counts[1], counts[2], counts[3], List.copyOf(badgeOrder));
		}
	}

	// ------------------------------------------------------------------ fotos de perfil (1.5)

	/** O servidor tem fotos de perfil (mandou o "olá" ao entrar). */
	private boolean avatarsAvailable;

	private record AvatarEntry(BufferedImage image, double askedAt, boolean answered) {
	}

	/** Fotos de perfil já pedidas ("tipo:chave"), as usadas há mais tempo saem primeiro. */
	private final java.util.LinkedHashMap<String, AvatarEntry> avatarCache = new java.util.LinkedHashMap<>(64, 0.75f, true);
	private static final int MAX_AVATARS = 200;
	/** Lado máximo aceito de uma foto de perfil vinda do servidor (ele manda 160 px). */
	private static final int MAX_AVATAR_PX = 256;
	/** Pedidos de foto neste segundo (uma lista cheia de contatos não manda dezenas de pedidos de uma vez). */
	private int avatarAsks;
	private long avatarAskSecond;

	boolean avatarsAvailable() {
		return avatarsAvailable;
	}

	/** A foto de perfil da chave, ou null (sem foto, ainda não chegou, ou o servidor não tem). Pede ao servidor na primeira vez. */
	BufferedImage avatarImage(int kind, String key) {
		if (!avatarsAvailable || key == null || key.isEmpty()) {
			return null;
		}
		String k = kind + ":" + key;
		AvatarEntry e = avatarCache.get(k);
		if (e == null || !e.answered() && time - e.askedAt() > 10) {
			long second = System.currentTimeMillis() / 1000;
			if (second != avatarAskSecond) {
				avatarAskSecond = second;
				avatarAsks = 0;
			}
			if (avatarAsks < 12) {
				avatarAsks++;
				backend.avatarGet(kind, key);
				avatarCache.put(k, new AvatarEntry(e == null ? null : e.image(), time, false));
				while (avatarCache.size() > MAX_AVATARS) {
					avatarCache.remove(avatarCache.keySet().iterator().next());
				}
			}
			return e == null ? null : e.image();
		}
		return e.image();
	}

	/** Chegou uma foto (ou "sem foto", ou "mudou", ou o olá do servidor). */
	public void applyAvatar(int kind, String key, int version, BufferedImage image) {
		if (kind == dev.migzu.handyphone.net.PhonePayloads.AVATAR_HELLO) {
			avatarsAvailable = true;
			dirty = true;
			return;
		}
		String k = kind + ":" + key;
		if (version == dev.migzu.handyphone.net.PhonePayloads.AVATAR_STALE) {
			avatarCache.remove(k);
		} else {
			// Só a resposta de um pedido que o celular fez (um servidor hostil não enche o cache com chaves que ninguém pediu), e só imagem
			// pequena (o servidor manda 160 px; uma de 1024 px ocuparia 4 MB por chave).
			AvatarEntry pending = avatarCache.get(k);
			if (pending == null || pending.answered()) {
				return;
			}
			if (image != null && (image.getWidth() > MAX_AVATAR_PX || image.getHeight() > MAX_AVATAR_PX)) {
				image = null;
			}
			avatarCache.put(k, new AvatarEntry(version == 0 ? null : image, time, true));
		}
		dirty = true;
	}

	/** Esquece a foto (a própria acabou de mudar): no próximo desenho pede de novo. {@code key} null = a do próprio jogador. */
	void forgetAvatar(int kind, String key) {
		String own = kind == dev.migzu.handyphone.net.PhonePayloads.AVATAR_FEED ? data.feedMe : data.number;
		avatarCache.remove(kind + ":" + (key != null ? key : own));
	}

	/** Abre a Galeria para escolher a foto de perfil (do celular, do scroll.in ou de um grupo) e volta ao app de onde veio. */
	void startAvatarPick(int kind, long target) {
		String origin = openAppId();
		data.feedEligible = null;
		backend.avatarEligible();
		launch("gallery");
		gallery.startAvatarPick(kind, target, origin);
	}

	// ------------------------------------------------------------------ grupos (1.5)

	/** O servidor mandou os convites pendentes (também o sinal de que ele sabe convidar). Avisa dos novos. */
	public void applyGroupInvites(List<PhoneData.Invite> list) {
		boolean first = !data.groupsV2;
		data.groupsV2 = true;
		if (!first) {
			for (PhoneData.Invite fresh : list) {
				boolean known = data.invites.stream().anyMatch(i -> i.conversation() == fresh.conversation());
				if (!known) {
					notificationBanner(fresh.title(), Lang.t("handyphone.banner.group_invite", data.displayName(fresh.inviter())), "messages");
					playSound(PhoneSound.NOTIFICATION_GROUP);
				}
			}
		}
		data.invites.clear();
		data.invites.addAll(list);
		publishBadges();
		dirty = true;
	}

	public void applyGroupInfo(PhoneData.GroupInfo info) {
		data.groupInfo = info;
		dirty = true;
	}

	/** A aba Atividade do scroll.in foi vista: zera a bolinha e o selo do ícone (como ler as mensagens). */
	void seenFeedActivity() {
		if (feedUnseen != 0) {
			feedUnseen = 0;
			publishBadges();
			dirty = true;
		}
	}

	/** Contagem crua (sem as chaves do HUD), para o selo dos ícones na tela inicial. */
	int iconBadge(String appId) {
		PhoneData.Badges b = badges;
		return switch (appId) {
			case "messages" -> b.messages();
			case "phone" -> b.missed();
			case "map" -> b.live();
			case "feed" -> b.feed();
			default -> 0;
		};
	}

	/** Abrir o app zera a bolinha dele (as mensagens zeram ao serem lidas, conversa por conversa; o scroll.in, ao ver a Atividade). */
	private void seenApp(String appId) {
		switch (appId) {
			case "phone" -> {
				long newest = System.currentTimeMillis();
				for (PhoneData.CallLogEntry e : data.callLog) {
					newest = Math.max(newest, e.time());
				}
				long at = newest;
				changeSettings(s -> s.setCallsSeenAt(at));
			}
			case "map" -> liveUnseen.clear();
			default -> {
			}
		}
		publishBadges();
	}

	/** Vai para a conversa individual com um número (o servidor cria se ainda não existir). */
	void openChatWith(String number) {
		launch("messages");
		backend.openDirect(number);
	}

	/** Abre o formulário de contato; {@code existing} null = contato novo com o número preenchido. */
	void editContact(String existing, String prefillNumber) {
		launch("contacts");
		contacts.edit(this, existing, prefillNumber);
	}

	public String themeId() {
		return theme.id();
	}

	/** De qual tema vêm os sons: o escolhido em Ajustes > Sons, ou o tema em uso (automático). */
	public String soundThemeId() {
		String id = settings.soundTheme();
		return id.isEmpty() ? theme.id() : id;
	}

	/** Troca o estilo da interface. Ids desconhecidos são ignorados. */
	public void setTheme(String id) {
		if (switchTheme(id)) {
			settings.setTheme(id);
			playSound(PhoneSound.THEME_CHANGE);
			themeListener.accept(id);
			settingsListener.run();
		}
	}

	private boolean switchTheme(String id) {
		for (Theme candidate : themes) {
			if (candidate.id().equals(id) && candidate != theme) {
				theme.releaseCaches();
				theme = candidate;
				rebuildApps(false);
				dirty = true;
				return true;
			}
		}
		return false;
	}

	/** Cor do destaque da roda: a escolhida nos Ajustes, ou um tom diferente da cor de destaque dos botões (automática). */
	int highlightColor() {
		int chosen = settings.highlightColor();
		if (chosen >= 0) {
			return chosen;
		}
		int base = accentOr(theme.accent()).getRGB() & 0xFFFFFF;
		float[] hsb = Color.RGBtoHSB((base >> 16) & 0xFF, (base >> 8) & 0xFF, base & 0xFF, null);
		// Branco, preto e cinzas não têm cor para dar um tom: virariam um cinza que parece contorno. Usa a cor do tema.
		if (hsb[1] < 0.18f) {
			base = theme.accent().getRGB() & 0xFFFFFF;
		}
		return highlightTone(base);
	}

	/**
	 * Um tom diferente da mesma cor, para o destaque não sumir em cima de um botão da cor de destaque: cor escura ou média fica
	 * mais clara e menos saturada (um tom pastel); cor já clara fica mais escura.
	 */
	static int highlightTone(int rgb) {
		float[] hsb = Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
		float luma = (0.2126f * ((rgb >> 16) & 0xFF) + 0.7152f * ((rgb >> 8) & 0xFF) + 0.0722f * (rgb & 0xFF)) / 255f;
		float s, b;
		if (luma < 0.62f) {
			s = hsb[1] * 0.55f;
			b = Math.min(1f, hsb[2] + 0.38f);
		} else {
			s = Math.min(1f, hsb[1] * 1.1f);
			b = hsb[2] * 0.58f;
		}
		return Color.HSBtoRGB(hsb[0], s, b) & 0xFFFFFF;
	}

	/** A cor de destaque escolhida nos Ajustes, ou {@code themeColor} se o jogador deixou na automática. */
	Color accentOr(Color themeColor) {
		int rgb = settings.accent();
		if (rgb < 0) {
			return themeColor;
		}
		if (accentColor == null || (accentColor.getRGB() & 0xFFFFFF) != rgb) {
			accentColor = new Color(rgb);
		}
		return accentColor;
	}

	private Color accentColor;
	private ShortcutKeys shortcutKeys = ShortcutKeys.NONE;
	private volatile String modVersion = "";

	/** Área de transferência do computador (no jogo, a do Minecraft); sem jogo, nada. */
	private volatile java.util.function.Consumer<String> clipboard = text -> {
	};

	public void setClipboard(java.util.function.Consumer<String> clipboard) {
		this.clipboard = clipboard == null ? text -> {
		} : clipboard;
	}

	/** Abre um endereço no navegador do computador (no jogo, pelo Minecraft); sem jogo, nada. */
	private volatile java.util.function.Consumer<String> linkOpener = url -> {
	};

	public void setLinkOpener(java.util.function.Consumer<String> opener) {
		this.linkOpener = opener == null ? url -> {
		} : opener;
	}

	/** Só para endereços fixos do próprio celular (o app Sobre), nunca texto vindo de mensagens ou do servidor. */
	void openLink(String url) {
		linkOpener.accept(url);
	}

	/** Copia um texto para a área de transferência do computador (para colar no chat do jogo ou no celular de outro jogador). */
	void copyText(String text) {
		clipboard.accept(text);
	}

	public void setShortcutKeys(ShortcutKeys keys) {
		shortcutKeys = keys == null ? ShortcutKeys.NONE : keys;
	}

	ShortcutKeys shortcutKeys() {
		return shortcutKeys;
	}

	/** Versão do mod, mostrada em Ajustes > Sobre. */
	public void setModVersion(String version) {
		modVersion = version == null ? "" : version;
	}

	String modVersion() {
		return modVersion;
	}

	/** Pede um redesenho (a ponte da tecla avisa quando a captura termina). */
	public void markDirty() {
		dirty = true;
	}

	/** As opções atuais (só leitura fora deste pacote: os setters do {@link PhoneSettings} não são públicos). */
	public PhoneSettings settings() {
		return settings;
	}

	/**
	 * Aplica opções lidas do disco, sem som e sem avisar quem salva. Um tema desconhecido fica no padrão; o resto é corrigido
	 * para a faixa válida.
	 */
	public void applySettings(PhoneSettings loaded) {
		PhoneSettings s = loaded.copy().normalize();
		if (!switchTheme(s.theme()) && !theme.id().equals(s.theme())) {
			s.setTheme(theme.id());
		}
		settings.setTheme(s.theme());
		settings.setAccent(s.accent());
		settings.setHighlight(s.highlight());
		settings.setHighlightColor(s.highlightColor());
		settings.setCursorStyle(s.cursorStyle());
		settings.setScrollSpeed(s.scrollSpeed());
		settings.setHandSway(s.handSway());
		settings.setControlsHint(s.controlsHint());
		settings.setUiSounds(s.uiSounds());
		settings.setKeyboardSounds(s.keyboardSounds());
		settings.setVolume(s.volume());
		settings.setSoundTheme(themes.stream().anyMatch(t -> t.id().equals(s.soundTheme())) ? s.soundTheme() : "");
		settings.setNotifyBanner(s.notifyBanner());
		settings.setNotifySound(s.notifySound());
		settings.setWallpaper(s.wallpaper());
		settings.setSeasonal(s.seasonal());
		settings.setWelcomeDone(s.welcomeDone());
		settings.setNewsSeen(s.newsSeen());
		settings.setTourOffered(s.tourOffered());
		for (String app : TipCard.APPS) {
			if (s.tipSeen(app)) {
				settings.setTipSeen(app);
			}
		}
		settings.setHudIcons(s.hudIcons());
		for (int type = 0; type < 4; type++) {
			settings.setHudShows(type, s.hudShows(type));
		}
		settings.setCallsSeenAt(s.callsSeenAt());
		// Estes não eram lidos do arquivo (desde a 1.3 voltavam ao padrão ao abrir o jogo).
		settings.setShowToOthers(s.showToOthers());
		settings.setShowActivity(s.showActivity());
		settings.setShowNumber(s.showNumber());
		settings.setLocalCopies(s.localCopies());
		settings.setLocalPhotosMb(s.localPhotosMb());
		settings.setCameraGrid(s.cameraGrid());
		settings.setCameraTimer(s.cameraTimer());
		settings.setCallCameraMode(s.callCameraMode());
		settings.setVoicePublic(s.voicePublic());
		settings.setVoiceSpeed(s.voiceSpeed());
		settings.setSoundMode(s.soundMode());
		settings.setRingtone(knownTone(s.ringtone()));
		settings.setMessageTone(knownTone(s.messageTone()));
		settings.setContactTones(s.contactTones());
		settings.setMediaVolume(s.mediaVolume());
		settings.setMusicShuffle(s.musicShuffle());
		settings.setSideCard(s.sideCard());
		settings.setMusicRepeat(s.musicRepeat());
		music.setShuffle(s.musicShuffle());
		music.setRepeat(s.musicRepeat());
		music.out().setVolume(s.mediaVolume() / 100f);
		publishRing();
		dirty = true;
	}

	/** Muda uma opção; se mudou de fato, redesenha e avisa quem salva. Devolve se mudou. */
	boolean changeSettings(java.util.function.Predicate<PhoneSettings> change) {
		if (!change.test(settings)) {
			return false;
		}
		publishRing();
		dirty = true;
		settingsListener.run();
		return true;
	}

	/** Avisado quando o jogador troca o estilo, para a escolha ser salva. */
	public void setThemeListener(Consumer<String> listener) {
		themeListener = listener;
	}

	/** Avisado quando qualquer ajuste do celular (estilo ou sons) muda. */
	public void setSettingsListener(Runnable listener) {
		settingsListener = listener;
	}

	/** Ouvinte chamado quando o celular precisa tocar um efeito sonoro. */
	public void setSoundListener(Consumer<PhoneSound> listener) {
		soundListener = listener;
	}

	public boolean uiSounds() {
		return settings.uiSounds();
	}

	/** Ajustes > Privacidade > Mostrar o celular aos outros. */
	/** Ajustes > Privacidade (1.7): {@link PhoneSettings#VIEW_HIDDEN}, {@code VIEW_PHONE} ou {@code VIEW_ACTIVITY}. */
	public void setOthersView(int view) {
		changeSettings(s -> s.setOthersView(view));
	}

	public void setShowToOthers(boolean show) {
		changeSettings(s -> s.setShowToOthers(show));
	}

	public void setUiSounds(boolean enabled) {
		changeSettings(s -> s.setUiSounds(enabled));
	}

	public boolean keyboardSounds() {
		return settings.keyboardSounds();
	}

	public void setKeyboardSounds(boolean enabled) {
		changeSettings(s -> s.setKeyboardSounds(enabled));
	}

	void playSound(PhoneSound sound) {
		if (sound == null) {
			return;
		}
		if (sound.group() == PhoneSound.Group.KEYBOARD && !settings.keyboardSounds()) {
			return;
		}
		if ((sound == PhoneSound.NOTIFICATION || sound == PhoneSound.NOTIFICATION_GROUP) && !settings.notifySound()) {
			return;
		}
		if ((sound.group() == PhoneSound.Group.UI || sound.group() == PhoneSound.Group.NOTIFICATION) && !settings.uiSounds()) {
			return;
		}
		if (sound == PhoneSound.NOTIFICATION || sound == PhoneSound.NOTIFICATION_GROUP || sound == PhoneSound.RINGTONE) {
			// Modo do celular (1.7): vibrar treme o aparelho no lugar do som; silencioso não faz nada.
			if (settings.soundMode() == PhoneSettings.MODE_VIBRATE) {
				vibrate(450);
				return;
			}
			if (settings.soundMode() == PhoneSettings.MODE_SILENT) {
				return;
			}
			if (sound != PhoneSound.RINGTONE) {
				playMessageTone(sound);
				return;
			}
		}
		soundListener.accept(sound);
	}

	void playScrollTick() {
		if (!scrollTickArmed) {
			return;
		}
		if (time - lastScrollSoundTime >= SCROLL_SOUND_INTERVAL) {
			scrollTickArmed = false;
			lastScrollSoundTime = time;
			playSound(PhoneSound.SCROLL_TICK);
		}
	}

	/** Centro do ícone de um app na tela inicial, em coordenadas da face. */
	/** O clima recebido do servidor (para os testes de jogo): as marcas {@code PhonePayloads.WEATHER_*}. */
	public int weatherFlags() {
		return data.weatherFlags;
	}

	/** O relógio da chuva recebido (-1 sem previsão) e se a previsão já foi calculada (para os testes de jogo). */
	public int weatherRainTime() {
		return data.weatherRain;
	}

	public boolean weatherForecastReady() {
		return data.forecast != null;
	}

	/** Centro do relógio da tela inicial (tocar abre o Clima), ou null se o tema não tem (para os testes de jogo). */
	public float[] clockCenter() {
		float[] b = theme.clockBox(this);
		return b == null ? null : new float[] {b[0] + b[2] / 2f, b[1] + b[3] / 2f};
	}

	public float[] iconCenter(String appId) {
		for (int i = 0; i < apps.size(); i++) {
			if (apps.get(i).id().equals(appId)) {
				return theme.iconCenter(this, i);
			}
		}
		throw new IllegalArgumentException("Unknown app: " + appId);
	}

	/** Centro de uma área clicável do app aberto (pela chave, do último desenho), em coordenadas da face; null se não existe. Para os testes. */
	public float[] areaCenter(String key) {
		AppContent c = content();
		float[] r = c == null ? null : c.focusTargets().get(key);
		return r == null ? null : new float[] {r[0] + r[2] / 2f, r[1] + r[3] / 2f};
	}

	/** Centro da primeira área clicável do app aberto cuja chave começa com {@code prefix}, ou null. Para os testes. */
	public float[] firstAreaCenter(String prefix) {
		AppContent c = content();
		if (c == null) {
			return null;
		}
		for (String key : c.focusTargets().keySet()) {
			if (key.startsWith(prefix)) {
				return areaCenter(key);
			}
		}
		return null;
	}

	public void step(double dt) {
		time += dt;
		stepScroll(dt);
		if (callVideoMode() && callVideo.atlas() != callAtlasDrawn && (callAtlasDrawn == null || !callVideoOnGlassUsed)) {
			// Videochamada: o primeiro atlas (o furo precisa ser aberto) e, com o vídeo na imagem, cada atlas novo.
			dirty = true;
		}
		unlock.step(dt);
		appOpen.step(dt);
		homeBarPress.step(dt);
		banner.step(dt);
		for (Spring s : press) {
			s.step(dt);
		}
		if (openApp >= 0 && appOpen.target == 0 && appOpen.value < 0.002) {
			openApp = -1;
			appOpen.snap(0);
			// Um último desenho sem o app: a mola já parou, e a tela ficaria presa no quadro do fim da animação (o app quase
			// transparente por cima da tela inicial, o "fantasma" visto ao voltar do Mapa).
			dirty = true;
		}
		if (banner.target > 0 && time > bannerUntil) {
			banner.target = 0;
		}
		// O visor só captura enquanto o app Câmera está à vista; um quadro novo pede redesenho.
		boolean wantPreview = awake && "camera".equals(openAppId());
		if (wantPreview != previewWanted) {
			previewWanted = wantPreview;
			camera.setPreviewActive(wantPreview);
			lastPreview = null;
			dirty = true;
		}
		if (previewWanted) {
			BufferedImage frame = camera.preview();
			if (frame != lastPreview) {
				lastPreview = frame;
				dirty = true;
			}
		}
		if (time - flashAt < SHOT_ANIMATION + 0.05) {
			dirty = true;
		}
		if (time - callModeShownAt < CALL_MODE_LABEL_SECONDS + 0.05) {
			// O nome do modo da câmera da chamada, sumindo no fim.
			dirty = true;
		}
		publishBadges();
		stepTip();
		stepCountdown();
		stepRecording();
		stepClip();
		stepVoice();
		stepTyping();
		stepWeather();
		stepExport();
		stepWallpaper();
		expireCall();
		PhoneData.Call call = data.call;
		if (awake && call.state != PhoneData.CALL_NONE) {
			// O cronômetro (a cada segundo) e as ondas do toque (a cada quadro enquanto toca e a tela está à vista).
			long second = PhoneClock.millis() / 1000;
			boolean animated = !call.minimized && (call.state == PhoneData.CALL_INCOMING || call.state == PhoneData.CALL_OUTGOING);
			if (second != lastCallSecondShown || animated) {
				lastCallSecondShown = second;
				dirty = true;
			}
		}
		// Tiles a caminho (ou pedidos que ficaram de fora) e a contagem do compartilhamento pedem redesenho do Mapa.
		if ("map".equals(openAppId()) && awake) {
			long nowMs = System.currentTimeMillis();
			// Com o Mapa à vista, redesenha ao menos a cada 2 s: é o desenho que reconfere os tiles (o squaremap segue desenhando).
			if (data.tiles.working() && nowMs - lastLocationRefresh > 400 || data.share.active && nowMs / 1000 != lastLocationRefresh / 1000
				|| nowMs - lastLocationRefresh > 2000) {
				lastLocationRefresh = nowMs;
				dirty = true;
			}
		}
		// A hora na barra de status só muda a cada minuto: o texto só é refeito quando o minuto muda (antes, a cada passo desta thread).
		long minute = System.currentTimeMillis() / 60_000L;
		if (minute != lastClockMinute) {
			lastClockMinute = minute;
			boolean dec = Season.christmasNow();
			if (dec != christmas) {
				christmas = dec;
				dirty = true;
			}
			String clock = LocalDateTime.now().format(timeFormat());
			if (!clock.equals(lastClock)) {
				lastClock = clock;
				dirty = true;
			}
		}
		// Neve: um quadro novo a cada 1/SNOW_FPS s, só com a tela inicial ou de bloqueio à vista (com um app aberto, nada muda).
		if (awake && snowAlpha() > 0.01f) {
			long frame = (long) (time * SNOW_FPS);
			if (frame != snowFrame) {
				snowFrame = frame;
				snowDirty = true;
			}
		}
		// O cursor de texto pisca: redesenha quando ele muda.
		boolean caret = wantsKeyboard() && time % 1.0 < 0.55;
		if (caret != caretOn) {
			caretOn = caret;
			dirty = true;
		}
	}

	public boolean isAnimating() {
		if (pendingScroll != 0f) {
			return true;
		}
		if (!unlock.isResting() || !appOpen.isResting() || !homeBarPress.isResting() || !banner.isResting()) {
			return true;
		}
		for (Spring s : press) {
			if (!s.isResting()) {
				return true;
			}
		}
		return false;
	}

	/** Verdadeiro se a imagem precisa ser redesenhada; zera a marca de "sujo". */
	public boolean consumeDirty() {
		boolean full = dirty || isAnimating();
		snowBaseStale |= full;
		boolean d = full || snowDirty;
		dirty = false;
		snowDirty = false;
		return d;
	}

	// ------------------------------------------------------------------ dados vindos do servidor

	public void setBackend(PhoneBackend backend) {
		this.backend = backend;
	}

	/** Esquece tudo (ao sair do servidor). */
	public void clearData() {
		liveUnseen.clear();
		data.clipsEnabled = false;
		data.clipGifs = false;
		data.clipMaxSeconds = 0;
		data.clipUsedBytes = data.clipQuotaBytes = 0;
		data.clips.clear();
		data.clipMeta.clear();
		data.lastClips.clear();
		data.voiceEnabled = false;
		data.voiceMeta.clear();
		data.typing.clear();
		typingSentConv = -1;
		typingSentState = 0;
		data.lastVoices.clear();
		voiceCancel();
		closeVoice();
		voicePcm.clear();
		voiceUploadsInFlight = 0;
		voiceEpoch++;
		cameraVideo = false;
		closeClip();
		clipFiles.clear();
		feedUnseen = 0;
		data.feedActivity.clear();
		data.invites.clear();
		data.groupsV2 = false;
		data.groupInfo = null;
		avatarsAvailable = false;
		avatarCache.clear();
		badgeOrder.clear();
		badges = PhoneData.Badges.NONE;
		data.number = "";
		data.contacts.clear();
		data.conversations.clear();
		data.blocked.clear();
		data.gallery.clear();
		data.photoUsedBytes = 0;
		data.photoQuotaBytes = 0;
		data.importAllowed = true;
		data.photos.clear();
		data.map = new PhoneData.MapInfo();
		data.places.clear();
		data.live.clear();
		data.share = new PhoneData.Share();
		data.self.known = false;
		data.tiles.reset(0);
		data.route = null;
		publishHud();
		data.callInfoReceived = false;
		data.callsAvailable = false;
		data.videoAvailable = false;
		data.video = PhoneData.Video.NONE;
		callCamera = CALL_CAMERA_OFF;
		callRealSelfie = false;
		callVideo.clear();
		videoSentCall = 0;
		videoSentState = -1;
		data.call.clear();
		data.callLog.clear();
		publishCall();
		watchSent = false;
		liveReceived = false;
		uploadsInFlight = 0;
		// Clipes (revisão da 1.6): saindo do servidor no meio de um envio, a resposta nunca chega; sem zerar, a Câmera ficava "salvando"
		// em qualquer servidor até reabrir o jogo. Uma gravação ou um GIF ainda em preparo termina sem efeito (o contador não fica negativo).
		clipUploadsInFlight = 0;
		clipJobs = 0;
		clipRetryAt = -1;
		pendingImports.clear();
		modal = null;
		pressedModal = false;
		backend = PhoneBackend.OFFLINE;
		localOnly = false;
		serverBackend = null;
		localFullWarned = false;
		localIds.clear();
		localNames.clear();
		// Os ids de foto são de cada servidor: as informações de um não podem aparecer em outro.
		data.photoInfo.clear();
		infoAsked.clear();
		data.mapAppOff = false;
		data.mapNoCoords = false;
		data.mapSlowUpdates = false;
		syncCoordsHidden();
		clearFeed();
		clearWeather();
		dirty = true;
	}

	// ------------------------------------------------------------------ Mapa sem coordenadas (1.8, issue #7)

	/** A gamerule {@code reducedDebugInfo} do mundo em que o jogador está (o carregador manda a cada tick). */
	private boolean gameHidesCoords;

	/** O que o dono do servidor permite no app Mapa (pacote {@code MapAccess}). Servidor 1.7 não manda: tudo fica ligado. */
	public void applyMapAccess(int flags) {
		boolean off = (flags & PhonePayloads.MAP_APP_OFF) != 0;
		data.mapNoCoords = (flags & PhonePayloads.MAP_NO_COORDS) != 0;
		data.mapSlowUpdates = (flags & PhonePayloads.MAP_SLOW_UPDATES) != 0;
		dirty = true;
		if (off != data.mapAppOff) {
			data.mapAppOff = off;
			updateApps();
		}
		syncCoordsHidden();
	}

	/** A gamerule {@code reducedDebugInfo} (lida do jogo pelo carregador, a cada tick; só muda algo quando muda). */
	public void setGameHidesCoords(boolean hidden) {
		if (hidden != gameHidesCoords) {
			gameHidesCoords = hidden;
			syncCoordsHidden();
		}
	}

	/** As coordenadas estão escondidas (servidor ou gamerule)? */
	public boolean coordsHidden() {
		return data.mapNoCoords || gameHidesCoords;
	}

	private void syncCoordsHidden() {
		boolean hidden = coordsHidden();
		if (hidden != Geo.coordsHidden) {
			Geo.coordsHidden = hidden;
			dirty = true;
		}
	}

	/**
	 * Aplica o estado completo mandado pelo servidor. As mensagens já baixadas de
	 * cada conversa são mantidas.
	 */
	public void applySync(String number, Map<String, String> contactNames, List<PhoneData.Conversation> list) {
		try {
			applySyncInner(number, contactNames, list);
		} finally {
			publishBadges();
		}
	}

	private void applySyncInner(String number, Map<String, String> contactNames, List<PhoneData.Conversation> list) {
		data.number = number;
		data.contacts.clear();
		data.contacts.putAll(contactNames);
		for (PhoneData.Conversation fresh : list) {
			PhoneData.Conversation old = data.conversation(fresh.id);
			if (old != null) {
				fresh.historyLoaded = old.historyLoaded;
				fresh.messages.addAll(old.messages);
			}
			if (awake && isShowingChat(fresh.id)) {
				fresh.unread = 0;
			}
		}
		data.conversations.clear();
		data.conversations.addAll(list);
		dirty = true;
	}

	/**
	 * Troca (ou acrescenta) uma só conversa da lista, como o servidor manda a cada mensagem nova. As mensagens que o
	 * celular já tinha dela são mantidas.
	 */
	public void applyConversation(PhoneData.Conversation fresh) {
		try {
			applyConversationInner(fresh);
		} finally {
			publishBadges();
		}
	}

	private void applyConversationInner(PhoneData.Conversation fresh) {
		PhoneData.Conversation old = data.conversation(fresh.id);
		if (old != null) {
			fresh.historyLoaded = old.historyLoaded;
			fresh.messages.addAll(old.messages);
			data.conversations.remove(old);
		}
		if (awake && isShowingChat(fresh.id)) {
			fresh.unread = 0;
		}
		data.conversations.add(fresh);
		// Um servidor hostil não pode fazer a lista crescer sem teto com conversas "novas" (o Sync honesto traz no máximo 400).
		while (data.conversations.size() > PhoneData.MAX_CONVERSATIONS) {
			data.conversations.sort(java.util.Comparator.comparingLong((PhoneData.Conversation c) -> c.lastTime).reversed());
			data.conversations.remove(data.conversations.size() - 1);
		}
		data.conversations.sort(java.util.Comparator.comparingLong((PhoneData.Conversation c) -> c.lastTime).reversed()
			.thenComparing(java.util.Comparator.comparingLong((PhoneData.Conversation c) -> c.id).reversed()));
		dirty = true;
	}

	/** Quantas conversas o celular mostra (para os testes). */
	public int conversationCount() {
		return data.conversations.size();
	}

	/** O {@code have} que o celular mandaria ao abrir a conversa (para os testes). */
	public int haveFor(long conversation) {
		PhoneData.Conversation c = data.conversation(conversation);
		return c == null ? -1 : data.haveSeq(c);
	}

	/** O id da primeira conversa da lista, ou -1 (para os testes). */
	public long firstConversationId() {
		return data.conversations.isEmpty() ? -1 : data.conversations.get(0).id;
	}

	/** Quantas mensagens o celular guarda de uma conversa (para os testes). */
	public int messageCount(long conversation) {
		PhoneData.Conversation c = data.conversation(conversation);
		return c == null ? -1 : c.messages.size();
	}

	/** Quantos números o celular sabe que estão bloqueados (para os testes). */
	public int blockedCount() {
		return data.blocked.size();
	}

	/** Os números bloqueados (a lista inteira). */
	public void applyBlocked(List<String> numbers) {
		data.blocked.clear();
		data.blocked.addAll(numbers);
		dirty = true;
	}

	/**
	 * Aplica mensagens de uma conversa.
	 *
	 * @param history true = histórico completo, substitui o que havia; false = mensagens novas
	 * @param focus   true = mostrar essa conversa na tela
	 * @return true se chegou mensagem nova de outra pessoa sem a conversa estar à vista (vale um toque de aviso)
	 */
	public boolean applyMessages(long conversation, boolean history, boolean focus, List<PhoneData.Message> incoming) {
		try {
			return applyMessagesInner(conversation, history, focus, incoming);
		} finally {
			publishBadges();
		}
	}

	private boolean applyMessagesInner(long conversation, boolean history, boolean focus, List<PhoneData.Message> incoming) {
		PhoneData.Conversation c = data.conversation(conversation);
		if (c == null) {
			return false;
		}
		dirty = true;
		if (history) {
			c.messages.clear();
			c.historyLoaded = true;
		}
		PhoneData.Message newest = null;
		for (PhoneData.Message m : incoming) {
			if (c.messages.isEmpty() || m.seq() > c.messages.get(c.messages.size() - 1).seq()) {
				c.messages.add(m);
				newest = m;
				if (!history) {
					clearTyping(conversation, m.sender());
				}
			}
		}
		// Um servidor hostil (o cliente entra em qualquer servidor) não pode fazer a lista crescer sem teto: guarda só as mais recentes.
		if (c.messages.size() > PhoneData.MAX_MESSAGES_PER_CONVERSATION) {
			c.messages.subList(0, c.messages.size() - PhoneData.MAX_MESSAGES_PER_CONVERSATION).clear();
		}
		if (focus) {
			if (!"messages".equals(openAppId())) {
				launch("messages");
			}
			messages.showChat(conversation);
		}
		if (history || newest == null || newest.sender().equals(data.number)) {
			return false;
		}
		if (newest.system()) {
			// "Fulano saiu do grupo": aparece na conversa, sem aviso nem som.
			if (awake && isShowingChat(conversation)) {
				c.unread = 0;
				backend.markRead(conversation, newest.seq());
			}
			return false;
		}
		if (awake && isShowingChat(conversation)) {
			c.unread = 0;
			backend.markRead(conversation, newest.seq());
			playSound(PhoneSound.MESSAGE_RECEIVED);
			return false;
		}
		notify(data.titleOf(c), (c.group ? data.displayName(newest.sender()) + ": " : "") + (data.voice(newest.photo()) != null ? Lang.t("handyphone.preview.voice") : newest.preview(data.clip(newest.photo()) != null)), conversation);
		return true;
	}

	private boolean isShowingChat(long conversation) {
		return "messages".equals(openAppId()) && messages.isShowing(conversation);
	}

	/** Mostra um aviso no topo da tela. {@code conversation} >= 0 faz o toque no aviso abrir a conversa. */
	public void notify(String title, String text, long conversation) {
		if (conversation < 0 || settings.notifyBanner()) {
			showBanner(title, text, conversation, "messages");
		}
		if (conversation < 0) {
			playSound(PhoneSound.ERROR);
		} else {
			PhoneData.Conversation c = data.conversation(conversation);
			playSound(c != null && c.group ? PhoneSound.NOTIFICATION_GROUP : PhoneSound.NOTIFICATION);
		}
	}

	/** Aviso de notificação (chamada perdida, localização ao vivo): some se o jogador desligou o aviso no topo. */
	private void notificationBanner(String title, String text, String glyph) {
		if (settings.notifyBanner()) {
			showBanner(title, text, -1, glyph);
		}
	}

	private void showBanner(String title, String text, long conversation, String glyph) {
		bannerAction = null;
		bannerTitle = title;
		bannerText = text;
		bannerConversation = conversation;
		bannerGlyph = glyph;
		bannerUntil = time + BANNER_SECONDS;
		banner.target = 1;
		dirty = true;
	}

	/** Aviso de foto: recusa (com o som de erro) ou confirmação. */
	private void photoNotice(String text, boolean error) {
		showBanner(Lang.t("handyphone.banner.photos"), text, -1, "gallery");
		playSound(error ? PhoneSound.ERROR : PhoneSound.CONTACT_SAVED);
	}

	/** Quantas mensagens não lidas o jogador tem, somando todas as conversas. */
	public int unreadTotal() {
		return data.unreadTotal();
	}

	/** Quantas fotos o servidor diz que há na galeria. */
	public int galleryCount() {
		return data.gallery.size();
	}

	/** Miniaturas e fotos inteiras que estão no cache de memória agora. */
	public int cachedThumbs() {
		return data.photos.thumbCount();
	}

	public int cachedFullPhotos() {
		return data.photos.fullCount();
	}

	/** O visor da câmera já recebeu algum quadro (para os testes). */
	public boolean cameraPreviewReady() {
		return camera.preview() != null;
	}

	/** Texto do último aviso mostrado no topo da tela (para os testes). */
	public String lastBannerText() {
		return bannerText;
	}

	/** Há foto sendo reduzida, enviada ou esperando resposta do servidor. */
	public boolean photosBusy() {
		return photoJobs > 0 || uploadsInFlight > 0;
	}

	/**
	 * O próprio número como aparece na tela (1.7): formatado, ou com os dígitos trocados por bolinhas enquanto escondido (Contatos, olho).
	 */
	String shownNumber() {
		String formatted = PhoneData.formatNumber(data.number);
		return settings.showNumber() ? formatted : formatted.replaceAll("[0-9]", "•");
	}

	/** Número de telefone do jogador (só dígitos), ou vazio se o servidor ainda não respondeu. */
	public String number() {
		return data.number;
	}

	// ------------------------------------------------------------------ localização

	/** Raio, em blocos, dentro do qual a rota termina sozinha. */
	private static final double ARRIVE_BLOCKS = 6;

	/** Aviso do Mapa no topo da tela, com o mesmo estilo dos outros. */
	void mapNotice(String text, boolean error) {
		showBanner(Lang.t("handyphone.app.map"), text, -1, "map");
		playSound(error ? PhoneSound.ERROR : PhoneSound.NOTIFICATION);
	}

	/** O servidor disse o que oferece de mapa. Trocar de dimensão joga fora os tiles da anterior. */
	public void applyMapInfo(boolean installed, boolean rendered, int maxZoom, String dimension, int epoch, boolean liveEnabled, boolean messagesEnabled, int maxPlaces) {
		PhoneData.MapInfo info = data.map;
		info.received = true;
		info.installed = installed;
		info.rendered = rendered;
		info.maxZoom = maxZoom;
		info.dimension = dimension;
		info.liveEnabled = liveEnabled;
		info.messagesEnabled = messagesEnabled;
		info.maxPlaces = maxPlaces;
		if (epoch != data.tiles.epoch()) {
			data.tiles.reset(epoch);
		}
		dirty = true;
	}

	/** O servidor disse que há mapa desenhado para a dimensão atual (último MapInfo); para os testes. */
	public boolean mapRendered() {
		return data.map.rendered;
	}

	public void applyTile(int epoch, int zoom, int x, int z, BufferedImage image, long stamp) {
		data.tiles.put(epoch, new TileCache.Key(zoom, x, z), image, stamp, time);
		dirty = true;
	}

	/** O servidor confirmou que a versão do tile que o celular tem é a atual. */
	public void applyTileUnchanged(int epoch, int zoom, int x, int z) {
		data.tiles.unchanged(epoch, new TileCache.Key(zoom, x, z), time);
	}

	/** Unidades da tela por bloco no zoom atual do Mapa (para os testes). */
	public float mapScale() {
		return map.scale();
	}

	/** Carimbo da versão em memória de um tile, ou -1 (para os testes). */
	public long tileStamp(int zoom, int x, int z) {
		return data.tiles.stampOf(new TileCache.Key(zoom, x, z));
	}

	public void applyTileFailed(int epoch, int zoom, int x, int z, boolean busy) {
		data.tiles.failed(epoch, new TileCache.Key(zoom, x, z), busy, time);
		dirty = true;
	}

	public void applyPlaces(List<PhoneData.Place> places) {
		data.places.clear();
		data.places.addAll(places);
		dirty = true;
	}

	public void applyShareStatus(boolean active, int secondsLeft, List<String> audience) {
		boolean was = data.share.active;
		data.share.active = active;
		data.share.until = System.currentTimeMillis() + secondsLeft * 1000L;
		data.share.audience = List.copyOf(audience);
		if (was && !active) {
			mapNotice(Lang.t("handyphone.map.share_stopped"), false);
		}
		publishHud();
		dirty = true;
	}

	/** Substitui a lista de quem compartilha com o jogador. Avisa de quem começou agora e acompanha a rota até um contato. */
	public void applyLive(List<PhoneData.Live> entries) {
		if (liveReceived) {
			for (PhoneData.Live fresh : entries) {
				if (data.liveOf(fresh.number()) == null) {
					notificationBanner(data.displayName(fresh.number()), Lang.t("handyphone.banner.live_started"), "map");
					playSound(PhoneSound.NOTIFICATION);
				}
			}
		}
		liveReceived = true;
		java.util.Set<String> now = new java.util.HashSet<>();
		for (PhoneData.Live fresh : entries) {
			now.add(fresh.number());
			if (data.liveOf(fresh.number()) == null && !(awake && "map".equals(openAppId()))) {
				liveUnseen.add(fresh.number());
			}
		}
		liveUnseen.retainAll(now);
		data.live.clear();
		data.live.addAll(entries);
		publishBadges();
		PhoneData.Route route = data.route;
		if (route != null && route.contact != null) {
			PhoneData.Live l = data.liveOf(route.contact);
			if (l == null) {
				mapNotice(Lang.t("handyphone.map.contact_stopped", data.displayName(route.contact)), false);
				data.route = null;
			} else if (l.state() == PhoneData.LIVE_POSITION) {
				route.dimension = l.dimension();
				route.x = l.x();
				route.z = l.z();
				route.known = true;
			} else if (l.state() != PhoneData.LIVE_IDLE) {
				route.dimension = l.dimension();
				route.known = false;
			}
		}
		publishHud();
		dirty = true;
	}

	/**
	 * Onde o jogador está, direto do jogo (serve só para desenhar a própria seta, o aviso de chegada e as
	 * distâncias). Chamado a cada tick do cliente, com o celular à vista ou não.
	 */
	public void setSelf(String dimension, double x, double y, double z, float yaw, String biome) {
		PhoneData.SelfPos s = data.self;
		PhoneData.Fix old = s.fix;
		// Parado e sem olhar em volta, nada muda: o Mapa não precisa ser redesenhado (antes redesenhava ~4 vezes por segundo à toa).
		boolean changed = old == null || !s.known || old.x() != x || old.y() != y || old.z() != z || old.yaw() != yaw || !old.dimension().equals(dimension) || !biome.equals(s.biome);
		if (!changed) {
			return;
		}
		s.dimension = dimension;
		s.x = x;
		s.y = y;
		s.z = z;
		s.yaw = yaw;
		s.biome = biome;
		s.known = true;
		s.fix = new PhoneData.Fix(dimension, x, y, z, yaw);
		moved = true;
	}

	/** Mudou algo na posição desde a última checagem? (escrito sem trava pelo tick; só serve para redesenhar) */
	private volatile boolean moved;

	/**
	 * A parte da posição que mexe no estado do celular (redesenho, fim da rota ao chegar, aviso de "olhando ao
	 * vivo" ao servidor). Chamado com a trava presa, umas poucas vezes por segundo.
	 */
	public void locationTick() {
		expireCall();
		data.tiles.releaseIfIdle(System.currentTimeMillis());
		PhoneData.SelfPos s = data.self;
		if (moved && awake && "map".equals(openAppId())) {
			dirty = true;
		}
		moved = false;
		PhoneData.Route route = data.route;
		PhoneData.Fix fix = s.fix;
		if (route != null && route.known && fix != null && route.dimension.equals(fix.dimension()) && Math.hypot(route.x + 0.5 - fix.x(), route.z + 0.5 - fix.z()) < ARRIVE_BLOCKS) {
			data.route = null;
			publishHud();
			mapNotice(Lang.t("handyphone.map.arrived"), false);
		}
		boolean watch = (awake && "map".equals(openAppId()) && data.map.liveEnabled) || (data.route != null && data.route.contact != null);
		if (watch != watchSent) {
			watchSent = watch;
			backend.watch(watch);
		}
	}

	/** Abre o Mapa já mostrando um ponto (de uma mensagem, de um local salvo ou de quem compartilha). */
	void openMapAt(String label, String dimension, int x, boolean hasY, int y, int z, String contact) {
		launch("map");
		map.showPoint(this, label, dimension, x, hasY, y, z, contact);
	}

	/** Abre o Mapa para escolher um ponto e mandá-lo a essa conversa. */
	void pickPointFor(long conversation) {
		launch("map");
		map.startPick(conversation);
	}

	/** Começa a rota ("Ir até aqui"). Para um contato, a posição acompanha o que ele compartilha. */
	public void startRoute(String label, String dimension, int x, int z, String contact) {
		PhoneData.Route route = new PhoneData.Route();
		route.label = label;
		route.dimension = dimension;
		route.x = x;
		route.z = z;
		route.contact = contact;
		data.route = route;
		publishHud();
		dirty = true;
		playSound(PhoneSound.CONTACT_SAVED);
	}

	public void cancelRoute() {
		data.route = null;
		publishHud();
		dirty = true;
		playSound(PhoneSound.CONTACT_REMOVED);
	}

	/** Reconstrói o instantâneo do HUD (rota e compartilhamento); chamar com a trava presa depois de mudar um deles. */
	private void publishHud() {
		PhoneData.Route r = data.route;
		hud = new PhoneData.HudView(
			data.share.active, data.share.until, r != null, r != null ? r.label : "", r != null ? r.dimension : "",
			r != null ? r.x : 0, r != null ? r.z : 0, r != null && r.known
		);
	}

	/** O que o HUD do jogo mostra; pode ser lido a qualquer momento, sem a trava (ela fica presa durante o desenho do celular). */
	public PhoneData.HudView hud() {
		return hud;
	}

	/** A posição do jogador (campos {@code volatile}; pode ser lida sem a trava). */
	public PhoneData.SelfPos self() {
		return data.self;
	}

	/** Há uma rota ativa (para os testes; chamar com a trava presa). */
	public boolean routeActive() {
		return data.route != null;
	}

	/** O compartilhamento do próprio jogador está ligado (para os testes). */
	public boolean sharing() {
		return data.share.active;
	}

	/** Ids das conversas que o servidor mostrou (para os testes). */
	public List<Long> conversationIds() {
		return data.conversations.stream().map(c -> c.id).toList();
	}

	/** Quantas pessoas compartilham a localização com o jogador agora (para os testes). */
	public int liveCount() {
		return data.live.size();
	}

	/** Última posição {x, y, z} recebida de quem compartilha (null se só se sabe que compartilha, sem posição; para os testes). */
	public int[] livePosition(String number) {
		PhoneData.Live l = data.liveOf(number);
		return l != null && l.state() == PhoneData.LIVE_POSITION ? new int[] {l.x(), l.y(), l.z()} : null;
	}

	/** O estado da entrada de quem compartilha (um dos LIVE_*), ou -1 (para os testes). */
	public int liveState(String number) {
		PhoneData.Live l = data.liveOf(number);
		return l != null ? l.state() : -1;
	}

	/** Última localização anexada a uma mensagem de uma conversa, como {x, z, carimbada(1/0)}, ou null (para os testes). */
	public int[] lastMessageLocation(long conversation) {
		PhoneData.Conversation c = data.conversation(conversation);
		if (c == null || c.messages.isEmpty() || c.messages.get(c.messages.size() - 1).loc() == null) {
			return null;
		}
		PhoneData.Loc loc = c.messages.get(c.messages.size() - 1).loc();
		return new int[] {loc.x(), loc.z(), loc.stamped() ? 1 : 0};
	}

	/** Situação do mapa: "sem-servidor", "sem-squaremap", "sem-mapa" (ainda não desenhado) ou "ok" (para os testes). */
	public String mapStatus() {
		PhoneData.MapInfo info = data.map;
		if (!info.received) {
			return "sem-servidor";
		}
		return !info.installed ? "sem-squaremap" : !info.rendered ? "sem-mapa" : "ok";
	}

	/** Época do mapa que o celular conhece (para os testes). */
	public int mapEpoch() {
		return data.tiles.epoch();
	}

	/** Cores (índices da paleta) dos locais salvos, na ordem da lista (para os testes). */
	public List<Integer> placeColors() {
		return data.places.stream().map(PhoneData.Place::color).toList();
	}

	/** Nomes dos locais salvos, na ordem da lista (para os testes). */
	public List<String> placeNames() {
		return data.places.stream().map(PhoneData.Place::name).toList();
	}

	/** Rótulo da última localização anexada a uma mensagem da conversa, ou null (para os testes). */
	public String lastMessageLocationLabel(long conversation) {
		PhoneData.Conversation c = data.conversation(conversation);
		if (c == null || c.messages.isEmpty() || c.messages.get(c.messages.size() - 1).loc() == null) {
			return null;
		}
		return c.messages.get(c.messages.size() - 1).loc().label();
	}

	/** Quantos locais salvos o celular mostra (para os testes). */
	public int placeCount() {
		return data.places.size();
	}

	/** Tiles em memória agora (para os testes). */
	public int cachedTiles() {
		return data.tiles.count();
	}

	// ------------------------------------------------------------------ câmera, galeria e fotos

	public void setCamera(PhoneCamera camera) {
		this.camera = camera;
	}

	/** Último quadro do visor, ou null. */
	BufferedImage cameraPreview() {
		return camera.preview();
	}

	/**
	 * Confere o que não depende da imagem antes de aceitar uma foto nova; avisa o jogador se não dá.
	 *
	 * @param pendingLimit quantas fotos podem estar em andamento ao mesmo tempo
	 */
	private boolean canAddPhoto(boolean fromComputer, int pendingLimit) {
		if (localOnly) {
			// Sem o mod no servidor: só fotos da câmera, gravadas na pasta deste computador.
			if (fromComputer) {
				photoNotice(Lang.t("handyphone.photo.no_import"), true);
				return false;
			}
			if (localPhotos.root() == null) {
				photoNotice(Lang.t("handyphone.no_signal"), true);
				return false;
			}
			if (localPhotos.full()) {
				photoNotice(Lang.t("handyphone.photo.local_full", String.valueOf(settings.localPhotosMb())), true);
				return false;
			}
			if (photoJobs >= pendingLimit) {
				photoNotice(Lang.t("handyphone.photo.wait"), true);
				return false;
			}
			return true;
		}
		if (backend == PhoneBackend.OFFLINE || data.number.isEmpty()) {
			photoNotice(Lang.t("handyphone.no_signal"), true);
			return false;
		}
		if (data.photoQuotaBytes <= 0) {
			photoNotice(Lang.t("handyphone.photo.off"), true);
			return false;
		}
		if (fromComputer && !data.importAllowed) {
			photoNotice(Lang.t("handyphone.photo.no_import"), true);
			return false;
		}
		if (photoJobs + uploadsInFlight + pendingImports.size() >= pendingLimit) {
			photoNotice(Lang.t("handyphone.photo.wait"), true);
			return false;
		}
		if (data.photoUsedBytes >= data.photoQuotaBytes) {
			photoNotice(Lang.t("handyphone.photo.gallery_full"), true);
			return false;
		}
		return true;
	}

	/** Fim da contagem do temporizador (em {@link #time}), ou negativo sem contagem; e o último segundo que já tocou. */
	private double countdownEnd = -1;
	private int countdownBeeped;

	/**
	 * O disparador foi tocado: com o temporizador ligado começa a contagem (tocar de novo cancela); sem ele, dispara na hora.
	 * Confere antes se dá para tirar a foto, para não contar à toa.
	 */
	void shutterPressed() {
		if (recording()) {
			stopRecording();
			return;
		}
		if (countdownEnd >= 0) {
			countdownEnd = -1;
			dirty = true;
			playSound(PhoneSound.BUTTON);
			return;
		}
		int seconds = settings.cameraTimer();
		if (seconds <= 0) {
			if (cameraVideo) {
				startRecording();
			} else {
				takePhoto();
			}
			return;
		}
		if (cameraVideo ? !canRecordClip() : !canAddPhoto(false, 2)) {
			return;
		}
		countdownEnd = time + seconds;
		countdownBeeped = 0;
		dirty = true;
		stepCountdown();
	}

	/** Segundos que faltam na contagem do temporizador (arredondado para cima), ou 0 sem contagem. */
	int cameraCountdown() {
		return countdownEnd < 0 ? 0 : (int) Math.ceil(countdownEnd - time - 1e-9);
	}

	/** Fração do segundo atual da contagem que já passou (0 no começo do número, 1 no fim), para a animação. */
	float cameraCountdownPhase() {
		if (countdownEnd < 0) {
			return 0f;
		}
		double left = countdownEnd - time;
		return (float) (1.0 - (left - Math.floor(left)));
	}

	/** A cada passo: um toque por segundo (o último, mais agudo) e a foto no zero. Sair da Câmera cancela. */
	private void stepCountdown() {
		if (countdownEnd < 0) {
			return;
		}
		// Sair da Câmera, guardar o celular, uma janela de confirmação ou uma ligação por cima cancelam a contagem.
		if (!awake || !"camera".equals(openAppId()) || modal != null || (data.call.state != PhoneData.CALL_NONE && !data.call.minimized)) {
			countdownEnd = -1;
			dirty = true;
			return;
		}
		dirty = true;
		if (time >= countdownEnd) {
			countdownEnd = -1;
			if (cameraVideo) {
				startRecording();
			} else {
				takePhoto();
			}
			return;
		}
		int left = cameraCountdown();
		if (left > 0 && left != countdownBeeped) {
			countdownBeeped = left;
			playSound(left == 1 ? PhoneSound.CAMERA_TIMER_LAST : PhoneSound.CAMERA_TIMER);
		}
	}

	// ------------------------------------------------------------------ vídeo (1.6)

	/** A Câmera está no modo Vídeo (só se o servidor aceita clipes). */
	boolean cameraVideo;
	/** Começo da gravação (em {@link #time}), ou negativo sem gravação. */
	private double recordingSince = -1;
	/** Clipes sendo montados (som) ou enviados, esperando a resposta do servidor. */
	private int clipJobs, clipUploadsInFlight;

	/** Ao abrir a Câmera: o modo Vídeo continua se ainda está disponível, e o visor fica na proporção certa. */
	void refreshCameraMode() {
		if (cameraVideo && !videoAvailable()) {
			cameraVideo = false;
		}
		camera.setPreviewVideo(cameraVideo);
	}

	/** O modo Vídeo existe neste servidor? */
	boolean videoAvailable() {
		return data.clipsEnabled && data.clipMaxSeconds > 0 && camera.canRecord() && !localOnly && !data.number.isEmpty();
	}

	/** Gravando agora? */
	public boolean recording() {
		return recordingSince >= 0;
	}

	/** Segundos gravados até agora (0 sem gravação). */
	double recordingSeconds() {
		return recordingSince < 0 ? 0 : Math.max(0, time - recordingSince);
	}

	/** Há clipe sendo montado ou enviado. */
	public boolean clipsBusy() {
		return clipJobs > 0 || clipUploadsInFlight > 0;
	}

	/** Troca entre Foto e Vídeo (não durante a gravação nem a contagem). */
	void setCameraVideo(boolean video) {
		if (recording() || countdownEnd >= 0 || video == cameraVideo || video && !videoAvailable()) {
			return;
		}
		cameraVideo = video;
		camera.setPreviewVideo(video);
		dirty = true;
	}

	/** Dá para começar um clipe agora? Avisa o jogador se não dá. */
	private boolean canRecordClip() {
		if (!videoAvailable()) {
			photoNotice(Lang.t("handyphone.clip.off"), true);
			return false;
		}
		if (clipsBusy()) {
			photoNotice(Lang.t("handyphone.clip.wait"), true);
			return false;
		}
		if (data.clipQuotaBytes > 0 && data.clipUsedBytes >= data.clipQuotaBytes) {
			photoNotice(Lang.t("handyphone.clip.gallery_full"), true);
			return false;
		}
		return true;
	}

	/** Começa a gravar (o disparador no modo Vídeo, depois da contagem se houver). */
	void startRecording() {
		if (recording() || !canRecordClip()) {
			return;
		}
		recordingSince = time;
		camera.startRecording();
		playSound(PhoneSound.CAMERA_TIMER_LAST);
		dirty = true;
	}

	/** Para de gravar e manda o clipe (o som é montado numa thread do jogo; o envio é em partes, como as fotos). */
	void stopRecording() {
		if (!recording()) {
			return;
		}
		recordingSince = -1;
		clipJobs++;
		playSound(PhoneSound.CAMERA_SHUTTER);
		dirty = true;
		camera.stopRecording(clip -> {
			synchronized (this) {
				clipJobs = Math.max(0, clipJobs - 1);
				if (clip == null) {
					photoNotice(Lang.t("handyphone.clip.failed"), true);
				} else if (backend.uploadClip(clip, false)) {
					clipUploadsInFlight++;
				} else {
					photoNotice(Lang.t("handyphone.no_signal"), true);
				}
				dirty = true;
			}
		});
	}

	/** A cada passo: o limite de tempo do servidor e o de bytes param a gravação; sair da Câmera ou guardar o celular também. */
	private void stepRecording() {
		if (!recording()) {
			return;
		}
		dirty = true;
		boolean leaving = !awake || !"camera".equals(openAppId()) || modal != null
			|| (data.call.state != PhoneData.CALL_NONE && !data.call.minimized);
		if (leaving || recordingSeconds() >= data.clipMaxSeconds || camera.recordingFull()) {
			stopRecording();
		}
	}

	// ------------------------------------------------------------------ assistir clipes (1.6 C)

	/** O som dos clipes (do lado do jogo); sem jogo, nenhum. */
	private ClipAudio clipAudio = ClipAudio.NONE;
	/** O clipe aberto agora (só um de cada vez). */
	private ClipPlayer clipPlayer;
	/** Os últimos clipes baixados (até 3, ~2 MB cada): reabrir não baixa de novo. */
	private final java.util.LinkedHashMap<Long, byte[]> clipFiles = new java.util.LinkedHashMap<>(4, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<Long, byte[]> eldest) {
			return size() > 3;
		}
	};
	/** Pedido repetido depois de um "tente depois" do servidor (em {@link #time}), ou negativo. */
	private double clipRetryAt = -1;

	public void setClipAudio(ClipAudio audio) {
		this.clipAudio = audio == null ? ClipAudio.NONE : audio;
	}

	/** Abre um clipe (fecha o que estava aberto): baixa se ainda não está na memória e começa a tocar quando chega. */
	ClipPlayer openClip(long id) {
		closeClip();
		ClipPlayer player = new ClipPlayer(id);
		clipPlayer = player;
		byte[] cached = clipFiles.get(id);
		if (cached != null) {
			loadClip(player, cached);
		} else {
			backend.requestClip(id);
		}
		dirty = true;
		return player;
	}

	void closeClip() {
		if (clipPlayer != null) {
			clipPlayer.close(clipAudio);
			clipPlayer = null;
			clipRetryAt = -1;
			dirty = true;
		}
	}

	ClipPlayer clipPlayer() {
		return clipPlayer;
	}

	ClipAudio clipAudio() {
		return clipAudio;
	}

	private void loadClip(ClipPlayer player, byte[] bytes) {
		try {
			player.load(bytes, dev.migzu.handyphone.clip.ClipValidator.validate(bytes));
			player.play(this, clipAudio);
		} catch (dev.migzu.handyphone.clip.ClipValidator.ClipException e) {
			player.fail();
		}
	}

	/** O arquivo inteiro de um clipe chegou (o lado do jogo junta as partes; aqui ele é conferido antes de tocar). */
	public void applyClipData(long id, byte[] bytes) {
		clipFiles.put(id, bytes);
		if (clipPlayer != null && clipPlayer.id == id && clipPlayer.state() == ClipPlayer.State.LOADING) {
			loadClip(clipPlayer, bytes);
		}
		dirty = true;
	}

	/** O servidor não mandou o clipe: não existe para este jogador ({@code retry} falso) ou "tente daqui a pouco" (pediu demais). */
	public void applyClipUnavailable(long id, boolean retry) {
		if (clipPlayer != null && clipPlayer.id == id && clipPlayer.state() == ClipPlayer.State.LOADING) {
			if (retry) {
				clipRetryAt = time + 2;
			} else {
				clipPlayer.fail();
			}
		}
		dirty = true;
	}

	private void stepClip() {
		ClipPlayer player = clipPlayer;
		if (player == null) {
			return;
		}
		// Guardar o celular ou sair do app fecha o clipe (o som para junto).
		String app = openAppId();
		if (!awake || !"gallery".equals(app) && !"messages".equals(app) && !"feed".equals(app)) {
			closeClip();
			return;
		}
		if (clipRetryAt >= 0 && time >= clipRetryAt) {
			clipRetryAt = -1;
			backend.requestClip(player.id);
		}
		VideoSurface glass = videoSurface;
		if (player.update(this, clipAudio, glass != null && glass.clipId() == player.id)) {
			dirty = true;
		}
	}

	// ------------------------------------------------------------------ mensagens de voz (1.7)

	/** O som das mensagens de voz (do lado do jogo); sem jogo, nenhum. */
	private VoiceAudio voiceAudio = VoiceAudio.NONE;
	/** Conversa em que se grava agora, ou −1. */
	private long voiceConv = -1;
	private double voiceStartedAt;
	private int voiceUploadsInFlight, voiceJobs;
	/**
	 * Sobe a cada {@link #clearData} (saiu ou trocou de servidor). O que a thread de voz estava codificando ou decodificando e termina
	 * depois disso é de outro servidor: não vai para a conversa nem para o cache do novo.
	 */
	private volatile int voiceEpoch;
	private double voiceLastDraw;
	/** A mensagem de voz aberta (só uma toca por vez). */
	private VoicePlay voicePlay;
	/** As últimas mensagens decodificadas (até 6, ~5,8 MB por minuto de som): tocar de novo não baixa nem decodifica. */
	private final java.util.LinkedHashMap<Long, short[]> voicePcm = new java.util.LinkedHashMap<>(8, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<Long, short[]> eldest) {
			return size() > 6;
		}
	};
	private static final java.util.concurrent.ExecutorService VOICE_WORKER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HandyPhone-Voice");
		t.setDaemon(true);
		return t;
	});

	/** Uma mensagem de voz aberta: baixando, tocando ou parada num ponto. */
	static final class VoicePlay {
		enum State { LOADING, PLAYING, PAUSED, ERROR }

		final long id, conversation;
		final int seq;
		State state = State.LOADING;
		short[] pcm;
		long positionMs, startPositionMs;
		double startedAt;
		float speed = 1f;
		boolean audio;
		/** Sobe a cada começo de áudio: o som acelerado que ficou pronto depois de outro pedido não toca. */
		int audioGeneration;

		VoicePlay(long id, long conversation, int seq) {
			this.id = id;
			this.conversation = conversation;
			this.seq = seq;
		}

		long durationMs() {
			return pcm == null ? 0 : pcm.length / 48;
		}
	}

	public void setVoiceAudio(VoiceAudio audio) {
		this.voiceAudio = audio == null ? VoiceAudio.NONE : audio;
	}

	/** O servidor disse se aceita mensagens de voz e por quanto tempo. */
	public void applyVoiceInfo(boolean enabled, int maxSeconds) {
		data.voiceEnabled = enabled;
		data.voiceMaxSeconds = Math.max(1, maxSeconds);
		if (!enabled) {
			voiceCancel();
		}
		dirty = true;
	}

	/** Dados de mensagens de voz vistas nas conversas (duração, onda, ouvida). Duração 0 = expirou. */
	public void applyVoiceMeta(Map<Long, PhoneData.VoiceNote> notes) {
		data.voiceMeta.putAll(notes);
		for (Map.Entry<Long, PhoneData.VoiceNote> e : notes.entrySet()) {
			if (e.getValue().expired()) {
				voicePcm.remove(e.getKey());
				if (voicePlay != null && voicePlay.id == e.getKey()) {
					closeVoice();
				}
			}
		}
		dirty = true;
	}

	public void applyLastVoices(Map<Long, Integer> voices) {
		if (data.lastVoices.size() > 1000) {
			data.lastVoices.clear();
		}
		data.lastVoices.putAll(voices);
		dirty = true;
	}

	/** O servidor respondeu a um envio de voz. */
	public void applyVoiceUploadResult(boolean ok) {
		voiceUploadsInFlight = Math.max(0, voiceUploadsInFlight - 1);
		dirty = true;
	}

	/** Por que não dá para gravar agora (chave de idioma), ou null. */
	String voiceBlocked() {
		if (!data.voiceEnabled) {
			return "handyphone.voice.unavailable";
		}
		VoiceMic.Status st = VoiceMic.status();
		if (!st.present()) {
			return "handyphone.voice.need_svc";
		}
		if (st.disabled()) {
			return "handyphone.voice.svc_off";
		}
		return null;
	}

	boolean voiceRecording() {
		return voiceConv >= 0;
	}

	long voiceRecordingConversation() {
		return voiceConv;
	}

	double voiceRecordSeconds() {
		return voiceConv >= 0 ? time - voiceStartedAt : 0;
	}

	/** Começa a gravar para uma conversa; false (com aviso) se não dá. */
	boolean voiceStart(long conversation) {
		String blocked = voiceBlocked();
		if (blocked != null) {
			voiceNotice(Lang.t(blocked));
			return false;
		}
		closeVoice();
		VoiceMic.setPublic(settings.voicePublic());
		VoiceMic.start(data.voiceMaxSeconds);
		voiceConv = conversation;
		voiceStartedAt = time;
		playSound(PhoneSound.BUTTON);
		dirty = true;
		return true;
	}

	void voiceCancel() {
		if (voiceConv >= 0) {
			VoiceMic.cancel();
			voiceConv = -1;
			dirty = true;
		}
	}

	/** Para de gravar e manda (codifica numa thread própria). */
	void voiceSend() {
		long conversation = voiceConv;
		if (conversation < 0) {
			return;
		}
		voiceConv = -1;
		short[] pcm = VoiceMic.stop();
		dirty = true;
		if (pcm == null || pcm.length < 48 * 500) {
			voiceNotice(Lang.t(pcm != null && pcm.length > 0 || VoiceMic.anyAudio() ? "handyphone.voice.too_short" : voiceSilentKey()));
			return;
		}
		voiceJobs++;
		playSound(PhoneSound.MESSAGE_SENT);
		int epoch = voiceEpoch;
		VOICE_WORKER.execute(() -> {
			byte[] file;
			try {
				file = VoiceCodec.encode(pcm);
			} catch (Exception | LinkageError e) {
				file = null;
			}
			byte[] done = file;
			synchronized (PhoneOS.this) {
				voiceJobs = Math.max(0, voiceJobs - 1);
				if (epoch != voiceEpoch) {
					// Trocou de servidor enquanto codificava: a gravação era de outro lugar.
					dirty = true;
					return;
				}
				if (done == null) {
					voiceNotice(Lang.t("handyphone.voice.failed"));
				} else if (backend.uploadVoice(conversation, done)) {
					voiceUploadsInFlight++;
				} else {
					voiceNotice(Lang.t("handyphone.no_signal"));
				}
				dirty = true;
			}
		});
	}

	/** Por que nenhum som chega do microfone (a chave do aviso). */
	String voiceSilentKey() {
		VoiceMic.Status st = VoiceMic.status();
		return st.muted() ? "handyphone.voice.muted" : st.pushToTalk() ? "handyphone.voice.no_audio_ptt" : "handyphone.voice.no_audio";
	}

	private void voiceNotice(String text) {
		showBanner(Lang.t("handyphone.banner.notice"), text, -1, "messages");
		playSound(PhoneSound.ERROR);
	}

	private void stepVoice() {
		if (voiceConv >= 0) {
			// Sair da conversa ou guardar o celular cancela; chegar no tempo máximo manda.
			if (!awake || !"messages".equals(openAppId()) || messages.openChat() != voiceConv) {
				voiceCancel();
			} else if (voiceRecordSeconds() >= data.voiceMaxSeconds) {
				voiceSend();
			} else if (time - voiceLastDraw >= 0.1) {
				voiceLastDraw = time;
				dirty = true;
			}
		}
		VoicePlay p = voicePlay;
		if (p == null) {
			return;
		}
		if (!awake || !"messages".equals(openAppId()) || messages.openChat() != p.conversation) {
			closeVoice();
			return;
		}
		if (voiceRetryAt >= 0 && time >= voiceRetryAt) {
			voiceRetryAt = -1;
			if (p.state == VoicePlay.State.LOADING) {
				backend.requestVoice(p.id);
			}
		}
		if (p.state == VoicePlay.State.PLAYING) {
			long heard = p.audio ? voiceAudio.positionMs() : -1;
			p.positionMs = p.startPositionMs + (heard >= 0 ? (long) (heard * p.speed) : (long) ((time - p.startedAt) * 1000 * p.speed));
			if (p.positionMs >= p.durationMs()) {
				stopVoiceAudio(p);
				p.positionMs = 0;
				p.state = VoicePlay.State.PAUSED;
				voicePlay = null;
			}
			if (time - voiceLastDraw >= 0.1) {
				voiceLastDraw = time;
				dirty = true;
			}
		}
	}

	/** A mensagem de voz aberta, ou null. */
	VoicePlay voicePlaying() {
		return voicePlay;
	}

	/** Toca ou pausa uma mensagem de voz (baixa e decodifica se preciso). */
	void voiceToggle(long id, long conversation, int seq, boolean mine) {
		VoicePlay p = voicePlay;
		if (p != null && p.id == id) {
			if (p.state == VoicePlay.State.PLAYING) {
				stopVoiceAudio(p);
				p.state = VoicePlay.State.PAUSED;
			} else if (p.state == VoicePlay.State.PAUSED) {
				startVoice(p);
			}
			dirty = true;
			return;
		}
		closeVoice();
		p = new VoicePlay(id, conversation, seq);
		voicePlay = p;
		PhoneData.VoiceNote note = data.voice(id);
		if (!mine && note != null && !note.heard()) {
			// Ouvida como no WhatsApp: ao começar a tocar (quem mandou vê).
			data.voiceMeta.put(id, new PhoneData.VoiceNote(note.durationMs(), note.wave(), true));
			backend.voiceHeard(conversation, seq);
		}
		short[] pcm = voicePcm.get(id);
		if (pcm != null) {
			p.pcm = pcm;
			startVoice(p);
		} else {
			backend.requestVoice(id);
		}
		dirty = true;
	}

	/** Troca a velocidade (1x, 1,5x, 2x) e continua do mesmo ponto. */
	void voiceCycleSpeed() {
		int next = (settings.voiceSpeed() + 1) % PhoneSettings.VOICE_SPEEDS.length;
		changeSettings(s -> s.setVoiceSpeed(next));
		VoicePlay p = voicePlay;
		if (p != null && p.state == VoicePlay.State.PLAYING) {
			stopVoiceAudio(p);
			startVoice(p);
		}
		dirty = true;
	}

	float voiceSpeed() {
		return PhoneSettings.VOICE_SPEEDS[settings.voiceSpeed()];
	}

	private void startVoice(VoicePlay p) {
		p.speed = voiceSpeed();
		if (p.positionMs >= p.durationMs()) {
			p.positionMs = 0;
		}
		p.startPositionMs = p.positionMs;
		p.startedAt = time;
		p.state = VoicePlay.State.PLAYING;
		int from = (int) Math.min(p.pcm.length, p.positionMs * 48);
		short[] rest = java.util.Arrays.copyOfRange(p.pcm, from, p.pcm.length);
		p.audio = voiceAudio != VoiceAudio.NONE;
		int generation = ++p.audioGeneration;
		if (p.audio && p.speed <= 1.001f) {
			voiceAudio.play(rest);
		} else if (p.audio) {
			// Acelerar (WSOLA) leva dezenas de ms em áudios longos: fora da thread do jogo e sem segurar a trava do celular.
			float speed = p.speed;
			int epoch = voiceEpoch;
			VOICE_WORKER.execute(() -> {
				short[] fast = VoiceCodec.speedUp(rest, speed);
				synchronized (PhoneOS.this) {
					// Só toca se nada mudou desde o pedido (fechou, parou, trocou a velocidade ou o servidor).
					if (epoch == voiceEpoch && voicePlay == p && p.audioGeneration == generation && p.state == VoicePlay.State.PLAYING && p.audio) {
						voiceAudio.play(fast);
					}
				}
			});
		}
	}

	private void stopVoiceAudio(VoicePlay p) {
		if (p.audio) {
			voiceAudio.stop();
			p.audio = false;
		}
	}

	void closeVoice() {
		VoicePlay p = voicePlay;
		if (p != null) {
			stopVoiceAudio(p);
			voicePlay = null;
			dirty = true;
		}
	}

	/** O arquivo de uma mensagem de voz chegou (o lado do jogo junta as partes): confere e decodifica fora desta thread. */
	public void applyVoiceData(long id, byte[] bytes) {
		VoicePlay p = voicePlay;
		if (p == null || p.id != id || p.state != VoicePlay.State.LOADING) {
			return;
		}
		int epoch = voiceEpoch;
		VOICE_WORKER.execute(() -> {
			short[] pcm;
			try {
				pcm = VoiceCodec.decode(bytes, dev.migzu.handyphone.clip.HpVoice.validate(bytes));
			} catch (Exception | LinkageError e) {
				pcm = null;
			}
			short[] done = pcm;
			synchronized (PhoneOS.this) {
				if (epoch != voiceEpoch) {
					return;
				}
				VoicePlay now = voicePlay;
				if (done != null) {
					voicePcm.put(id, done);
				}
				if (now == p && p.state == VoicePlay.State.LOADING) {
					if (done == null || done.length == 0) {
						p.state = VoicePlay.State.ERROR;
					} else {
						p.pcm = done;
						startVoice(p);
					}
				}
				dirty = true;
			}
		});
	}

	/** O servidor não mandou a mensagem de voz: não existe para este jogador ({@code retry} falso) ou "tente daqui a pouco". */
	public void applyVoiceUnavailable(long id, boolean retry) {
		VoicePlay p = voicePlay;
		if (p != null && p.id == id && p.state == VoicePlay.State.LOADING) {
			if (retry) {
				voiceRetryAt = time + 2;
			} else {
				p.state = VoicePlay.State.ERROR;
			}
		}
		dirty = true;
	}

	/** Pedido repetido depois de um "tente depois" do servidor (em {@link #time}), ou negativo. */
	private double voiceRetryAt = -1;

	/** Estado da voz aberta (para os testes). */
	public String voiceState() {
		VoicePlay p = voicePlay;
		return (voiceConv >= 0 ? "REC" : "") + (p == null ? "NONE" : p.state + "@" + p.positionMs);
	}

	// ------------------------------------------------------------------ "digitando" (1.7)

	/** Quanto vale um "digitando" recebido sem repetição (o celular de lá repete a cada ~3 s). */
	private static final double TYPING_TTL = 6.5;
	private long typingSentConv = -1;
	private int typingSentState;
	private double typingSentAt, typingKeyAt = -100;
	private String typingLastText = "";

	/** O servidor avisou: {@code number} está digitando, gravando ou parou nesta conversa. */
	public void applyTyping(long conversation, String number, int state) {
		if (number.equals(data.number) || data.conversation(conversation) == null) {
			return;
		}
		Map<String, PhoneData.Typing> who = data.typing.computeIfAbsent(conversation, k -> new java.util.HashMap<>());
		if (state == 1 || state == 2) {
			who.put(number, new PhoneData.Typing(state, time + TYPING_TTL));
		} else {
			who.remove(number);
		}
		if (who.isEmpty()) {
			data.typing.remove(conversation);
		}
		dirty = true;
	}

	/** Quem chegou a mandar uma mensagem parou de digitar (sem esperar o fim do prazo). */
	void clearTyping(long conversation, String number) {
		Map<String, PhoneData.Typing> who = data.typing.get(conversation);
		if (who != null && who.remove(number) != null) {
			if (who.isEmpty()) {
				data.typing.remove(conversation);
			}
			dirty = true;
		}
	}

	private void stepTyping() {
		// Esquece o que venceu.
		if (!data.typing.isEmpty()) {
			for (java.util.Iterator<Map<String, PhoneData.Typing>> it = data.typing.values().iterator(); it.hasNext(); ) {
				Map<String, PhoneData.Typing> who = it.next();
				if (who.values().removeIf(t -> t.until() < time)) {
					dirty = true;
				}
				if (who.isEmpty()) {
					it.remove();
				}
			}
		}
		// O balão do "digitando" anima na conversa aberta.
		if (awake && messages.openChat() >= 0 && data.typing.containsKey(messages.openChat()) && "messages".equals(openAppId())
			&& time - voiceLastDraw >= 1 / 15.0) {
			voiceLastDraw = time;
			dirty = true;
		}
		// O que este celular está fazendo: gravando, digitando (tecla nos últimos 5 s, com texto no campo) ou nada.
		long conv = -1;
		int state = 0;
		if (voiceConv >= 0) {
			conv = voiceConv;
			state = 2;
		} else if (awake && "messages".equals(openAppId()) && messages.openChat() >= 0) {
			String text = messages.inputText();
			if (!text.equals(typingLastText)) {
				typingLastText = text;
				typingKeyAt = time;
			}
			if (!text.isBlank() && time - typingKeyAt < 5) {
				conv = messages.openChat();
				state = 1;
			}
		} else {
			typingLastText = "";
		}
		if (conv != typingSentConv || state != typingSentState) {
			if (typingSentConv >= 0 && typingSentState != 0 && conv != typingSentConv) {
				backend.typing(typingSentConv, 0);
			}
			if (conv >= 0) {
				backend.typing(conv, state);
			}
			typingSentConv = conv;
			typingSentState = state;
			typingSentAt = time;
		} else if (state != 0 && time - typingSentAt >= 3) {
			backend.typing(conv, state);
			typingSentAt = time;
		}
	}

	// ------------------------------------------------------------------ vídeo no vidro (1.6 C)

	/**
	 * Onde o clipe aparece no último desenho da tela, quando ele sai pelo vidro: o jogo desenha o quadro numa textura própria, por baixo
	 * da tela, e a imagem da tela tem um furo transparente ali (o que o app desenha por cima do vídeo, como o botão de tocar, a barrinha e
	 * o tempo, e o que cobre o vídeo, como o cabeçalho de uma lista, continuam na imagem). Assim o PhoneOS não é redesenhado a cada quadro
	 * do clipe. Coordenadas da face (pontos); {@code u0..v1} = o recorte do quadro (cobrir, como {@link AppContent#drawCover}).
	 *
	 * @param frames o quadro da vez (lido a qualquer hora, de qualquer thread; null = ainda nenhum)
	 */
	public record VideoSurface(long clipId, float x, float y, float w, float h, float u0, float v0, float u1, float v1,
		java.util.function.Supplier<BufferedImage> frames) {
	}

	/** O jogo desenha o vídeo no vidro (só o {@code PhoneDisplay} liga; sem jogo, nos testes e na gravação das cenas, o quadro vai na imagem). */
	private boolean videoOnGlass;
	/** Resultado do último desenho (lido logo depois dele, com a trava). */
	private VideoSurface videoSurface;
	private float renderScale = 1f;

	public void setVideoOnGlass(boolean on) {
		videoOnGlass = on;
		dirty = true;
	}

	/** Onde o vídeo ficou no último desenho, ou null (o quadro saiu na imagem ou não há clipe à vista). Chamado com a trava, logo depois de {@link #render}. */
	public VideoSurface videoSurface() {
		return videoSurface;
	}

	/**
	 * Abre o furo do vídeo (em vez de desenhar o quadro), se dá: vídeo no vidro ligado, um quadro já decodificado, e o desenho sem
	 * transparência nem escala (no meio da animação de abrir ou fechar um app o quadro vai na imagem, como antes). Um clipe por tela.
	 *
	 * @return true se abriu o furo (o chamador não desenha o quadro)
	 */
	boolean videoHole(Graphics2D g, ClipPlayer player, BufferedImage frame, float x, float y, float w, float h, float arc) {
		return videoHole(g, player.id, player::frame, frame, x, y, w, h, arc);
	}

	/** O mesmo furo, para qualquer fonte de quadros (a videochamada usa o atlas; {@code id} nunca é o de um clipe). */
	boolean videoHole(Graphics2D g, long id, java.util.function.Supplier<BufferedImage> frames, BufferedImage frame, float x, float y, float w, float h, float arc) {
		return frame != null && videoHole(g, id, frames, frame.getWidth(), frame.getHeight(), x, y, w, h, arc);
	}

	/** O mesmo furo, com só o tamanho do quadro (a videochamada abre o furo antes do primeiro atlas: até ele chegar, o vidro sai preto). */
	boolean videoHole(Graphics2D g, long id, java.util.function.Supplier<BufferedImage> frames, int frameW, int frameH, float x, float y, float w, float h, float arc) {
		if (!videoOnGlass || frameW <= 0 || frameH <= 0 || videoSurface != null) {
			return false;
		}
		java.awt.geom.AffineTransform t = g.getTransform();
		if (t.getShearX() != 0 || t.getShearY() != 0 || Math.abs(t.getScaleX() - renderScale) > 1e-4 || Math.abs(t.getScaleY() - renderScale) > 1e-4) {
			return false;
		}
		if (!(g.getComposite() instanceof AlphaComposite ac) || ac.getRule() != AlphaComposite.SRC_OVER || ac.getAlpha() < 1f) {
			return false;
		}
		// 1.8.2 (scroll.in, relato da Kuvshinka): o vídeo do vidro é um retângulo atrás da tela, fora do recorte do Java2D. Ele fica só na
		// parte visível (o recorte da lista e a face do aparelho), como as imagens; antes, rolando, ele podia passar da área da tela.
		float ox = (float) (t.getTranslateX() / renderScale), oy = (float) (t.getTranslateY() / renderScale);
		float cx0 = Math.max(x, -ox), cy0 = Math.max(y, -oy), cx1 = Math.min(x + w, FACE_W - ox), cy1 = Math.min(y + h, FACE_H - oy);
		java.awt.Shape clip = g.getClip();
		if (clip != null) {
			java.awt.geom.Rectangle2D b = clip.getBounds2D();
			cx0 = Math.max(cx0, (float) b.getMinX());
			cy0 = Math.max(cy0, (float) b.getMinY());
			cx1 = Math.min(cx1, (float) b.getMaxX());
			cy1 = Math.min(cy1, (float) b.getMaxY());
		}
		if (cx1 - cx0 < 1 || cy1 - cy0 < 1) {
			// Quase nada à vista: o quadro vai na imagem (recortado pelo Java2D).
			return false;
		}
		Composite old = g.getComposite();
		g.setComposite(AlphaComposite.Clear);
		g.fill(new RoundRectangle2D.Float(x, y, w, h, arc, arc));
		g.setComposite(old);
		float iw = frameW, ih = frameH;
		float scale = Math.max(w / iw, h / ih);
		float sw = w / scale / iw, sh = h / scale / ih;
		float u0 = (1 - sw) / 2f, v0 = (1 - sh) / 2f;
		float su0 = u0 + (cx0 - x) / w * sw, su1 = u0 + (cx1 - x) / w * sw, sv0 = v0 + (cy0 - y) / h * sh, sv1 = v0 + (cy1 - y) / h * sh;
		videoSurface = new VideoSurface(id, cx0 + ox, cy0 + oy, cx1 - cx0, cy1 - cy0, su0, sv0, su1, sv1, frames);
		return true;
	}

	/** O clipe aberto (para os testes): estado, posição e se já há quadro. */
	public String clipPlayerState() {
		ClipPlayer p = clipPlayer;
		return p == null ? "NONE" : p.state() + "@" + p.positionMs() + (p.frame() != null ? "+frame" : "");
	}

	/** O servidor avisou em quais conversas a última mensagem é um clipe (conversa -> número da mensagem). */
	public void applyLastClips(Map<Long, Integer> clips) {
		if (data.lastClips.size() > 1000) {
			data.lastClips.clear();
		}
		data.lastClips.putAll(clips);
		dirty = true;
	}

	/** O servidor avisou que estes ids (em mensagens ou publicações) são clipes de vídeo. */
	public void applyClipMeta(List<PhoneData.GalleryClip> clips) {
		for (PhoneData.GalleryClip c : clips) {
			data.clipMeta.put(c.id(), c);
		}
		dirty = true;
	}

	/** O servidor respondeu a um envio de clipe. */
	public void applyClipUploadResult(boolean ok) {
		clipUploadsInFlight = Math.max(0, clipUploadsInFlight - 1);
		if (ok) {
			photoNotice(Lang.t("handyphone.clip.saved"), false);
		}
		dirty = true;
	}

	/** As regras de clipes do servidor e a lista (pacote {@code clip_gallery}). */
	public void applyClipGallery(List<PhoneData.GalleryClip> clips, long usedBytes, long quotaBytes, boolean enabled, int maxSeconds) {
		applyClipGallery(clips, usedBytes, quotaBytes, enabled, maxSeconds, false);
	}

	/** @param gifs o servidor aceita GIF animado do computador como clipe */
	public void applyClipGallery(List<PhoneData.GalleryClip> clips, long usedBytes, long quotaBytes, boolean enabled, int maxSeconds, boolean gifs) {
		data.clipGifs = gifs;
		data.clips.clear();
		data.clips.addAll(clips);
		data.clipUsedBytes = usedBytes;
		data.clipQuotaBytes = quotaBytes;
		data.clipsEnabled = enabled;
		data.clipMaxSeconds = maxSeconds;
		if (!videoAvailable() && cameraVideo && !recording()) {
			cameraVideo = false;
			camera.setPreviewVideo(false);
		}
		dirty = true;
	}

	/** Dispara a câmera: captura o mundo (sem a interface e sem o celular), reduz, comprime e envia. */
	void takePhoto() {
		if (!canAddPhoto(false, 2)) {
			return;
		}
		flashAt = time;
		shotFrame = camera.preview();
		shotGalleryTop = data.gallery.isEmpty() ? -1 : data.gallery.get(0).id();
		dirty = true;
		photoJobs++;
		playSound(PhoneSound.CAMERA_SHUTTER);
		boolean localAtShot = localOnly;
		camera.shoot(image -> {
			if (image == null) {
				synchronized (this) {
					photoJobs--;
					photoNotice(Lang.t("handyphone.photo.capture_failed"), true);
				}
				return;
			}
			IMAGE_WORK.execute(() -> encodeAndSubmit(image, false, Lang.t("handyphone.preview.photo"), localAtShot));
		});
	}

	/**
	 * Imagens do computador (arrastadas para a janela do jogo): cada arquivo é lido, convertido
	 * e recodificado no mesmo JPEG reduzido da câmera. Entra qualquer coisa que o Java lê
	 * (PNG, JPEG, BMP, primeiro quadro de GIF); sai um formato só.
	 */
	public void importFiles(List<Path> files) {
		// GIF (1.6 D): com clipes e GIFs no servidor, vai pela porta dos clipes (um GIF parado volta para a de fotos depois de lido).
		if (gifsWelcome()) {
			List<Path> rest = new ArrayList<>();
			for (Path file : files) {
				if (GifClip.isGif(file)) {
					String name = file.getFileName() != null ? file.getFileName().toString() : Lang.t("handyphone.photo.file");
					importGif(() -> {
						if (Files.size(file) > PhotoCodec.MAX_IMPORT_FILE_BYTES) {
							throw new IOException("too big");
						}
						return Files.readAllBytes(file);
					}, name);
				} else {
					rest.add(file);
				}
			}
			files = rest;
		}
		if (files.isEmpty() || !canAddPhoto(true, MAX_PENDING_PHOTOS)) {
			return;
		}
		int room = MAX_PENDING_PHOTOS - photoJobs - uploadsInFlight - pendingImports.size();
		if (files.size() > room) {
			photoNotice(Lang.plural("handyphone.photo.room", room), true);
		}
		for (Path file : files.subList(0, Math.min(files.size(), room))) {
			photoJobs++;
			IMAGE_WORK.execute(() -> {
				String name = file.getFileName() != null ? file.getFileName().toString() : Lang.t("handyphone.photo.file");
				try {
					if (Files.size(file) > PhotoCodec.MAX_IMPORT_FILE_BYTES) {
						photoFailed(Lang.t("handyphone.photo.failed", name, Lang.t("handyphone.photo.reason.file_too_big")));
						return;
					}
					decodeThenSubmit(Files.readAllBytes(file), name);
				} catch (IOException | RuntimeException e) {
					photoFailed(Lang.t("handyphone.photo.failed", name, Lang.t("handyphone.photo.reason.unreadable_file")));
				}
			});
		}
		dirty = true;
	}

	/** Imagem vinda da área de transferência (bytes de PNG, BMP, etc.). */
	public void importBytes(byte[] fileBytes, String label) {
		if (gifsWelcome() && GifClip.isGif(fileBytes)) {
			importGif(() -> fileBytes, label);
			return;
		}
		if (!canAddPhoto(true, MAX_PENDING_PHOTOS)) {
			return;
		}
		photoJobs++;
		IMAGE_WORK.execute(() -> decodeThenSubmit(fileBytes, label));
		dirty = true;
	}

	/** O servidor aceita GIF animado como clipe (clipes ligados, GIFs permitidos, com o mod e com conta). */
	private boolean gifsWelcome() {
		return data.clipsEnabled && data.clipGifs && data.clipMaxSeconds > 0 && !localOnly && !data.number.isEmpty();
	}

	@FunctionalInterface
	private interface GifSource {
		byte[] read() throws IOException;
	}

	/**
	 * Um GIF do computador: lido e convertido em clipe na thread de imagens (fora da trava), e depois a confirmação, como as fotos. Um
	 * por vez (cada um pode ter 4 MB). Um GIF de um quadro só segue como foto, pelas regras de foto.
	 */
	private void importGif(GifSource source, String label) {
		if (clipsBusy() || pendingGif()) {
			photoNotice(Lang.t("handyphone.clip.wait"), true);
			return;
		}
		if (data.clipQuotaBytes > 0 && data.clipUsedBytes >= data.clipQuotaBytes) {
			photoNotice(Lang.t("handyphone.clip.gallery_full"), true);
			return;
		}
		clipJobs++;
		int maxMs = data.clipMaxSeconds * 1000;
		dirty = true;
		IMAGE_WORK.execute(() -> {
			byte[] bytes;
			try {
				bytes = source.read();
			} catch (IOException | RuntimeException | OutOfMemoryError e) {
				gifFailed(label, "handyphone.photo.reason.unreadable_file");
				return;
			}
			GifClip.Result result;
			try {
				result = GifClip.convert(bytes, maxMs);
			} catch (GifClip.GifException e) {
				gifFailed(label, e.key);
				return;
			}
			if (result == null) {
				// Um quadro só: é uma imagem parada, vai como foto.
				synchronized (this) {
					clipJobs = Math.max(0, clipJobs - 1);
					dirty = true;
					if (!canAddPhoto(true, MAX_PENDING_PHOTOS)) {
						return;
					}
					photoJobs++;
				}
				decodeThenSubmit(bytes, label);
				return;
			}
			synchronized (this) {
				clipJobs = Math.max(0, clipJobs - 1);
				pendingImports.add(new PendingImport(null, result.preview(), label, result));
				showNextImport();
				dirty = true;
			}
		});
	}

	private boolean pendingGif() {
		for (PendingImport p : pendingImports) {
			if (p.clip() != null) {
				return true;
			}
		}
		return false;
	}

	private void gifFailed(String label, String reasonKey) {
		synchronized (this) {
			clipJobs = Math.max(0, clipJobs - 1);
			photoNotice(Lang.t("handyphone.photo.failed", label, Lang.t(reasonKey)), true);
			dirty = true;
		}
	}

	/** Roda na thread de imagens: decodifica (com as defesas do {@link PhotoCodec}) e segue para a codificação. */
	private void decodeThenSubmit(byte[] bytes, String label) {
		BufferedImage image;
		try {
			image = PhotoCodec.decodeImport(bytes);
		} catch (PhotoCodec.PhotoException e) {
			photoFailed(Lang.t("handyphone.photo.failed", label, Lang.t(e.key(), (Object[]) e.args())));
			return;
		} catch (RuntimeException | OutOfMemoryError e) {
			photoFailed(Lang.t("handyphone.photo.failed", label, Lang.t("handyphone.photo.reason.too_big_or_invalid")));
			return;
		}
		encodeAndSubmit(image, true, label);
	}

	/**
	 * Reduz e comprime a imagem. Foto da câmera segue direto para o envio; <b>imagem do computador espera a
	 * confirmação do jogador</b> (uma prévia e "Enviar para a galeria?"): a área de transferência pode ter um print
	 * com algo pessoal, e o dono do servidor passaria a ter o arquivo.
	 */
	private void encodeAndSubmit(BufferedImage image, boolean fromComputer, String label) {
		encodeAndSubmit(image, fromComputer, label, false);
	}

	/** @param localAtShot o disparo foi no modo "só neste computador" (decidido na hora: o modo pode mudar enquanto a foto é codificada) */
	private void encodeAndSubmit(BufferedImage image, boolean fromComputer, String label, boolean localAtShot) {
		byte[] jpeg = null;
		String error = null;
		try {
			jpeg = PhotoCodec.encodeForUpload(image);
		} catch (PhotoCodec.PhotoException e) {
			error = Lang.t(e.key(), (Object[]) e.args());
		} catch (RuntimeException | OutOfMemoryError e) {
			error = Lang.t("handyphone.photo.reason.process");
		}
		// Fotos da câmera: a cópia neste computador (se ligada) ou, sem o mod no servidor, o único lugar. Gravada aqui, fora do lock.
		boolean local = localAtShot && !fromComputer;
		String savedLocally = null;
		if (jpeg != null && !fromComputer && (local || settings.localCopies())) {
			localPhotos.setCapMb(settings.localPhotosMb());
			savedLocally = localPhotos.save(jpeg, System.currentTimeMillis());
		}
		synchronized (this) {
			if (local) {
				photoJobs--;
				if (savedLocally != null) {
					photoNotice(Lang.t("handyphone.photo.local_saved"), false);
					refreshLocalGallery();
				} else {
					photoNotice(jpeg == null ? error : localPhotos.full() ? Lang.t("handyphone.photo.local_full", String.valueOf(settings.localPhotosMb()))
						: Lang.t("handyphone.photo.local_failed"), true);
				}
				dirty = true;
				return;
			}
			if (jpeg != null && !fromComputer && settings.localCopies() && savedLocally == null && !localFullWarned && localPhotos.full()) {
				localFullWarned = true;
				photoNotice(Lang.t("handyphone.photo.local_full", String.valueOf(settings.localPhotosMb())), true);
			}
			photoJobs--;
			if (jpeg != null && fromComputer) {
				pendingImports.add(new PendingImport(jpeg, previewOf(image), label, null));
				showNextImport();
			} else if (jpeg != null && backend.uploadPhoto(jpeg, fromComputer)) {
				uploadsInFlight++;
			} else {
				photoNotice(jpeg != null ? Lang.t("handyphone.photo.not_sent_signal") : error, true);
			}
			dirty = true;
		}
	}

	/** Miniatura (até 160 px) para a janela de confirmação; a imagem inteira não fica na memória esperando. */
	private static BufferedImage previewOf(BufferedImage image) {
		float scale = Math.min(1f, 160f / Math.max(image.getWidth(), image.getHeight()));
		int w = Math.max(1, Math.round(image.getWidth() * scale)), h = Math.max(1, Math.round(image.getHeight() * scale));
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setColor(Color.WHITE);
		g.fillRect(0, 0, w, h);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(image, 0, 0, w, h, null);
		g.dispose();
		return out;
	}

	/** Abre a confirmação da próxima imagem do computador, se não há outra janela aberta. */
	private void showNextImport() {
		PendingImport next = pendingImports.peek();
		if (next == null || modal != null) {
			return;
		}
		if (next.clip() != null) {
			GifClip.Result gif = next.clip();
			String length = Lang.t("handyphone.time.seconds", Lang.decimal(Math.round(gif.durationMs() / 100.0) / 10.0));
			String text = Lang.t(gif.cut() ? "handyphone.gif.confirm.text_cut" : "handyphone.gif.confirm.text", next.label(), length);
			modal = new ConfirmDialog(Lang.t("handyphone.gif.confirm.title"), text, Lang.t("handyphone.photo.confirm.send"), false, next.preview(), () -> {
				pendingImports.poll();
				if (backend.uploadClip(gif.clip(), true)) {
					clipUploadsInFlight++;
				} else {
					photoNotice(Lang.t("handyphone.photo.not_sent_signal"), true);
				}
				showNextImport();
			}, () -> {
				pendingImports.poll();
				photoNotice(Lang.t("handyphone.photo.not_sent"), false);
				showNextImport();
			});
			dirty = true;
			return;
		}
		String text = Lang.t("handyphone.photo.confirm.text", next.label());
		modal = new ConfirmDialog(Lang.t("handyphone.photo.confirm.title"), text, Lang.t("handyphone.photo.confirm.send"), false, next.preview(), () -> {
			pendingImports.poll();
			if (backend.uploadPhoto(next.jpeg(), true)) {
				uploadsInFlight++;
			} else {
				photoNotice(Lang.t("handyphone.photo.not_sent_signal"), true);
			}
			showNextImport();
		}, () -> {
			pendingImports.poll();
			photoNotice(Lang.t("handyphone.photo.not_sent"), false);
			showNextImport();
		});
		dirty = true;
	}

	/** Mostra uma janela de confirmação sobre a tela (bloquear, sair do grupo...). */
	void confirm(String title, String message, String yesLabel, boolean danger, Runnable onYes) {
		if (modal != null) {
			return;
		}
		modal = new ConfirmDialog(title, message, yesLabel, danger, null, onYes, () -> { });
		dirty = true;
	}

	/** Fecha a janela de confirmação (sem decidir nada; quem fecha chama a ação). */
	void closeModal() {
		modal = null;
		dirty = true;
	}

	/**
	 * Depois de a ação de uma janela rodar: mostra a próxima imagem do computador que ficou esperando atrás dela (uma dica ou a
	 * oferta do tour abrem sozinhas; sem isso a imagem arrastada com elas abertas ficava presa na fila).
	 */
	void afterModal() {
		showNextImport();
	}

	/** Cancela a janela aberta, como o botão "Cancelar" (e o "voltar") fazem. */
	public void cancelModal() {
		ConfirmDialog m = modal;
		modal = null;
		dirty = true;
		if (m != null) {
			m.cancel();
		}
		showNextImport();
	}

	/** Confirma a janela aberta, como o botão de confirmar faz (para os testes). */
	public void confirmModal() {
		ConfirmDialog m = modal;
		modal = null;
		dirty = true;
		if (m != null) {
			m.confirm();
		}
		showNextImport();
	}

	/** O título da janela de confirmação aberta, ou null (para os testes). */
	public String modalTitle() {
		return modal == null ? null : modal.title();
	}

	/** Imagens do computador esperando a confirmação (para os testes). */
	public int pendingImportCount() {
		return pendingImports.size();
	}

	private void photoFailed(String reason) {
		synchronized (this) {
			photoJobs--;
			photoNotice(reason, true);
		}
	}

	/** O servidor respondeu a um envio. Em caso de recusa, o motivo chega à parte, como aviso. */
	public void applyUploadResult(boolean ok) {
		uploadsInFlight = Math.max(0, uploadsInFlight - 1);
		if (ok) {
			photoNotice(Lang.t("handyphone.photo.saved"), false);
		}
		dirty = true;
	}

	/** Aplica a galeria mandada pelo servidor. Fotos que sumiram saem também do cache. */
	public void applyGallery(List<PhoneData.GalleryPhoto> photos, long usedBytes, long quotaBytes, boolean importAllowed) {
		for (PhoneData.GalleryPhoto old : data.gallery) {
			if (photos.stream().noneMatch(p -> p.id() == old.id())) {
				data.photos.forget(old.id());
			}
		}
		data.gallery.clear();
		data.gallery.addAll(photos);
		data.photoUsedBytes = usedBytes;
		data.photoQuotaBytes = quotaBytes;
		data.importAllowed = importAllowed;
		dirty = true;
	}

	/** Uma foto (ou miniatura) já baixada e decodificada. */
	public void applyPhoto(long id, boolean thumb, BufferedImage image) {
		data.photos.put(id, thumb, image);
		dirty = true;
	}

	/** O servidor não mandou uma foto pedida. */
	public void applyPhotoFailed(long id, boolean thumb, boolean retry) {
		data.photos.failed(id, thumb, retry, time);
		dirty = true;
	}

	/** Apaga uma foto da galeria (e das conversas, para todos). */
	void deletePhoto(long id) {
		backend.deletePhoto(id);
		data.gallery.removeIf(p -> p.id() == id);
		data.photos.forget(id);
		photoNotice(Lang.t("handyphone.photo.deleted_notice"), false);
	}

	/** Manda uma foto da galeria para uma conversa e mostra a conversa. */
	void sendPhotoTo(long conversation, long photo) {
		backend.sendPhoto(conversation, photo);
		playSound(PhoneSound.MESSAGE_SENT);
		returnToChat(conversation);
	}

	/** Várias fotos da seleção da Galeria, uma mensagem cada, da mais antiga para a mais nova (a ordem em que foram tiradas). */
	void sendPhotosTo(long conversation, List<Long> photos) {
		List<Long> ordered = new ArrayList<>(photos);
		java.util.Collections.sort(ordered);
		for (long photo : ordered) {
			backend.sendPhoto(conversation, photo);
		}
		playSound(PhoneSound.MESSAGE_SENT);
		returnToChat(conversation);
	}

	/** Apaga várias fotos da galeria (a lista volta do servidor sem elas). */
	void deletePhotos(List<Long> ids) {
		if (!ids.isEmpty()) {
			backend.deletePhotos(ids);
		}
	}

	// ------------------------------------------------------------------ toques e modo silencioso (1.7)

	/** Um toque resolvido: de qual tema vem o som e, se não for null, o arquivo deste computador que toca no lugar dele. */
	public record Tone(String theme, String file) {
	}

	/** A pasta de toques deste computador ({@code <jogo>/handyphone/ringtones/}); nada dela vai ao servidor. */
	public final LocalTones tones = new LocalTones();
	private volatile ToneAudio toneAudio = ToneAudio.NONE;
	private volatile Runnable openToneFolder = () -> { };
	/** Os arquivos aceitos da pasta (a última varredura). */
	private volatile List<String> toneFiles = List.of();
	/** Arquivos que não deu para tocar (formato estranho): voltam ao som do tema até a pasta ser lida de novo. */
	private final java.util.Set<String> toneFailed = java.util.concurrent.ConcurrentHashMap.newKeySet();
	/** O toque da ligação que está tocando agora (do contato, ou o padrão), refeito a cada retrato da ligação. */
	private volatile Tone ring;
	/** Vibrar: até quando (relógio do celular) uma notificação faz o aparelho tremer. */
	private volatile long vibrateUntil;
	/** Prévia em Ajustes: o tema da amostra que está tocando (só durante a chamada ao ouvinte de sons). */
	private static final ThreadLocal<String> PREVIEW_THEME = new ThreadLocal<>();
	private static final ExecutorService TONE_WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HandyPhone-Tone");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY - 1);
		return t;
	});
	private final Object toneLock = new Object();
	/** O pedido de tocar um arquivo mais recente (um mais novo ou parar descarta o anterior), o nome e se é em laço. */
	private Object toneRequest;
	private String toneName;
	private boolean toneLoop;
	/** Os últimos toques decodificados (o toque da ligação não decodifica de novo a cada chamada). */
	private final java.util.LinkedHashMap<String, LocalTones.Pcm> toneCache = new java.util.LinkedHashMap<>(4, 0.75f, true);

	public void setToneAudio(ToneAudio audio) {
		toneAudio = audio == null ? ToneAudio.NONE : audio;
	}

	/** A pasta de toques e quem a abre no sistema. */
	public void setToneFolder(Path root, Runnable open) {
		tones.setRoot(root);
		openToneFolder = open == null ? () -> { } : open;
		rescanTones();
	}

	public void openToneFolder() {
		openToneFolder.run();
	}

	public List<String> toneFiles() {
		return toneFiles;
	}

	/** Lê a pasta de novo (fora da thread de desenho); arquivos que falharam ganham outra chance. */
	public void rescanTones() {
		TONE_WORKER.execute(() -> {
			List<String> list = tones.list();
			toneFailed.clear();
			synchronized (toneCache) {
				toneCache.clear();
			}
			toneFiles = List.copyOf(list);
			dirty = true;
		});
	}

	/** Um toque como gravado nos ajustes, se ainda vale: arquivo (mesmo que a pasta mude depois) ou um tema que existe. */
	String knownTone(String tone) {
		if (tone == null || tone.isEmpty() || tone.startsWith(LocalTones.PREFIX)) {
			return tone == null ? "" : tone;
		}
		return themes.stream().anyMatch(t -> t.id().equals(tone)) ? tone : "";
	}

	/** O que um ajuste de toque toca de fato: o arquivo (se não falhou), o tema escolhido ou o tema de sons. */
	public Tone resolveTone(String setting) {
		String fallback = soundThemeId();
		if (setting == null || setting.isEmpty()) {
			return new Tone(fallback, null);
		}
		if (setting.startsWith(LocalTones.PREFIX)) {
			String name = setting.substring(LocalTones.PREFIX.length());
			return toneFailed.contains(name) ? new Tone(fallback, null) : new Tone(fallback, name);
		}
		return themes.stream().anyMatch(t -> t.id().equals(setting)) ? new Tone(setting, null) : new Tone(fallback, null);
	}

	/** O tema de onde vem cada som: o toque e o som de mensagem têm ajuste próprio; o resto segue o tema de sons. */
	public String soundThemeFor(PhoneSound sound) {
		String preview = PREVIEW_THEME.get();
		if (preview != null) {
			return preview;
		}
		if (sound == PhoneSound.NOTIFICATION || sound == PhoneSound.NOTIFICATION_GROUP) {
			return resolveTone(settings.messageTone()).theme();
		}
		if (sound == PhoneSound.RINGTONE) {
			return ringtone().theme();
		}
		return soundThemeId();
	}

	/** O toque da ligação que está tocando (o do contato numa ligação direta, senão o padrão); lido sem a trava. */
	public Tone ringtone() {
		Tone t = ring;
		return t != null ? t : resolveTone(settings.ringtone());
	}

	/** Refaz o toque da ligação (retrato novo da ligação ou ajuste mudado). Só numa ligação direta vale o toque do contato. */
	private void publishRing() {
		PhoneData.Call call = data.call;
		String peer = call.conversation == 0 ? call.firstNumber() : "";
		String own = peer.isEmpty() ? "" : settings.contactTone(localPhotos.place(), peer);
		ring = resolveTone(own.isEmpty() ? settings.ringtone() : own);
	}

	/** O toque de um contato neste servidor (vazio = o padrão). */
	public String contactTone(String number) {
		return settings.contactTone(localPhotos.place(), number);
	}

	public void setContactTone(String number, String tone) {
		changeSettings(s -> s.setContactTone(localPhotos.place(), number, tone));
	}

	public int soundMode() {
		return settings.soundMode();
	}

	public void setSoundMode(int mode) {
		if (changeSettings(s -> s.setSoundMode(mode)) && mode == PhoneSettings.MODE_VIBRATE) {
			vibrate(450);
		}
	}

	/** O atalho de Controles: Som -> Vibrar -> Silencioso -> Som. Devolve o modo novo. */
	public int cycleSoundMode() {
		int next = (settings.soundMode() + 1) % 3;
		setSoundMode(next);
		return next;
	}

	/** Faz o celular tremer por um tempo (notificação no modo Vibrar). */
	public void vibrate(long ms) {
		vibrateUntil = Math.max(vibrateUntil, PhoneClock.millis() + ms);
	}

	/**
	 * Quanto o celular treme agora (0 a 1): uma notificação no modo Vibrar, ou uma ligação tocando no modo Vibrar (em pulsos). Lido sem a
	 * trava, pela mão e pelo HUD.
	 */
	public float vibration() {
		long now = PhoneClock.millis();
		if (now < vibrateUntil) {
			return 1f;
		}
		if (callView.state() == PhoneData.CALL_INCOMING && settings.soundMode() == PhoneSettings.MODE_VIBRATE && settings.uiSounds()) {
			return now % 1400 < 800 ? 1f : 0f;
		}
		return 0f;
	}

	/** O deslocamento da tremida neste instante (em blocos, para a mão; zero sem vibrar). */
	public float[] vibrationOffset() {
		float v = vibration();
		if (v <= 0f) {
			return new float[] {0f, 0f};
		}
		double t = PhoneClock.millis() / 1000.0;
		return new float[] {(float) (Math.sin(t * 2 * Math.PI * 23) * 0.0035 * v), (float) (Math.cos(t * 2 * Math.PI * 19) * 0.0025 * v)};
	}

	/**
	 * Toca um arquivo de toque. Decodifica fora das threads do jogo e do desenho; se não der, marca o arquivo como falho e chama
	 * {@code onFail} (quem chamou toca o som do tema no lugar).
	 */
	private void playToneFile(String name, boolean loop, Runnable onFail) {
		Object me = new Object();
		synchronized (toneLock) {
			toneRequest = me;
			toneName = name;
			toneLoop = loop;
		}
		toneAudio.stop();
		TONE_WORKER.execute(() -> {
			LocalTones.Pcm pcm;
			synchronized (toneCache) {
				pcm = toneCache.get(name);
			}
			if (pcm == null) {
				try {
					pcm = tones.decode(name);
				} catch (Throwable e) {
					toneFailed.add(name);
					synchronized (toneLock) {
						if (toneRequest == me) {
							toneRequest = null;
							toneName = null;
						}
					}
					if (onFail != null) {
						onFail.run();
					}
					return;
				}
				synchronized (toneCache) {
					toneCache.put(name, pcm);
					while (toneCache.size() > 3) {
						toneCache.remove(toneCache.keySet().iterator().next());
					}
				}
			}
			synchronized (toneLock) {
				if (toneRequest != me) {
					return;
				}
			}
			toneAudio.play(pcm, loop);
		});
	}

	/** Para o arquivo de toque que estiver tocando (prévia, mensagem ou ligação). */
	public void stopTone() {
		synchronized (toneLock) {
			toneRequest = null;
			toneName = null;
			toneLoop = false;
		}
		toneAudio.stop();
	}

	/**
	 * O toque da ligação por um arquivo (chamado a cada tick pelo áudio das ligações): começa o laço se ainda não começou. Falso = o
	 * arquivo não serve (toque o som do tema).
	 */
	public boolean ringFile(String name) {
		if (toneFailed.contains(name)) {
			return false;
		}
		synchronized (toneLock) {
			if (toneLoop && name.equals(toneName)) {
				return true;
			}
		}
		playToneFile(name, true, null);
		return true;
	}

	/** Para o laço do toque da ligação, se for ele que está tocando. */
	public void stopRingFile() {
		boolean ringing;
		synchronized (toneLock) {
			ringing = toneLoop && toneName != null;
		}
		if (ringing) {
			stopTone();
		}
	}

	/** Amostra de um toque em Ajustes (toca em qualquer modo, uma vez). */
	public void previewTone(String setting, boolean forCalls) {
		stopTone();
		Tone tone = resolveTone(setting);
		PhoneSound sound = forCalls ? PhoneSound.RINGTONE : PhoneSound.NOTIFICATION;
		Runnable themed = () -> {
			PREVIEW_THEME.set(tone.theme());
			try {
				soundListener.accept(sound);
			} finally {
				PREVIEW_THEME.remove();
			}
		};
		if (tone.file() != null) {
			playToneFile(tone.file(), false, () -> {
				dirty = true;
				themed.run();
			});
		} else {
			themed.run();
		}
	}

	/** O som de uma notificação de mensagem: o arquivo escolhido (se não há um toque de ligação em laço) ou o som do tema. */
	private void playMessageTone(PhoneSound sound) {
		Tone tone = resolveTone(settings.messageTone());
		boolean ringing;
		synchronized (toneLock) {
			ringing = toneLoop && toneName != null;
		}
		if (tone.file() != null && !ringing) {
			playToneFile(tone.file(), false, () -> soundListener.accept(sound));
		} else {
			soundListener.accept(sound);
		}
	}

	// ------------------------------------------------------------------ clima (1.7)

	/** Quando o celular pediu o clima pela última vez (com o app aberto, repete a cada 30 s: o servidor acompanha por um minuto). */
	private long weatherAskedAt = Long.MIN_VALUE / 2;
	/** Último redesenho do app Clima por tempo (os minutos da contagem andam sozinhos). */
	private long weatherDrawnAt;
	private static final ExecutorService WEATHER_WORK = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HandyPhone-Weather");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY - 1);
		return t;
	});

	/** O tempo do mundo onde o jogador está (pacote {@code WeatherInfo}): guarda e calcula a previsão fora da trava. */
	public void applyWeather(int flags, int precipitation, int clearTime, int rainTime, int thunderTime, long dayTime) {
		boolean wasAvailable = (data.weatherFlags & PhonePayloads.WEATHER_AVAILABLE) != 0;
		data.weatherFlags = flags;
		data.weatherPrecip = precipitation;
		data.weatherClear = clearTime;
		data.weatherRain = rainTime;
		data.weatherThunder = thunderTime;
		data.weatherDayTime = dayTime;
		data.weatherAt = PhoneClock.millis();
		data.forecast = null;
		boolean forecast = (flags & PhonePayloads.WEATHER_FORECAST) != 0 && (flags & PhonePayloads.WEATHER_CYCLE) != 0
			&& (flags & PhonePayloads.WEATHER_HAS_WEATHER) != 0 && rainTime >= 0;
		if (forecast) {
			WeatherForecast.State state = new WeatherForecast.State((flags & PhonePayloads.WEATHER_RAINING) != 0,
				(flags & PhonePayloads.WEATHER_THUNDERING) != 0, clearTime, rainTime, thunderTime);
			long seed = ((long) clearTime * 31 + rainTime) * 1_000_003L + thunderTime * 7L + flags;
			long at = data.weatherAt;
			WEATHER_WORK.execute(() -> {
				WeatherForecast.Result result = WeatherForecast.compute(state, seed);
				synchronized (this) {
					if (data.weatherAt == at) {
						data.forecast = result;
						dirty = true;
					}
				}
			});
		}
		if (wasAvailable != ((flags & PhonePayloads.WEATHER_AVAILABLE) != 0)) {
			updateApps();
		}
		dirty = true;
	}

	private void clearWeather() {
		data.weatherFlags = 0;
		data.forecast = null;
		// Invalida a previsão que ainda estiver sendo calculada (ela só vale se o carimbo for o mesmo).
		data.weatherAt = -1;
		updateApps();
	}

	/** Tiques do jogo desde o último retrato (20 por segundo, pelo relógio do celular). */
	long weatherElapsedTicks() {
		return Math.max(0, (PhoneClock.millis() - data.weatherAt) / 50);
	}

	/**
	 * Com o celular em uso e o clima deste servidor: pede de novo a cada 30 s (os widgets da tela inicial seguem o tempo; o servidor avisa de
	 * mudanças por um minuto a cada pedido). Com o app Clima aberto, redesenha a cada 5 s (a contagem em minutos anda sozinha); na tela inicial,
	 * a cada 30 s (o céu do widget vira com a noite e com a próxima mudança).
	 */
	private void stepWeather() {
		if (!awake || (data.weatherFlags & PhonePayloads.WEATHER_AVAILABLE) == 0) {
			return;
		}
		long now = PhoneClock.millis();
		if (now - weatherAskedAt > 30_000) {
			weatherAskedAt = now;
			backend.requestWeather();
		}
		boolean app = "weather".equals(openAppId());
		if (!app && isAppOpen()) {
			return;
		}
		if (now - weatherDrawnAt > (app ? 5_000 : 30_000)) {
			weatherDrawnAt = now;
			dirty = true;
		}
	}

	/** O app Clima abriu: pede o tempo na hora. */
	void weatherOpened() {
		weatherAskedAt = PhoneClock.millis();
		backend.requestWeather();
	}

	// ------------------------------------------------------------------ fotos neste computador (1.3)

	/** A pasta de fotos deste computador (cópias das fotos tiradas e, sem o mod no servidor, a galeria inteira). */
	public final LocalPhotos localPhotos = new LocalPhotos();
	private volatile Runnable openLocalFolder = () -> { };
	/** O servidor não tem o HandyPhone: a câmera grava só aqui e a Galeria mostra a pasta deste servidor. */
	private volatile boolean localOnly;
	/** O backend do servidor guardado enquanto o local está em uso (para voltar se o servidor anunciar o mod depois). */
	private PhoneBackend serverBackend;
	/** Ids das fotos locais na galeria (negativos, para não confundir com os do servidor), pelo nome do arquivo, e o contrário. */
	private final Map<String, Long> localIds = new java.util.HashMap<>();
	private final Map<Long, String> localNames = new java.util.HashMap<>();
	private long nextLocalId = -1;
	/** Já avisou nesta sessão que a pasta local encheu (não repetir a cada foto). */
	private boolean localFullWarned;

	public void setLocalPhotoRoot(java.nio.file.Path root, Runnable open) {
		localPhotos.setRoot(root);
		openLocalFolder = open == null ? () -> { } : open;
	}

	/** O servidor ou mundo atual: nome da subpasta das fotos locais (limpo pelo LocalPhotos). */
	public void setLocalPhotoPlace(String place) {
		localPhotos.setPlace(place);
		localIds.clear();
		localNames.clear();
		// Conta o espaço usado agora, fora da thread de desenho (a câmera consulta só o resultado).
		int capMb = settings.localPhotosMb();
		IMAGE_WORK.execute(() -> {
			localPhotos.setCapMb(capMb);
			localPhotos.usedBytes();
		});
	}

	public boolean localOnly() {
		return localOnly;
	}

	/** Liga o modo "só neste computador" (servidor sem o mod) ou volta ao servidor (que anunciou o mod). */
	public void setLocalOnly(boolean on) {
		if (on == localOnly) {
			return;
		}
		localOnly = on;
		data.photoInfo.clear();
		infoAsked.clear();
		if (on) {
			serverBackend = backend;
			backend = localBackend();
			data.photos.clear();
			refreshLocalGallery();
		} else {
			backend = serverBackend != null ? serverBackend : PhoneBackend.OFFLINE;
			serverBackend = null;
			data.gallery.clear();
			data.photos.clear();
			data.photoUsedBytes = 0;
			data.photoQuotaBytes = 0;
		}
		dirty = true;
	}

	void openLocalFolder() {
		openLocalFolder.run();
	}

	/** Relê a pasta do servidor atual (fora da thread de desenho) e põe na galeria. */
	private void refreshLocalGallery() {
		IMAGE_WORK.execute(() -> {
			localPhotos.setCapMb(settings.localPhotosMb());
			List<LocalPhotos.Entry> entries = localPhotos.list(PhoneData.MAX_GALLERY_LOCAL);
			long used = localPhotos.usedBytes(), cap = localPhotos.capBytes();
			synchronized (PhoneOS.this) {
				if (!localOnly) {
					return;
				}
				List<PhoneData.GalleryPhoto> list = new ArrayList<>();
				for (LocalPhotos.Entry e : entries) {
					long id = localIds.computeIfAbsent(e.name(), n -> nextLocalId--);
					localNames.put(id, e.name());
					list.add(new PhoneData.GalleryPhoto(id, e.time(), (int) e.size()));
				}
				applyGallery(list, used, cap, false);
			}
		});
	}

	/**
	 * O "servidor" do modo local: só fotos, lidas da pasta com as mesmas defesas de uma foto vinda de um servidor
	 * ({@code PhotoCodec.decodeStored}). Mensagens, contatos, mapa e ligações não existem sem o mod.
	 */
	private PhoneBackend localBackend() {
		return (PhoneBackend) java.lang.reflect.Proxy.newProxyInstance(PhoneBackend.class.getClassLoader(), new Class<?>[] {PhoneBackend.class},
			(proxy, method, args) -> {
				switch (method.getName()) {
					case "requestPhoto" -> loadLocal((Long) args[0], (Boolean) args[1], false);
					case "requestPhotoInfo" -> loadLocal((Long) args[0], false, true);
					case "deletePhoto" -> deleteLocal(List.of((Long) args[0]));
					case "deletePhotos" -> {
						@SuppressWarnings("unchecked")
						List<Long> ids = (List<Long>) args[0];
						deleteLocal(ids);
					}
					case "hashCode" -> {
						return System.identityHashCode(proxy);
					}
					case "equals" -> {
						return proxy == args[0];
					}
					case "toString" -> {
						return "LocalBackend";
					}
					default -> {
					}
				}
				return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
			});
	}

	private void loadLocal(long id, boolean thumb, boolean info) {
		String name;
		synchronized (this) {
			name = localNames.get(id);
		}
		IMAGE_WORK.execute(() -> {
			byte[] bytes = name == null ? null : localPhotos.read(name);
			BufferedImage image = null;
			if (bytes != null) {
				try {
					image = dev.migzu.handyphone.photo.PhotoCodec.decodeStored(bytes);
				} catch (dev.migzu.handyphone.photo.PhotoCodec.PhotoException | RuntimeException e) {
					image = null;
				}
			}
			BufferedImage shown = image != null && thumb ? scaleDown(image, 160) : image;
			int size = bytes == null ? 0 : bytes.length;
			synchronized (PhoneOS.this) {
				if (info) {
					if (image != null) {
						long time = 0;
						for (PhoneData.GalleryPhoto p : data.gallery) {
							if (p.id() == id) {
								time = p.time();
							}
						}
						applyPhotoInfo(new PhoneData.PhotoInfo(id, time, image.getWidth(), image.getHeight(), size, false, "", 0, 0, 0));
					}
				} else if (shown != null) {
					applyPhoto(id, thumb, shown);
				} else {
					applyPhotoFailed(id, thumb, false);
				}
			}
		});
	}

	private void deleteLocal(List<Long> ids) {
		List<String> names = new ArrayList<>();
		synchronized (this) {
			for (long id : ids) {
				String name = localNames.get(id);
				if (name != null) {
					names.add(name);
				}
			}
		}
		IMAGE_WORK.execute(() -> {
			for (String name : names) {
				localPhotos.delete(name);
			}
			refreshLocalGallery();
		});
	}

	private static BufferedImage scaleDown(BufferedImage image, int max) {
		int w = image.getWidth(), h = image.getHeight();
		float k = Math.min(1f, max / (float) Math.max(w, h));
		if (k >= 1f) {
			return image;
		}
		BufferedImage out = new BufferedImage(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = out.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(image, 0, 0, out.getWidth(), out.getHeight(), null);
		g.dispose();
		return out;
	}

	// ------------------------------------------------------------------ música (1.7)

	/** A fila do app Música; o som é da cola ({@link #setMusicOut}). */
	final MusicPlayer music = new MusicPlayer(System.nanoTime());
	final LocalMusic localMusic = new LocalMusic();
	private volatile List<MusicTrack> musicFiles = List.of();
	private List<MusicTrack> musicDiscs = List.of();
	private Runnable openMusicFolder = () -> { };
	private boolean musicScanning;
	/** Segundo da posição já desenhado (a barra de tempo se redesenha uma vez por segundo, só com a música à vista). */
	private long musicShownSecond = -1;

	/** Quem toca (no jogo, o motor de som do Minecraft); troca para tudo o que tocava. */
	public void setMusicOut(MusicOut out) {
		music.setOut(out);
		music.setShuffle(settings.musicShuffle());
		music.setRepeat(settings.musicRepeat());
		music.out().setVolume(settings.mediaVolume() / 100f);
		musicDiscs = List.copyOf(music.out().discs());
		dirty = true;
	}

	/** Pasta das músicas deste computador ({@code <jogo>/handyphone/music/}) e quem a abre no sistema. */
	public void setMusicFolder(java.nio.file.Path folder, Runnable open) {
		localMusic.setRoot(folder);
		openMusicFolder = open == null ? () -> { } : open;
	}

	public LocalMusic localMusic() {
		return localMusic;
	}

	List<MusicTrack> musicDiscs() {
		return musicDiscs;
	}

	List<MusicTrack> musicFiles() {
		return musicFiles;
	}

	/** Lê a pasta de novo (ao abrir o app), fora da thread de desenho. */
	void rescanMusic() {
		try {
			musicDiscs = List.copyOf(music.out().discs());
		} catch (RuntimeException e) {
			// Sem discos agora (fora de um mundo): fica a lista de antes.
		}
		if (musicScanning || localMusic.root() == null) {
			return;
		}
		musicScanning = true;
		IMAGE_WORK.execute(() -> {
			List<MusicTrack> found = List.of();
			try {
				found = localMusic.scan();
			} catch (RuntimeException e) {
				// Pasta estranha: fica a lista vazia.
			}
			synchronized (PhoneOS.this) {
				musicFiles = found;
				musicScanning = false;
				dirty = true;
			}
		});
	}

	void openMusicFolder() {
		java.nio.file.Path root = localMusic.root();
		if (root != null) {
			try {
				java.nio.file.Files.createDirectories(root);
			} catch (IOException | RuntimeException e) {
				// Sem pasta: o sistema avisa ao abrir.
			}
		}
		openMusicFolder.run();
	}

	void playMusic(List<MusicTrack> tracks, int index) {
		music.playList(tracks, index);
		dirty = true;
	}

	long musicPosition() {
		return music.current() == null ? 0 : Math.max(0, music.out().positionMs());
	}

	/** Fase das barrinhas da música que toca (muda uma vez por segundo, junto com a barra de tempo). */
	float musicPhase() {
		return 1 + musicPosition() / 1000;
	}

	void seekMusic(long ms) {
		music.seek(ms);
		dirty = true;
	}

	void setMusicShuffle(boolean on) {
		changeSettings(s -> s.setMusicShuffle(on));
		music.setShuffle(on);
	}

	void setMusicRepeat(int mode) {
		changeSettings(s -> s.setMusicRepeat(mode));
		music.setRepeat(mode);
	}

	/** Volume geral das mídias (1.7): música, clipes (Galeria, conversas, scroll.in) e mensagens de voz. 0 a 100. */
	public void setMediaVolume(int v) {
		changeSettings(s -> s.setMediaVolume(v));
		music.out().setVolume(settings.mediaVolume() / 100f);
	}

	/** O que toca agora (para o jogo, os testes e o "o que faço"); null = nada. */
	public MusicTrack musicTrack() {
		return music.current();
	}

	public boolean musicPlaying() {
		return music.playing();
	}

	/**
	 * A cada tick do jogo (barato sem música): pausa sozinho em ligação (tocando ou em andamento) e com {@code recording} (gravando um
	 * clipe ou mensagem de voz), passa para a próxima no fim, e pede redesenho quando a posição muda de segundo com a música à vista.
	 */
	public void musicTick(boolean recording) {
		if (music.current() == null) {
			if (music.takeChanged()) {
				dirty = true;
			}
			return;
		}
		int state = data.call.state;
		music.tick(recording || voiceRecording() || state == PhoneData.CALL_OUTGOING || state == PhoneData.CALL_INCOMING || state == PhoneData.CALL_ACTIVE);
		if (music.takeChanged()) {
			dirty = true;
		}
		boolean shown = "music".equals(openAppId());
		long second = musicPosition() / 1000;
		if (shown && second != musicShownSecond) {
			musicShownSecond = second;
			dirty = true;
		}
	}

	// ---- lateral 3D (1.7)
	// O que fica FORA da tela, desenhado pela cola no mundo da mão: as teclas de volume na lateral direita do aparelho e o cartão
	// "tocando agora" que flutua ao lado dele. O layout e os toques do cartão moram aqui (pontos lógicos, a mesma medida da face); a cola
	// só sobe a imagem como textura, desenha o quad e converte o clique.

	/** Tamanho do cartão em pontos da face, e a margem transparente em volta dele na imagem (a sombra). */
	public static final int SIDE_CARD_W = 140, SIDE_CARD_H = 70, SIDE_CARD_MARGIN = 5;
	private static final float SIDE_PLAY_X = 20f, SIDE_NEXT_X = 43f, SIDE_BUTTON_Y = 55f, SIDE_BUTTON_R = 11f;
	/** O "×" de fechar (1.8), no canto de cima à direita, e o raio do toque. */
	private static final float SIDE_CLOSE_X = SIDE_CARD_W - 10f, SIDE_CLOSE_Y = 10f, SIDE_CLOSE_R = 9f;
	/**
	 * Faixa cujo cartão foi fechado no "×" (1.8): o cartão some até tocar outra faixa ou até abrir o app Música. Null = nada fechado.
	 */
	private String sideCardDismissed;

	/**
	 * Assinatura do que o cartão mostra: 0 = sem cartão (nada tocando nem pausado); outro valor muda quando a imagem precisa ser refeita
	 * (faixa, pausa, segundo da barra de tempo, cor de destaque, idioma). Com a trava do celular.
	 */
	public long sideCardStamp() {
		MusicTrack t = music.current();
		if (t == null || !settings.sideCard()) {
			return 0;
		}
		if (sideCardDismissed != null) {
			if (sideCardDismissed.equals(t.id())) {
				return 0;
			}
			sideCardDismissed = null; // outra faixa: o cartão volta
		}
		long h = t.id().hashCode();
		h = h * 31 + (music.playing() ? 1 : 2);
		h = h * 31 + musicPosition() / 1000;
		h = h * 31 + accentOr(theme.accent()).getRGB();
		h = h * 31 + (t.artist().isEmpty() ? Lang.t("handyphone.music.now_playing").hashCode() : 0);
		return h == 0 ? 1 : h;
	}

	/**
	 * Desenha o cartão "tocando agora" em pontos lógicos, numa imagem de {@code SIDE_CARD_W + 2 * SIDE_CARD_MARGIN} por
	 * {@code SIDE_CARD_H + 2 * SIDE_CARD_MARGIN} (fundo transparente). Só com algo tocando ou pausado. Com a trava do celular.
	 */
	public void renderSideCard(Graphics2D g) {
		MusicTrack t = music.current();
		if (t == null || sideCardStamp() == 0) {
			return;
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		g.translate(SIDE_CARD_MARGIN, SIDE_CARD_MARGIN);
		float w = SIDE_CARD_W, h = SIDE_CARD_H;
		Color accent = accentOr(theme.accent());
		// Sombra suave e a placa de vidro escuro, com um fio claro na borda (lê-se sobre qualquer paisagem).
		for (int i = 4; i >= 1; i--) {
			g.setColor(new Color(0, 0, 0, 14));
			g.fill(new RoundRectangle2D.Float(-i * 0.8f, 1.5f - i * 0.6f, w + i * 1.6f, h + i * 1.4f, 16 + i * 2, 16 + i * 2));
		}
		g.setColor(new Color(24, 25, 32, 232));
		g.fill(new RoundRectangle2D.Float(0, 0, w, h, 16, 16));
		g.setPaint(new java.awt.GradientPaint(0, 0, new Color(255, 255, 255, 26), 0, h * 0.6f, new Color(255, 255, 255, 0)));
		g.fill(new RoundRectangle2D.Float(0, 0, w, h, 16, 16));
		g.setColor(new Color(255, 255, 255, 46));
		g.setStroke(new java.awt.BasicStroke(0.7f));
		g.draw(new RoundRectangle2D.Float(0.35f, 0.35f, w - 0.7f, h - 0.7f, 15.5f, 15.5f));

		MusicApp.cover(g, t, 8, 8, 34);
		float tx = 49, tw = w - tx - 9;
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 8.6f));
		Ui.text(g, AppContent.fit(g, t.title(), tw - 9), tx, 22f);
		// Fechar (1.8): um "×" discreto no canto.
		g.setColor(new Color(255, 255, 255, 30));
		g.fill(new java.awt.geom.Ellipse2D.Float(SIDE_CLOSE_X - 5.5f, SIDE_CLOSE_Y - 5.5f, 11, 11));
		g.setColor(new Color(0xC9CAD3));
		g.setStroke(new java.awt.BasicStroke(1.1f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
		g.draw(new java.awt.geom.Line2D.Float(SIDE_CLOSE_X - 2.3f, SIDE_CLOSE_Y - 2.3f, SIDE_CLOSE_X + 2.3f, SIDE_CLOSE_Y + 2.3f));
		g.draw(new java.awt.geom.Line2D.Float(SIDE_CLOSE_X + 2.3f, SIDE_CLOSE_Y - 2.3f, SIDE_CLOSE_X - 2.3f, SIDE_CLOSE_Y + 2.3f));
		g.setColor(new Color(0xB8B9C4));
		g.setFont(Ui.font(Font.PLAIN, 7f));
		Ui.text(g, AppContent.fit(g, t.artist().isEmpty() ? Lang.t("handyphone.music.now_playing") : t.artist(), tw), tx, 33.5f);

		// Tocar/pausar (disco branco) e próxima.
		g.setColor(Color.WHITE);
		g.fill(new java.awt.geom.Ellipse2D.Float(SIDE_PLAY_X - 9.5f, SIDE_BUTTON_Y - 9.5f, 19, 19));
		MusicApp.drawIcon(g, music.playing() ? "pause" : "play", SIDE_PLAY_X + (music.playing() ? 0 : 0.6f), SIDE_BUTTON_Y, 4.6f, new Color(0x191A20));
		MusicApp.drawIcon(g, "next", SIDE_NEXT_X, SIDE_BUTTON_Y, 5.2f, Color.WHITE);

		// Barra de tempo, com o tempo tocado e o total.
		long pos = musicPosition();
		float bx = 59, bw = w - bx - 10, by = 52.5f;
		float f = t.durationMs() > 0 ? Math.min(1f, pos / (float) t.durationMs()) : 0f;
		g.setColor(new Color(255, 255, 255, 46));
		g.fill(new RoundRectangle2D.Float(bx, by - 1.3f, bw, 2.6f, 2.6f, 2.6f));
		g.setColor(accent);
		g.fill(new RoundRectangle2D.Float(bx, by - 1.3f, Math.max(2.6f, bw * f), 2.6f, 2.6f, 2.6f));
		g.setColor(Color.WHITE);
		g.fill(new java.awt.geom.Ellipse2D.Float(bx + bw * f - 2.6f, by - 2.6f, 5.2f, 5.2f));
		g.setColor(new Color(0x9A9BA8));
		g.setFont(Ui.font(Font.PLAIN, 5.8f));
		Ui.text(g, MusicApp.time(pos), bx, by + 10.5f);
		if (t.durationMs() > 0) {
			String total = MusicApp.time(t.durationMs());
			Ui.text(g, total, bx + bw - Ui.textWidth(g, total), by + 10.5f);
		}
	}

	/**
	 * Um toque no cartão (celular expandido), em pontos do cartão (0..SIDE_CARD_W, 0..SIDE_CARD_H): tocar/pausar, próxima, e no resto abre
	 * o app Música na página "tocando agora". Falso se não há cartão ou o ponto cai fora dele.
	 */
	public boolean sideCardTap(float x, float y) {
		if (sideCardStamp() == 0 || x < 0 || y < 0 || x > SIDE_CARD_W || y > SIDE_CARD_H) {
			return false;
		}
		if (Math.hypot(x - SIDE_CLOSE_X, y - SIDE_CLOSE_Y) <= SIDE_CLOSE_R) {
			// Fechar: some até a próxima faixa ou até abrir a Música (a música continua tocando).
			sideCardDismissed = music.current().id();
			playSound(PhoneSound.BUTTON);
		} else if (Math.hypot(x - SIDE_PLAY_X, y - SIDE_BUTTON_Y) <= SIDE_BUTTON_R) {
			music.toggle();
			playSound(PhoneSound.BUTTON);
		} else if (Math.hypot(x - SIDE_NEXT_X, y - SIDE_BUTTON_Y) <= SIDE_BUTTON_R) {
			music.next();
			playSound(PhoneSound.BUTTON);
		} else if (!awake || unlock.value < 0.6 || modal != null || callScreenVisible() || welcomeOpen) {
			// Algo cobre a tela (bloqueio, janela de confirmação, ligação, boas-vindas): o toque não abre um app por baixo.
			return true;
		} else {
			// O launch zera a página do app (opened): a página "tocando agora" vem depois dele.
			launch("music");
			if (contents.get("music") instanceof MusicApp app && "music".equals(openAppId())) {
				app.showNow();
			}
			playSound(PhoneSound.ICON_TAP);
		}
		dirty = true;
		return true;
	}

	/** Onde ficam os botões do cartão, em pontos dele: {tocar x, tocar y, próxima x, próxima y} (para a cola e os testes). */
	public static float[] sideCardButtons() {
		return new float[] {SIDE_PLAY_X, SIDE_BUTTON_Y, SIDE_NEXT_X, SIDE_BUTTON_Y, SIDE_CLOSE_X, SIDE_CLOSE_Y};
	}

	/** Tecla de volume da lateral: {@code dir} +1 ou -1 anda 10 no volume geral das mídias (em degraus de 10); devolve o novo volume. */
	public int sideVolume(int dir) {
		int cur = settings.mediaVolume();
		int v = dir > 0 ? (cur / 10 + 1) * 10 : ((cur + 9) / 10 - 1) * 10;
		v = Math.max(0, Math.min(100, v));
		setMediaVolume(v);
		playSound(PhoneSound.BUTTON);
		return v;
	}

	/** Cores das teclas de volume para o tema em uso: {tecla, sinal de + e −} (RGB), combinando com a moldura do tema. */
	public int[] sideKeyColors() {
		return switch (theme.id()) {
			case "retro" -> SIDE_KEYS_RETRO;
			case "aero" -> SIDE_KEYS_AERO;
			case "modern" -> SIDE_KEYS_MODERN;
			default -> SIDE_KEYS_FLAT;
		};
	}

	private static final int[] SIDE_KEYS_RETRO = {0x4C4C56, 0xECECF2}, SIDE_KEYS_AERO = {0xB9C4D6, 0x1B2A4B},
		SIDE_KEYS_MODERN = {0x3C3C54, 0xD4D7FF}, SIDE_KEYS_FLAT = {0x8E929E, 0x1C1D22};

	/** Só para os testes de jogo (outro pacote): põe uma lista para tocar, como o app faria. */
	public void debugPlayMusic(List<MusicTrack> tracks, int index) {
		playMusic(tracks, index);
	}

	/** Só para os testes de jogo: a saída de som em uso (para devolvê-la depois de trocar por uma falsa). */
	public MusicOut debugMusicOut() {
		return music.out();
	}

	// ------------------------------------------------------------------ salvar no computador (1.3)

	/** Pasta onde as fotos são salvas (no jogo, {@code screenshots/handyphone}) e quem a abre no sistema; null = indisponível. */
	private volatile java.nio.file.Path exportFolder;
	private volatile Runnable openExportFolder = () -> { };
	private final java.util.ArrayDeque<Long> exportQueue = new java.util.ArrayDeque<>();
	/** A foto que está sendo baixada/gravada agora (-1 = nenhuma), desde quando, e se a gravação já foi entregue à thread de imagens. */
	private long exportCurrent = -1;
	private double exportSince;
	private boolean exportWriting;
	private int exportOk, exportFailed;
	/** Quanto esperar a foto inteira chegar do servidor antes de desistir dela. */
	private static final double EXPORT_TIMEOUT = 20;

	public void setExportFolder(java.nio.file.Path folder, Runnable open) {
		exportFolder = folder;
		openExportFolder = open == null ? () -> { } : open;
	}

	/** Pasta das fotos salvas (para os testes). */
	public java.nio.file.Path exportFolder() {
		return exportFolder;
	}

	/** Fotos esperando para serem salvas (contando a atual); 0 = nada em andamento. */
	public int exportPending() {
		return exportQueue.size() + (exportCurrent >= 0 ? 1 : 0);
	}

	/**
	 * Salva fotos no computador, em PNG (sem perder nada além do que o JPEG já perdeu), uma por vez: cada uma é baixada inteira do
	 * servidor (o cache guarda poucas) e gravada fora da thread de desenho. No fim, um aviso; tocar nele abre a pasta.
	 */
	void exportPhotos(List<Long> ids) {
		if (exportFolder == null) {
			photoNotice(Lang.t("handyphone.photo.save_unavailable"), true);
			return;
		}
		for (long id : ids) {
			if (id != exportCurrent && !exportQueue.contains(id)) {
				exportQueue.add(id);
			}
		}
		dirty = true;
	}

	private void stepExport() {
		if (exportCurrent < 0) {
			Long next = exportQueue.poll();
			if (next == null) {
				return;
			}
			exportCurrent = next;
			exportSince = time;
			exportWriting = false;
		}
		if (exportWriting) {
			return;
		}
		long id = exportCurrent;
		BufferedImage full = data.photos.full(id, backend, time);
		if (full == null) {
			if (data.photos.isGone(id) || time - exportSince > EXPORT_TIMEOUT) {
				finishExport(false);
			}
			return;
		}
		exportWriting = true;
		java.nio.file.Path folder = exportFolder;
		long taken = photoTime(id);
		IMAGE_WORK.execute(() -> {
			boolean ok = false;
			try {
				java.nio.file.Files.createDirectories(folder);
				String stamp = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss")
					.format(java.time.Instant.ofEpochMilli(taken).atZone(java.time.ZoneId.systemDefault()));
				java.nio.file.Path file = folder.resolve("handyphone_" + stamp + "_" + id + ".png");
				ok = java.nio.file.Files.exists(file) || javax.imageio.ImageIO.write(full, "png", file.toFile());
			} catch (IOException | RuntimeException e) {
				ok = false;
			}
			synchronized (PhoneOS.this) {
				finishExport(ok);
			}
		});
	}

	/** Quando a foto foi tirada (da galeria, ou da mensagem que a trouxe); sem saber, agora. */
	private long photoTime(long id) {
		for (PhoneData.GalleryPhoto p : data.gallery) {
			if (p.id() == id) {
				return p.time();
			}
		}
		for (PhoneData.Conversation c : data.conversations) {
			for (PhoneData.Message m : c.messages) {
				if (m.photo() == id) {
					return m.time();
				}
			}
		}
		return System.currentTimeMillis();
	}

	private void finishExport(boolean ok) {
		if (ok) {
			exportOk++;
		} else {
			exportFailed++;
		}
		exportCurrent = -1;
		exportWriting = false;
		dirty = true;
		if (!exportQueue.isEmpty()) {
			return;
		}
		int saved = exportOk, failed = exportFailed;
		exportOk = 0;
		exportFailed = 0;
		if (saved > 0) {
			showBanner(Lang.t("handyphone.banner.photos"), Lang.plural("handyphone.photo.exported", saved), -1, "gallery");
			bannerAction = openExportFolder;
			playSound(PhoneSound.CONTACT_SAVED);
		}
		if (failed > 0 && saved == 0) {
			photoNotice(Lang.plural("handyphone.photo.save_failed", failed), true);
		}
	}

	/** Último pedido de informações por foto (não repetir a cada quadro enquanto a resposta não chega). */
	private final java.util.Map<Long, Double> infoAsked = new java.util.HashMap<>();

	/** Informações da foto, pedindo ao servidor se ainda não vieram (no máximo um pedido a cada 10 s por foto); null enquanto isso. */
	PhoneData.PhotoInfo photoInfo(long id) {
		PhoneData.PhotoInfo info = data.photoInfo.get(id);
		if (info == null) {
			Double asked = infoAsked.get(id);
			if (asked == null || time - asked > 10) {
				infoAsked.put(id, time);
				backend.requestPhotoInfo(id);
			}
		}
		return info;
	}

	/** O servidor mandou as informações de uma foto. */
	public void applyPhotoInfo(PhoneData.PhotoInfo info) {
		if (data.photoInfo.size() > 400) {
			data.photoInfo.clear();
		}
		data.photoInfo.put(info.id(), info);
		dirty = true;
	}

	/** Aviso de erro no topo, como os do servidor (para regras do próprio celular, por exemplo o limite de fotos por envio). */
	void showError(String text) {
		photoNotice(text, true);
	}

	/** Abre a galeria só para escolher uma foto e enviá-la a essa conversa (botão de anexar). */
	void openGalleryToSend(long conversation) {
		launch("gallery");
		gallery.startPick(conversation);
	}

	/** Encaminha uma foto da galeria: abre a escolha da conversa de destino. */
	void forwardPhoto(long photo) {
		launch("gallery");
		gallery.showSend(this, photo);
	}

	/** Volta a mostrar uma conversa nas Mensagens. */
	void returnToChat(long conversation) {
		launch("messages");
		messages.showChat(conversation);
		openConversation(conversation);
	}

	/** Pede ao servidor a conversa, dizendo até que mensagem o celular já tem (ele só manda o que veio depois). */
	void openConversation(long conversation) {
		PhoneData.Conversation c = data.conversation(conversation);
		backend.open(conversation, c == null ? 0 : data.haveSeq(c));
	}

	// ------------------------------------------------------------------ destaque da roda (celular na mão, sem cursor)

	/** Celular na mão: a roda move um destaque entre o que dá para tocar e o botão esquerdo "toca" o destacado. */
	private boolean focusMode;
	/** Chave do item destacado ("icon:<app>" na tela inicial, a chave da área clicável num app), ou null. */
	private String focusKey;
	/** Camada em que o destaque está (app, janela, ligação; a tela inicial é a lista de apps); trocar de camada recomeça. */
	private Object focusLayer;
	/** Último retângulo do destaque, para achar o vizinho quando a chave some (a lista rolou ou mudou). */
	private float[] focusRect;

	/** Liga o destaque (celular na mão) ou desliga (expandido, com cursor; ou guardado). */
	public void setFocusMode(boolean on) {
		if (focusMode != on) {
			focusMode = on;
			dirty = true;
		}
	}

	public boolean focusMode() {
		return focusMode;
	}

	/** Camada que recebe os toques agora: a janela, a ligação, o app aberto, ou null (tela inicial). */
	private AppContent focusContentLayer() {
		if (modal != null) {
			return modal;
		}
		if (callScreenVisible()) {
			return callScreen;
		}
		if (welcomeOpen) {
			return welcome;
		}
		return isAppOpen() ? content() : null;
	}

	/** Itens destacáveis da camada atual, em ordem de leitura (linhas de cima para baixo, cada linha da esquerda para a direita). */
	private List<Map.Entry<String, float[]>> focusTargets() {
		List<Map.Entry<String, float[]>> out = new ArrayList<>();
		if (!awake || unlock.value < 0.6) {
			return out;
		}
		AppContent layer = focusContentLayer();
		float[] screen = theme.screen();
		if (layer == null && (openApp >= 0 || isAppOpen())) {
			// App sem conteúdo próprio (Sobre: o tema desenha a página) ou app abrindo/fechando: nada a destacar (os ícones estão cobertos).
			return out;
		}
		if (layer != null) {
			float[] area = layer == content() ? theme.appBody() : screen;
			float screenArea = screen[2] * screen[3];
			for (Map.Entry<String, float[]> e : layer.focusTargets().entrySet()) {
				float[] r = e.getValue();
				// Fora da área visível (a lista rolou) ou um "fundo" que pega a tela quase toda (fechar tocando fora): não é um item.
				float visibleH = Math.min(r[1] + r[3], area[1] + area[3]) - Math.max(r[1], area[1]);
				if (visibleH < Math.min(r[3], 8f) * 0.5f || r[2] * r[3] > screenArea * 0.6f) {
					continue;
				}
				out.add(e);
			}
			if (callBarVisible() && layer == content()) {
				out.add(Map.entry("callbar", CallScreen.barRect(screen)));
			}
		} else {
			for (int i = 0; i < apps.size(); i++) {
				float[] r = iconRect(i);
				if (r != null) {
					out.add(Map.entry("icon:" + apps.get(i).id(), r));
				}
			}
		}
		out.sort((a, b) -> {
			float[] ra = a.getValue(), rb = b.getValue();
			float ca = ra[1] + ra[3] / 2f, cb = rb[1] + rb[3] / 2f;
			if (Math.abs(ca - cb) > Math.min(ra[3], rb[3]) / 2f) {
				return Float.compare(ca, cb);
			}
			return Float.compare(ra[0], rb[0]);
		});
		return out;
	}

	/** Caixa de um ícone da tela inicial, medida pelo próprio iconAt do tema (vale para os 4 temas); null se não está à vista. */
	private float[] iconRect(int i) {
		float[] c = theme.iconCenter(this, i);
		if (c == null || theme.iconAt(this, c[0], c[1]) != i) {
			return null;
		}
		float left = 0, right = 0, up = 0, down = 0;
		while (left < 40 && theme.iconAt(this, c[0] - left - 1, c[1]) == i) {
			left++;
		}
		while (right < 40 && theme.iconAt(this, c[0] + right + 1, c[1]) == i) {
			right++;
		}
		while (up < 40 && theme.iconAt(this, c[0], c[1] - up - 1) == i) {
			up++;
		}
		while (down < 40 && theme.iconAt(this, c[0], c[1] + down + 1) == i) {
			down++;
		}
		return new float[] {c[0] - left, c[1] - up, left + right + 1, up + down + 1};
	}

	/** Identidade da camada atual (o app aberto, a janela, a ligação; a tela inicial é a própria lista de apps). */
	private Object focusLayerNow() {
		AppContent layer = focusContentLayer();
		return layer != null ? layer : apps;
	}

	/** Índice do item destacado na lista; se a chave sumiu, o mais perto do último lugar; -1 se não há destaque nesta camada. */
	private int focusIndex(List<Map.Entry<String, float[]>> targets) {
		if (focusKey == null || focusLayerNow() != focusLayer || targets.isEmpty()) {
			return -1;
		}
		for (int i = 0; i < targets.size(); i++) {
			if (targets.get(i).getKey().equals(focusKey)) {
				return i;
			}
		}
		if (focusRect == null) {
			return -1;
		}
		int best = -1;
		float bestD = Float.MAX_VALUE;
		for (int i = 0; i < targets.size(); i++) {
			float[] r = targets.get(i).getValue();
			float d = Math.abs(r[1] + r[3] / 2f - (focusRect[1] + focusRect[3] / 2f)) * 4
				+ Math.abs(r[0] + r[2] / 2f - (focusRect[0] + focusRect[2] / 2f));
			if (d < bestD) {
				bestD = d;
				best = i;
			}
		}
		return best;
	}

	/** Itens tocados com o esquerdo, por camada (o mais recente no fim): ao voltar, o destaque volta para o que levou adiante. */
	private final java.util.ArrayDeque<Map.Entry<Object, String>> focusTrail = new java.util.ArrayDeque<>();
	/** Ícone do último app aberto: ao chegar na tela inicial, o destaque está sempre nele. */
	private String homeFocus;
	/** O esquerdo acabou de tocar: se o item sumir no próximo desenho, abriu-se uma tela nova (destaque no começo dela). */
	private boolean focusForward;
	/** O voltar acabou de agir: se o item sumir, o destaque volta para o que tinha levado à tela de agora. */
	private boolean focusBack;

	private static int indexOfKey(List<Map.Entry<String, float[]>> targets, String key) {
		for (int i = 0; key != null && i < targets.size(); i++) {
			if (targets.get(i).getKey().equals(key)) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Decide o item destacado neste desenho, com a mesma regra em todo lugar:
	 * <ul>
	 * <li>o item de antes continua na tela: fica nele;</li>
	 * <li>tela inicial: o ícone do último app aberto;</li>
	 * <li>voltou (direito, ou fechou uma janela ou a ligação por cima): o último item tocado nesta tela que ainda existe (a página dos
	 * Ajustes, a conversa, o "⋮");</li>
	 * <li>tela nova (app aberto, item tocado que levou adiante, janela): o item principal dela ({@link AppContent#firstFocus}) ou o
	 * primeiro;</li>
	 * <li>o item sumiu por outro motivo (a lista mudou): o vizinho mais perto.</li>
	 * </ul>
	 */
	private int resolveFocus(List<Map.Entry<String, float[]>> targets) {
		Object layer = focusLayerNow();
		boolean sameLayer = layer == focusLayer && focusKey != null;
		int i = sameLayer ? indexOfKey(targets, focusKey) : -1;
		if (i < 0) {
			boolean fromOverlay = !sameLayer && focusLayer != null && focusLayer != apps && !contents.containsValue(focusLayer);
			if (layer == apps) {
				i = indexOfKey(targets, homeFocus);
			} else if (focusBack || fromOverlay) {
				i = trailIndex(layer, targets);
			}
			if (i < 0 && (!sameLayer || focusForward || focusBack)) {
				AppContent content = layer instanceof AppContent a ? a : null;
				i = Math.max(0, indexOfKey(targets, content != null ? content.firstFocus() : null));
			}
			if (i < 0) {
				i = Math.max(0, focusIndex(targets));
			}
			setFocus(targets.get(i));
		}
		focusForward = false;
		focusBack = false;
		return i;
	}

	/** O último item tocado nesta camada que ainda está na tela, ou -1. */
	private int trailIndex(Object layer, List<Map.Entry<String, float[]>> targets) {
		for (java.util.Iterator<Map.Entry<Object, String>> it = focusTrail.descendingIterator(); it.hasNext();) {
			Map.Entry<Object, String> e = it.next();
			if (e.getKey() == layer) {
				int i = indexOfKey(targets, e.getValue());
				if (i >= 0) {
					return i;
				}
			}
		}
		return -1;
	}

	/**
	 * Uma seta de voltar desenhada pelo próprio app (cabeçalho de página) foi tocada: o destaque segue a regra do voltar (o item de onde
	 * veio), como no botão direito, e não a de "tela nova" que o toque ligou.
	 */
	void navigatedBack() {
		focusForward = false;
		focusBack = true;
		dirty = true;
	}

	/** Lembra o item tocado (o mais recente vai para o fim; no máximo 32). */
	private void rememberFocus(Object layer, String key) {
		focusTrail.removeIf(e -> e.getKey() == layer && e.getValue().equals(key));
		focusTrail.addLast(Map.entry(layer, key));
		while (focusTrail.size() > 32) {
			focusTrail.removeFirst();
		}
	}

	private void setFocus(Map.Entry<String, float[]> target) {
		focusLayer = focusLayerNow();
		focusKey = target.getKey();
		focusRect = target.getValue();
		dirty = true;
	}

	/** Chave e retângulo do item destacado agora, ou null; para os testes. */
	public Map.Entry<String, float[]> focused() {
		List<Map.Entry<String, float[]>> targets = focusTargets();
		int i = focusIndex(targets);
		return i < 0 ? null : targets.get(i);
	}

	/**
	 * Roda com o celular na mão: dir = +1 desce para o próximo item, -1 sobe. Na ponta de uma lista que rola, rola a lista
	 * (o destaque fica no item, que sobe ou desce com ela); no fim da tela inicial ou de uma janela, para.
	 */
	public void focusMove(int dir) {
		if (!awake || !focusMode) {
			return;
		}
		List<Map.Entry<String, float[]>> targets = focusTargets();
		if (targets.isEmpty()) {
			scrollContentForFocus(dir);
			return;
		}
		int i = focusIndex(targets);
		if (i < 0) {
			// Primeiro movimento nesta camada: destaca o primeiro (descendo) ou o último (subindo).
			setFocus(targets.get(dir > 0 ? 0 : targets.size() - 1));
			playSound(PhoneSound.SCROLL_TICK);
			return;
		}
		int next = i + dir;
		if (next < 0 || next >= targets.size()) {
			if (focusContentLayer() == null && !isAppOpen() && showHomePage(homePage + (dir > 0 ? 1 : -1))) {
				// Tela inicial (1.7): passou do último (ou do primeiro) ícone, vai para a página do lado e destaca a ponta dela.
				List<Map.Entry<String, float[]>> page = focusTargets();
				if (!page.isEmpty()) {
					setFocus(page.get(dir > 0 ? 0 : page.size() - 1));
				}
				return;
			}
			scrollContentForFocus(dir);
			return;
		}
		setFocus(targets.get(next));
		playSound(PhoneSound.SCROLL_TICK);
		keepFocusVisible();
	}

	/** Na ponta da lista: um clique de rolagem no app (descer = roda para baixo = valor negativo). */
	private void scrollContentForFocus(int dir) {
		AppContent content = content();
		if (content != null && focusContentLayer() == content && content.smoothScroll()) {
			scroll(dir > 0 ? -1f : 1f);
		}
	}

	/** Se o item destacado está cortado pela borda do app, rola o bastante para mostrá-lo inteiro. */
	private void keepFocusVisible() {
		AppContent content = content();
		if (focusRect == null || content == null || focusContentLayer() != content || !content.smoothScroll()) {
			return;
		}
		float[] body = theme.appBody();
		float overBottom = focusRect[1] + focusRect[3] - (body[1] + body[3]);
		float overTop = body[1] - focusRect[1];
		if (overBottom > 0.5f) {
			scroll(-(overBottom + 6f) / AppContent.SCROLL_STEP);
		} else if (overTop > 0.5f) {
			scroll((overTop + 6f) / AppContent.SCROLL_STEP);
		}
	}

	/** Botão esquerdo com o celular na mão: toca no centro do item destacado (o mesmo caminho de um clique). */
	public void focusActivate() {
		if (!awake || !focusMode) {
			return;
		}
		List<Map.Entry<String, float[]>> targets = focusTargets();
		int i = focusIndex(targets);
		if (i < 0) {
			if (!targets.isEmpty()) {
				setFocus(targets.get(0));
				playSound(PhoneSound.SCROLL_TICK);
			}
			return;
		}
		float[] r = targets.get(i).getValue();
		float cx = r[0] + r[2] / 2f, cy = r[1] + r[3] / 2f;
		rememberFocus(focusLayer, targets.get(i).getKey());
		focusForward = true;
		pointerDown(cx, cy);
		pointerUp(cx, cy);
	}

	/** O celular voltou para a mão: o campo de texto em foco solta o teclado (as teclas voltam a ser do jogo). */
	public void blurKeyboard() {
		AppContent layer = focusContentLayer();
		if (layer != null && layer.wantsKeyboard()) {
			layer.blur();
			dirty = true;
		}
	}

	/**
	 * O destaque não é desenhado na imagem da tela: ele é uma borda viva no vidro, animada a cada quadro pela mão 3D (como a cruz
	 * do cursor), sem redesenhar a tela. Aqui só se decide qual item está destacado e se publica onde ele está, em pontos da face.
	 *
	 * @param key   chave do item (muda = o destaque passa para outro item; a mão anima a troca)
	 * @param x     caixa do item {x, y, w, h} e o raio dos cantos
	 * @param clip  área onde o destaque pode aparecer {x, y, w, h} (a tela)
	 * @param color cor da borda (a de destaque dos Ajustes, ou a do tema)
	 */
	public record FocusShape(String key, float x, float y, float w, float h, float arc, float[] clip, int color) {
	}

	private volatile FocusShape focusShape;

	/** Onde está o destaque agora (thread da mão lê), ou null sem destaque. */
	public FocusShape focusShape() {
		return focusShape;
	}

	/** Atualiza o destaque publicado; chamado a cada redesenho da tela. */
	private void drawFocus(Graphics2D g) {
		if (!focusMode || !awake || unlock.value < 0.9) {
			focusShape = null;
			focusForward = false;
			focusBack = false;
			return;
		}
		List<Map.Entry<String, float[]>> targets = focusTargets();
		if (targets.isEmpty()) {
			focusShape = null;
			return;
		}
		int i = resolveFocus(targets);
		// Acompanha o item (a lista rolou, o app redesenhou): guarda o lugar novo.
		focusKey = targets.get(i).getKey();
		float[] r = targets.get(i).getValue();
		focusRect = r;
		float arc = Math.min(10f, Math.min(r[2], r[3]) * 0.45f);
		if (focusKey.startsWith("icon:")) {
			// Na tela inicial o destaque contorna o desenho do ícone (com o raio dos cantos do tema), não a área de toque.
			int iconIndex = -1;
			for (int k = 0; k < apps.size(); k++) {
				if (focusKey.equals("icon:" + apps.get(k).id())) {
					iconIndex = k;
				}
			}
			float[] box = iconIndex < 0 ? null : theme.iconBox(this, iconIndex);
			if (box != null) {
				r = box;
				arc = box[4];
			}
		}
		// A chave inclui a camada: o mesmo nome de área em outra tela (outro app) também é uma troca de item.
		String key = System.identityHashCode(focusLayer) + "/" + focusKey;
		focusShape = new FocusShape(key, r[0], r[1], r[2], r[3], arc, theme.screen().clone(), highlightColor());
	}

	// ------------------------------------------------------------------ toque e teclado

	public void pointerDown(float x, float y) {
		if (!awake || unlock.value < 0.6) {
			return;
		}
		dirty = true;
		if (modal != null) {
			pressedModal = true;
			modal.pointerDown(x, y);
			return;
		}
		if (banner.value > 0.5 && inBanner(x, y)) {
			pressedBanner = true;
			return;
		}
		if (callScreenVisible() || (callBarVisible() && inside(CallScreen.barRect(theme.screen()), x, y))) {
			// A tela da ligação cobre a tela inteira e é dona de todos os toques; a barra minimizada, só da faixa dela.
			pressedCall = true;
			pressedCallId = data.call.id;
			callScreen.pointerDown(x, y);
			return;
		}
		if (welcomeOpen) {
			pressedWelcome = true;
			welcome.pointerDown(x, y);
			return;
		}
		if (theme.backAt(this, x, y)) {
			pressedHomeBar = true;
			pressedPhysicalHome = theme.physicalHomeAt(x, y);
			homeBarPress.target = 1;
			if (pressedPhysicalHome) {
				playSound(PhoneSound.HOME_KEY_DOWN);
			}
			return;
		}
		if (isAppOpen()) {
			AppContent content = content();
			if (content != null && inside(theme.appBody(), x, y)) {
				pressedContent = true;
				content.pointerDown(x, y);
			}
			return;
		}
		if (onClock(x, y)) {
			pressedClock = true;
			playSound(PhoneSound.ICON_TAP);
			return;
		}
		homeDownX = x;
		homeDownY = y;
		pressedHome = true;
		int i = theme.iconAt(this, x, y);
		if (i >= 0) {
			pressedIcon = i;
			press[i].target = 1;
			playSound(PhoneSound.ICON_TAP);
		}
	}

	/** O mouse andou com o botão apertado (arrastar o mapa). */
	public void pointerMove(float x, float y) {
		if (awake && pressedContent) {
			AppContent content = content();
			if (content != null) {
				content.pointerMove(this, x, y);
				dirty = true;
			}
		}
	}

	public void pointerUp(float x, float y) {
		dirty = true;
		if (pressedCall && !pressedModal && !pressedBanner) {
			pressedCall = false;
			// Uma ligação nova que chegou entre apertar e soltar não pode herdar o toque (Recusar valeria para ela).
			if (pressedCallId == data.call.id) {
				callScreen.pointerUp(this, x, y);
			} else {
				callScreen.cancelPointer();
			}
			releasePointer();
			return;
		}
		if (pressedWelcome && !pressedModal && !pressedBanner) {
			pressedWelcome = false;
			if (welcomeOpen) {
				welcome.pointerUp(this, x, y);
			}
			releasePointer();
			return;
		}
		if (pressedModal) {
			ConfirmDialog m = modal;
			pressedModal = false;
			if (m != null) {
				m.pointerUp(this, x, y);
			}
			releasePointer();
			return;
		}
		if (pressedBanner) {
			if (inBanner(x, y)) {
				banner.target = 0;
				if (bannerConversation >= 0 && data.conversation(bannerConversation) != null) {
					boolean alreadyInMessages = "messages".equals(openAppId());
					launch("messages");
					messages.showChat(bannerConversation);
					openConversation(bannerConversation);
					if (alreadyInMessages) {
						playSound(PhoneSound.LIST_ITEM);
					}
				} else {
					playSound(PhoneSound.BUTTON);
					Runnable action = bannerAction;
					bannerAction = null;
					if (action != null) {
						action.run();
					}
				}
			}
		} else if (pressedHomeBar) {
			if (theme.backAt(this, x, y)) {
				back();
			}
		} else if (pressedContent) {
			AppContent content = content();
			if (content != null) {
				content.pointerUp(this, x, y);
			}
		} else if (pressedHome && !isAppOpen() && homePages() > 1 && Math.abs(x - homeDownX) > 36 && Math.abs(x - homeDownX) > Math.abs(y - homeDownY)) {
			// Arrastar para o lado na tela inicial (1.7): troca de página (para a esquerda = próxima).
			showHomePage(homePage + (x < homeDownX ? 1 : -1));
		} else if (pressedHome && !isAppOpen() && pageDotAt(x, y) >= 0) {
			showHomePage(pageDotAt(x, y));
		} else if (pressedIcon >= 0 && theme.iconAt(this, x, y) == pressedIcon && !isAppOpen()) {
			launch(apps.get(pressedIcon).id());
		} else if (pressedClock && onClock(x, y) && !isAppOpen()) {
			launch("weather");
		}
		releasePointer();
	}

	/** O toque está no relógio da tela inicial e o app Clima existe (1.7: o relógio abre o Clima). */
	private boolean onClock(float x, float y) {
		if (isAppOpen() || allApps.stream().noneMatch(a -> a.id().equals("weather"))) {
			return false;
		}
		float[] b = theme.clockBox(this);
		return b != null && x >= b[0] && x <= b[0] + b[2] && y >= b[1] && y <= b[1] + b[3];
	}

	private void releasePointer() {
		pressedClock = false;
		pressedHome = false;
		if (pressedIcon >= 0) {
			press[pressedIcon].target = 0;
		}
		pressedIcon = -1;
		if (pressedPhysicalHome) {
			pressedPhysicalHome = false;
			playSound(PhoneSound.HOME_KEY_UP);
		}
		pressedHomeBar = false;
		pressedBanner = false;
		pressedModal = false;
		if (pressedWelcome) {
			pressedWelcome = false;
			welcome.cancelPointer();
		}
		if (pressedCall) {
			pressedCall = false;
			callScreen.cancelPointer();
		}
		if (pressedContent) {
			pressedContent = false;
			for (AppContent content : contents.values()) {
				content.cancelPointer();
			}
		}
		homeBarPress.target = 0;
	}

	private static boolean inside(float[] rect, float x, float y) {
		return x >= rect[0] && x <= rect[0] + rect[2] && y >= rect[1] && y <= rect[1] + rect[3];
	}

	/** Verdadeiro se há um campo de texto em uso: o jogo deve mandar as teclas para o celular. */
	public boolean wantsKeyboard() {
		AppContent content = awake && modal == null && !callScreenVisible() && !welcomeOpen ? content() : null;
		return content != null && content.wantsKeyboard();
	}

	public void typed(String text) {
		AppContent content = content();
		if (awake && content != null && modal == null && !callScreenVisible() && !welcomeOpen) {
			content.typed(this, text);
			dirty = true;
		}
	}

	public void key(Key key) {
		AppContent content = content();
		if (awake && content != null && modal == null && !callScreenVisible() && !welcomeOpen) {
			content.key(this, key);
			dirty = true;
		}
	}

	/** Onde o cursor estava no último clique da roda (pontos da face; null = sem cursor, como no modo "na mão"). O zoom da foto mira nele. */
	private float[] scrollAnchor;

	public void setScrollAnchor(float[] point) {
		scrollAnchor = point == null ? null : point.clone();
	}

	float[] scrollAnchor() {
		return scrollAnchor;
	}

	/** Roda do mouse; positivo = para cima. Listas recebem o clique aos poucos (ver {@link #step}); degraus, de uma vez. */
	public void scroll(float amount) {
		if (awake && !isAppOpen() && focusContentLayer() == null && modal == null && homePages() > 1 && Math.abs(amount) > 0.01f) {
			// Tela inicial com mais de uma página (1.7): a roda troca de página (para baixo = próxima).
			showHomePage(homePage + (amount < 0 ? 1 : -1));
			return;
		}
		AppContent content = content();
		if (awake && content != null && modal == null && !callScreenVisible() && !welcomeOpen) {
			scrollTickArmed = true;
			if (content.smoothScroll()) {
				if (pendingScrollTarget != content || Math.signum(pendingScroll) != Math.signum(amount)) {
					// Outro app, ou a roda virou de sentido: começa do zero (inverter não deve "frear" o que sobrou).
					pendingScroll = 0;
				}
				pendingScrollTarget = content;
				pendingScroll += amount * settings.scrollSpeed() / 100f;
			} else {
				pendingScroll = 0;
				content.scroll(this, amount);
			}
			dirty = true;
		}
	}

	/** Entrega uma fração da rolagem pendente: ~26% por quadro a 60 Hz, quase tudo em ~200 ms (desacelera no fim). */
	private void stepScroll(double dt) {
		if (pendingScroll == 0f) {
			return;
		}
		AppContent content = content();
		if (!awake || content == null || content != pendingScrollTarget || modal != null || callScreenVisible() || welcomeOpen || !content.smoothScroll()) {
			pendingScroll = 0f;
			pendingScrollTarget = null;
			return;
		}
		float part = Math.abs(pendingScroll) < SCROLL_SNAP ? pendingScroll : pendingScroll * (float) (1 - Math.exp(-SCROLL_RATE * dt));
		pendingScroll -= part;
		content.scroll(this, part);
		dirty = true;
	}

	// ------------------------------------------------------------------ scroll.in (1.4)

	/** Troca os apps à vista (o scroll.in some e aparece); o app aberto continua aberto, ou fecha se sumiu. */
	private void updateApps() {
		List<App> next = visibleApps(data.feedAvailable, (data.weatherFlags & PhonePayloads.WEATHER_AVAILABLE) != 0, !data.mapAppOff);
		if (next.equals(allApps)) {
			return;
		}
		String open = openApp >= 0 ? apps.get(openApp).id() : null;
		allApps = next;
		if (open != null && pageOf(open) >= 0) {
			homePage = pageOf(open);
		}
		rebuildApps(true);
		homeFocus = null;
	}

	/** Aviso do scroll.in sem erro (denúncia enviada). */
	void feedNotice(String text) {
		showBanner(Lang.t("handyphone.app.feed"), text, -1, "feed");
		playSound(PhoneSound.CONTACT_SAVED);
	}

	/** O app está na tela inicial, em qualquer página? (testes: o scroll.in só aparece com servidor que o tem) */
	public boolean appVisible(String id) {
		return allApps.stream().anyMatch(a -> a.id().equals(id));
	}

	/** Ids das publicações do feed já baixadas, do mais novo ao mais antigo (testes). */
	public List<Long> feedPostIds() {
		return data.feed.posts.stream().map(PhoneData.FeedPost::id).toList();
	}

	private void clearFeed() {
		data.feedInfoReceived = false;
		data.feedAvailable = false;
		data.feedMe = "";
		data.feedMeName = "";
		data.feedAdmin = false;
		data.feedEligible = null;
		data.feed.clear();
		data.profile.clear();
		data.profile.author = "";
		data.feedComments.clear();
		updateApps();
	}

	/** O servidor diz se o scroll.in existe aqui (sem isto o ícone nem aparece), os limites e quem é o próprio jogador no feed. */
	public void applyFeedInfo(boolean available, boolean cameraOnly, int maxCaption, int maxComment, String me, String meName, boolean admin) {
		data.feedAdmin = available && admin;
		data.feedInfoReceived = true;
		data.feedAvailable = available;
		data.feedCameraOnly = cameraOnly;
		data.feedMaxCaption = Math.max(1, maxCaption);
		data.feedMaxComment = Math.max(1, maxComment);
		data.feedMe = me;
		data.feedMeName = meName;
		if (!available) {
			data.feed.clear();
			data.profile.clear();
			data.feedComments.clear();
		}
		updateApps();
		dirty = true;
	}

	/**
	 * Uma página do feed ({@code author} vazio = de todos) ou de um perfil. {@code before} 0 = a primeira página (troca a lista);
	 * senão continua depois da publicação {@code before}.
	 */
	public void applyFeedPage(String author, long before, List<PhoneData.FeedPost> posts, boolean more) {
		PhoneData.FeedList list;
		if (author.isEmpty()) {
			list = data.feed;
		} else if (author.equals(data.profile.author)) {
			list = data.profile;
		} else {
			return;
		}
		if (before == 0) {
			list.posts.clear();
		} else if (list.posts.isEmpty() || list.posts.get(list.posts.size() - 1).id() != before) {
			list.loading = false;
			return; // Resposta de um pedido antigo (a lista já mudou): descarta.
		}
		for (PhoneData.FeedPost p : posts) {
			if (list.posts.size() >= PhoneData.MAX_FEED_POSTS) {
				break;
			}
			if (list.find(p.id()) == null) {
				list.posts.add(p);
			}
		}
		list.more = more && list.posts.size() < PhoneData.MAX_FEED_POSTS;
		list.loaded = true;
		list.loading = false;
		dirty = true;
	}

	/**
	 * Uma publicação mudou (curtida, comentário, legenda): troca onde estiver. Uma que o celular não tem e é mais nova que todas da
	 * lista é uma publicação nova (1.8: o servidor a manda na hora): entra no topo do feed e do perfil do autor, se aberto.
	 */
	public void applyFeedPost(PhoneData.FeedPost post) {
		if (!data.feed.replace(post)) {
			data.feed.addNewest(post);
		}
		if (!data.profile.replace(post) && post.author().equals(data.profile.author)) {
			data.profile.addNewest(post);
		}
		dirty = true;
	}

	/** Uma publicação saiu (apagada pelo dono, por um administrador, ou a foto saiu). */
	public void applyFeedGone(long post) {
		data.feed.posts.removeIf(p -> p.id() == post);
		data.profile.posts.removeIf(p -> p.id() == post);
		data.feedComments.remove(post);
		dirty = true;
	}

	/** Os comentários de uma publicação (todos os que o jogador pode ver, do mais antigo ao mais novo). */
	public void applyFeedComments(long post, List<PhoneData.FeedComment> comments) {
		if (data.feedComments.size() > 64) {
			data.feedComments.clear();
		}
		data.feedComments.put(post, new ArrayList<>(comments));
		dirty = true;
	}

	/** As fotos da galeria que podem ser publicadas. */
	public void applyFeedEligible(List<Long> ids) {
		data.feedEligible = new java.util.HashSet<>(ids);
		dirty = true;
	}

	/** Tipos de atividade do scroll.in que viram aviso. */
	public static final int FEED_LIKE = 0, FEED_COMMENT = 1, FEED_REPORT = 2;

	/** Alguém curtiu ou comentou uma publicação do jogador: aviso discreto (respeita o "aviso no topo" dos Ajustes). */
	public void applyFeedActivity(int kind, String name, long post) {
		data.feedActivity.add(0, new PhoneData.FeedActivity(kind, name, post, System.currentTimeMillis()));
		if (data.feedActivity.size() > PhoneData.MAX_FEED_ACTIVITY) {
			data.feedActivity.subList(PhoneData.MAX_FEED_ACTIVITY, data.feedActivity.size()).clear();
		}
		boolean watching = awake && "feed".equals(openAppId()) && contents.get("feed") instanceof FeedApp f && f.showingActivity();
		if (!watching) {
			feedUnseen = Math.min(feedUnseen + 1, 999);
			publishBadges();
		}
		if (kind == FEED_REPORT) {
			// Para administradores: aviso do servidor, não notificação social (aparece mesmo com o aviso no topo desligado).
			showBanner(Lang.t("handyphone.app.feed"), Lang.t("handyphone.feed.activity.report"), -1, "feed");
			playSound(PhoneSound.NOTIFICATION);
			return;
		}
		String text = Lang.t(kind == FEED_COMMENT ? "handyphone.feed.activity.comment" : "handyphone.feed.activity.like", name);
		notificationBanner(Lang.t("handyphone.app.feed"), text, "feed");
		playSound(PhoneSound.NOTIFICATION);
		dirty = true;
	}

	// ------------------------------------------------------------------ ligações

	/** O servidor diz se as ligações existem aqui. */
	public void applyCallInfo(boolean available, boolean crossDimension) {
		data.callInfoReceived = true;
		data.callsAvailable = available;
		data.callsCrossDimension = crossDimension;
		dirty = true;
	}

	// ------------------------------------------------------------------ videochamada (1.8)

	/**
	 * Câmera que o jogador escolheu na chamada: desligada, frente ou trás (a visão dele). Volta a desligada a cada chamada. A frente é o
	 * boneco do jogador sobre a vista de trás borrada (a vista do jogo não muda); com {@link #callRealSelfie} a vista vira para o rosto,
	 * como na selfie do app Câmera, também com o celular na mão, andando (decisões do Migzu, 2026-12-12 e 2026-12-13). O botão de virar
	 * gira entre traseira, boneco e selfie real; ligar a câmera começa no modo da última chamada ({@link PhoneSettings#callCameraMode}).
	 */
	public static final int CALL_CAMERA_OFF = 0, CALL_CAMERA_FRONT = 1, CALL_CAMERA_BACK = 2;
	int callCamera = CALL_CAMERA_OFF;
	/** Câmera da frente com a selfie de verdade (vista solta) em vez do boneco. Só vale com a tela da chamada à vista ({@link #callSelfie}). */
	boolean callRealSelfie;
	/** Quando ({@link #time}) o modo da câmera foi trocado: o nome do modo aparece por {@link #CALL_MODE_LABEL_SECONDS} sobre o vídeo. */
	double callModeShownAt = -100;
	static final double CALL_MODE_LABEL_SECONDS = 1.5;
	/** Os vídeos da chamada, decodificados e montados numa imagem só. */
	final CallVideo callVideo = new CallVideo();
	/** O atlas do último desenho da tela da chamada e se ele saiu pelo vidro (lidos no {@link #step}). */
	BufferedImage callAtlasDrawn;
	boolean callVideoOnGlassUsed;
	/** O último {@code video_camera} mandado (para só mandar quando muda): chamada, estado, assistindo. */
	private long videoSentCall;
	private int videoSentState = -1;
	private boolean videoSentWatching;

	/** O servidor diz se a videochamada existe aqui. */
	public void applyVideoInfo(boolean available, int maxVideo, int maxKBps) {
		data.videoAvailable = available;
		data.videoMax = maxVideo;
		data.videoMaxKBps = maxKBps;
		if (!available) {
			callCamera = CALL_CAMERA_OFF;
		}
		dirty = true;
	}

	/** O servidor mandou o vídeo da chamada do ponto de vista do jogador. */
	public void applyVideoState(long call, int mine, boolean slotFree, int width, int height, int fps, List<PhoneData.VideoSlot> slots) {
		data.video = call == 0 ? PhoneData.Video.NONE : new PhoneData.Video(call, mine, slotFree, width, height, fps, List.copyOf(slots));
		if (call != 0 && call == data.call.id && mine == 0 && !slotFree && callCamera != CALL_CAMERA_OFF) {
			// Sem vaga: a câmera que o jogador ligou volta a desligada (o servidor já avisou).
			callCamera = CALL_CAMERA_OFF;
		}
		java.util.Set<String> on = new java.util.HashSet<>();
		for (PhoneData.VideoSlot slot : data.video.slots()) {
			if (slot.state() == 1) {
				on.add(slot.number());
			}
		}
		callVideo.retain(on, callCamera != CALL_CAMERA_OFF);
		dirty = true;
	}

	/** Um quadro de outra pessoa da chamada; só entra se a câmera dela está ligada, segundo o último estado do servidor. */
	public void videoFrame(long call, String number, byte[] jpeg) {
		if (call == 0 || call != data.call.id || data.video.call() != call) {
			return;
		}
		for (PhoneData.VideoSlot slot : data.video.slots()) {
			if (slot.number().equals(number) && slot.state() == 1) {
				callVideo.offer(number, jpeg);
				return;
			}
		}
	}

	/** O próprio quadro (quadrinho), já cortado no tamanho do envio. Pode ser chamado de qualquer thread. */
	public void offerSelfVideo(BufferedImage frame) {
		callVideo.offerSelf(frame);
	}

	/** A tela da chamada mostra vídeo (a própria câmera escolhida, ou a de alguém ligada ou pausada)? */
	boolean callVideoMode() {
		return data.call.state == PhoneData.CALL_ACTIVE && data.videoAvailable
			&& (callCamera != CALL_CAMERA_OFF || data.video.call() == data.call.id && !data.video.slots().isEmpty());
	}

	/** O botão de câmera da tela da chamada. */
	void toggleCallCamera() {
		if (data.call.state != PhoneData.CALL_ACTIVE || !data.videoAvailable) {
			return;
		}
		if (callCamera != CALL_CAMERA_OFF) {
			callCamera = CALL_CAMERA_OFF;
			callRealSelfie = false;
		} else if (data.video.call() == data.call.id && !data.video.slotFree()) {
			showBanner(Lang.t("handyphone.banner.call"), Lang.t("handyphone.notice.video_full"), -1, "phone");
			playSound(PhoneSound.ERROR);
			return;
		} else {
			// Começa no modo da última chamada.
			setCallCameraMode(settings.callCameraMode(), false);
		}
		videoTick();
		dirty = true;
	}

	/** O botão de virar: traseira -> boneco -> selfie real -> traseira. O modo novo fica lembrado para a próxima chamada. */
	void flipCallCamera() {
		if (callCamera != CALL_CAMERA_OFF) {
			int next = switch (callCameraMode()) {
				case PhoneSettings.CALL_MODE_BACK -> PhoneSettings.CALL_MODE_DOLL;
				case PhoneSettings.CALL_MODE_DOLL -> PhoneSettings.CALL_MODE_REAL;
				default -> PhoneSettings.CALL_MODE_BACK;
			};
			setCallCameraMode(next, true);
		}
	}

	/** O modo da câmera agora ({@code PhoneSettings.CALL_MODE_*}; com a câmera desligada, o da última chamada). */
	public int callCameraMode() {
		if (callCamera == CALL_CAMERA_BACK) {
			return PhoneSettings.CALL_MODE_BACK;
		}
		if (callCamera == CALL_CAMERA_FRONT) {
			return callRealSelfie ? PhoneSettings.CALL_MODE_REAL : PhoneSettings.CALL_MODE_DOLL;
		}
		return settings.callCameraMode();
	}

	private void setCallCameraMode(int mode, boolean label) {
		callCamera = mode == PhoneSettings.CALL_MODE_BACK ? CALL_CAMERA_BACK : CALL_CAMERA_FRONT;
		callRealSelfie = mode == PhoneSettings.CALL_MODE_REAL;
		changeSettings(st -> st.setCallCameraMode(mode));
		if (label) {
			callModeShownAt = time;
		}
		dirty = true;
	}

	/** A câmera que o jogador escolheu ({@code CALL_CAMERA_*}). */
	public int callCamera() {
		return callCamera;
	}

	/** Mostrando a tela da chamada com o celular em uso (é só aí que a câmera manda e o vídeo dos outros chega). */
	private boolean callVideoWatching() {
		return data.call.state == PhoneData.CALL_ACTIVE && data.videoAvailable && callScreenVisible();
	}

	/**
	 * A câmera manda agora? Escolhida, tela da chamada à vista com o celular em uso e o servidor já com ela ligada. Fora da tela (barra
	 * verde) ou com o celular guardado, ela fica pausada: a vista volta ao normal e ninguém filma sem o jogador ver o que sai.
	 */
	public boolean callVideoSending() {
		return callCamera != CALL_CAMERA_OFF && callVideoWatching() && data.video.call() == data.call.id && data.video.mine() == 1;
	}

	/** A vista do jogo vai para a frente do jogador (selfie real) pela videochamada: com o modo escolhido e a tela da chamada à vista (na mão ou expandido). */
	public boolean callSelfie() {
		return callCamera == CALL_CAMERA_FRONT && callRealSelfie && callVideoWatching();
	}

	/** A câmera da frente manda o boneco (o padrão): o quadro é o boneco do jogador sobre a vista de trás borrada. */
	public boolean callDoll() {
		return callCamera == CALL_CAMERA_FRONT && !callSelfie();
	}

	/** A câmera da frente está no modo "selfie real". */
	public boolean callRealSelfie() {
		return callCamera == CALL_CAMERA_FRONT && callRealSelfie;
	}

	/** Tamanho e fps em que a câmera manda agora (do servidor): {largura, altura, fps}. */
	public int[] callVideoFormat() {
		PhoneData.Video v = data.video;
		return new int[] {v.width(), v.height(), v.fps()};
	}

	/** Teto de KB/s do servidor. */
	public int callVideoMaxKBps() {
		return data.videoMaxKBps;
	}

	/** Id da ligação atendida, ou 0. */
	public long activeCallId() {
		return data.call.state == PhoneData.CALL_ACTIVE ? data.call.id : 0;
	}

	/**
	 * A cada tick do cliente (também com o celular guardado): diz ao servidor a própria câmera e se a tela da chamada está à vista, só
	 * quando muda.
	 */
	public void videoTick() {
		long call = data.videoAvailable ? activeCallId() : 0;
		if (call == 0) {
			if (callCamera != CALL_CAMERA_OFF || data.video != PhoneData.Video.NONE) {
				callCamera = CALL_CAMERA_OFF;
				data.video = PhoneData.Video.NONE;
				callVideo.clear();
			}
			videoSentCall = 0;
			videoSentState = -1;
			return;
		}
		// Fora da tela da chamada (guardou, saiu dela) a vista volta ao normal sozinha: callSelfie() exige a tela à vista. O modo fica.
		boolean watching = callVideoWatching();
		int state = callCamera == CALL_CAMERA_OFF ? 0 : watching ? 1 : 2;
		if (call != videoSentCall || state != videoSentState || watching != videoSentWatching) {
			videoSentCall = call;
			videoSentState = state;
			videoSentWatching = watching;
			backend.videoCamera(call, state, watching);
		}
	}

	/** Testes: a opção "selfie real" (só vale com a câmera da frente e o celular expandido). */
	public void setCallRealSelfieForTests(boolean on) {
		callRealSelfie = on;
		dirty = true;
	}

	/** Testes: liga a câmera da chamada (frente ou trás) como o botão. */
	public void setCallCameraForTests(int camera) {
		callCamera = camera;
		videoTick();
		dirty = true;
	}

	/** Testes: o vídeo da chamada como o servidor mandou. */
	public PhoneData.Video callVideoState() {
		return data.video;
	}

	/** Testes e medição: o vídeo montado (composições, decodificações). */
	public CallVideo callVideoForTests() {
		return callVideo;
	}

	/**
	 * Aplica o retrato da ligação do jogador. O celular só desenha o que o servidor manda; os sons de toque (em laço)
	 * e o ícone do HUD seguem o {@link #callView()}.
	 */
	public void applyCall(long id, int state, int reason, long conversation, boolean muted, boolean voice, int seconds, List<PhoneData.CallPart> parts) {
		PhoneData.Call call = data.call;
		int previous = call.state;
		long previousId = call.id;
		String previousPeer = call.firstNumber();
		if (state == PhoneData.CALL_NONE) {
			call.clear();
		} else {
			// A tela minimizada continua assim quando a ligação passa de "chamando" para "atendida", mas nunca numa chamada nova.
			boolean keepMinimized = call.minimized && call.id == id && state != PhoneData.CALL_INCOMING;
			call.id = id;
			call.state = state;
			call.reason = reason;
			call.conversation = conversation;
			call.muted = muted;
			call.voice = voice;
			call.parts = List.copyOf(parts);
			call.minimized = keepMinimized;
			if (state == PhoneData.CALL_ACTIVE) {
				// Só ao atender: um retrato novo da mesma ligação (mudo, voz) não pode fazer o cronômetro recuar até 1 s.
				if (previous != PhoneData.CALL_ACTIVE || call.answeredLocalMs == 0 || previousId != id) {
					call.answeredLocalMs = PhoneClock.millis() - seconds * 1000L;
				}
			} else if (state == PhoneData.CALL_ENDED) {
				call.endedSeconds = seconds;
				call.endedUntilMs = PhoneClock.millis() + 2400;
				call.minimized = false;
				if (reason == PhoneData.END_MISSED) {
					// Perdida enquanto tocava: um aviso, sem tela cheia.
					String who = previous == PhoneData.CALL_INCOMING && !previousPeer.isEmpty() ? data.displayName(previousPeer) : Lang.t("handyphone.banner.call");
					call.clear();
					notificationBanner(who, Lang.t("handyphone.banner.missed_call"), "phone");
					playSound(PhoneSound.NOTIFICATION);
				}
			}
		}
		publishCall();
		dirty = true;
	}

	/** A tela de "encerrada" some sozinha. Roda também com o celular guardado (a thread de desenho para quando ele não está à vista). */
	private void expireCall() {
		PhoneData.Call call = data.call;
		if (call.state == PhoneData.CALL_ENDED && PhoneClock.millis() > call.endedUntilMs) {
			call.clear();
			publishCall();
			dirty = true;
		}
	}

	/** Ganchos para os testes de tela. */
	public void typeInPhoneApp(String digits) {
		phone.setDialed(digits);
		dirty = true;
	}

	public void selectPhoneTab(int tab) {
		phone.selectTab(tab);
		dirty = true;
	}

	public void callForTests(String number) {
		startCall(number);
	}

	public void expandCallForTests() {
		expandCall();
	}

	public void answerCallForTests() {
		answerCall();
	}

	public void dismissCallForTests() {
		dismissCall();
	}

	/** Centros (em coordenadas da face) dos botões da tela da ligação, para os testes tocarem neles. */
	public float[] answerButtonCenter() {
		return CallScreen.buttonCenter(theme.screen(), 1);
	}

	/** Botões da videochamada para os testes: 0 = câmera, 1 = virar, 2 = microfone, 3 = desligar (sem vídeo, a câmera fica no meio). */
	/** Testes: o centro de uma área da tela da chamada no último desenho (ou null). */
	public float[] callAreaCenter(String key) {
		float[] r = callScreen.focusTargets().get(key);
		return r == null ? null : new float[] {r[0] + r[2] / 2f, r[1] + r[3] / 2f};
	}

	public float[] videoButtonCenter(int index) {
		if (!callVideoMode()) {
			float[] c = CallScreen.buttonCenter(theme.screen(), 0);
			return new float[] {c[0], c[1] + 0};
		}
		return CallScreen.videoButtonCenter(theme.screen(), index);
	}

	public float[] muteButtonCenter() {
		return CallScreen.buttonCenter(theme.screen(), -1);
	}

	public float[] hangupButtonCenter() {
		if (callVideoMode()) {
			return CallScreen.videoButtonCenter(theme.screen(), 3);
		}
		return CallScreen.buttonCenter(theme.screen(), data.call.state == PhoneData.CALL_ACTIVE ? 1 : 0);
	}

	private void publishCall() {
		PhoneData.Call call = data.call;
		int joined = 0;
		for (PhoneData.CallPart part : call.parts) {
			if (part.joined()) {
				joined++;
			}
		}
		callView = call.state == PhoneData.CALL_NONE ? PhoneData.CallView.NONE : new PhoneData.CallView(call.id, call.state, call.reason, call.muted, joined);
		publishRing();
	}

	/** O que o áudio e o HUD precisam da ligação; pode ser lido a qualquer momento, sem a trava. */
	public PhoneData.CallView callView() {
		return callView;
	}

	/** Estado atual da ligação, para os testes. */
	public int callState() {
		return data.call.state;
	}

	/** Motivo do fim da última ligação, para os testes. */
	public int callReason() {
		return data.call.reason;
	}

	/** Número do outro lado da ligação, ou vazio, para os testes. */
	public String callPeer() {
		return data.call.firstNumber();
	}

	/** Conversa de grupo da ligação (0 = ligação direta), para os testes. */
	public long callConversation() {
		return data.call.conversation;
	}

	/** Id da ligação do celular (0 = nenhuma), para os testes. */
	public long callId() {
		return data.call.id;
	}

	/** As ligações existem neste servidor, segundo o servidor (para os testes). */
	public boolean callsAvailable() {
		return data.callsAvailable;
	}

	/** O próprio jogador está no mudo (para os testes). */
	public boolean callMuted() {
		return data.call.muted;
	}

	/** A tela da ligação está minimizada (para os testes). */
	public boolean callMinimized() {
		return data.call.minimized;
	}

	/** A tela cheia da ligação está à vista (o jogador está com o celular na mão e ela não foi minimizada)? */
	boolean callScreenVisible() {
		PhoneData.Call call = data.call;
		if (!awake || call.state == PhoneData.CALL_NONE) {
			return false;
		}
		return call.state == PhoneData.CALL_INCOMING || call.state == PhoneData.CALL_ENDED || !call.minimized;
	}

	/** A barra verde (ligação minimizada) está à vista? */
	boolean callBarVisible() {
		PhoneData.Call call = data.call;
		return awake && call.minimized && (call.state == PhoneData.CALL_ACTIVE || call.state == PhoneData.CALL_OUTGOING);
	}

	/** O servidor mandou o histórico de chamadas. */
	public void applyCallLog(List<PhoneData.CallLogEntry> entries) {
		data.callLog.clear();
		data.callLog.addAll(entries);
		if (settings.callsSeenAt() == 0) {
			// Primeira vez com a bolinha: o histórico antigo não conta.
			changeSettings(s -> s.setCallsSeenAt(System.currentTimeMillis()));
		}
		publishBadges();
		dirty = true;
	}

	/** Quantas linhas os recentes têm (para os testes). */
	public int callLogCount() {
		return data.callLog.size();
	}

	/** Chama um grupo (ou entra na chamada dele) a partir do cabeçalho da conversa. */
	void callGroup(long conversation) {
		if (!checkCanCall()) {
			return;
		}
		backend.callGroup(conversation);
	}

	public void callGroupForTests(long conversation) {
		callGroup(conversation);
	}

	/** Liga para um número a partir do celular. O servidor decide; aqui só se confere o que já se sabe sem perguntar. */
	/** Confere o que dá para saber sem perguntar ao servidor antes de ligar; avisa o jogador se não dá. */
	private boolean checkCanCall() {
		if (backend == PhoneBackend.OFFLINE || data.number.isEmpty()) {
			phoneNotice(Lang.t("handyphone.no_signal"));
			return false;
		}
		if (!data.callsAvailable) {
			phoneNotice(Lang.t("handyphone.call.unavailable"));
			return false;
		}
		if (hasCall()) {
			phoneNotice(Lang.t("handyphone.call.already"));
			return false;
		}
		return true;
	}

	void startCall(String number) {
		if (!checkCanCall()) {
			return;
		}
		if (number.isEmpty()) {
			phoneNotice(Lang.t("handyphone.call.enter_number"));
			return;
		}
		backend.callStart(number);
	}

	private void phoneNotice(String text) {
		showBanner(Lang.t("handyphone.app.phone"), text, -1, "phone");
		playSound(PhoneSound.ERROR);
	}

	void answerCall() {
		if (data.call.state == PhoneData.CALL_INCOMING) {
			backend.callAnswer(data.call.id);
		}
	}

	/** Recusa, cancela ou desliga, conforme o estado. Quem decide o que acontece é o servidor; ele responde com o novo estado. */
	void declineCall() {
		PhoneData.Call call = data.call;
		if (call.state == PhoneData.CALL_INCOMING || call.state == PhoneData.CALL_OUTGOING || call.state == PhoneData.CALL_ACTIVE) {
			backend.callDecline(call.id);
		}
	}

	void toggleCallMute() {
		PhoneData.Call call = data.call;
		if (call.state == PhoneData.CALL_ACTIVE) {
			backend.callMute(call.id, !call.muted);
		}
	}

	/** A tela de "encerrada" foi dispensada (toque ou voltar). */
	void dismissCall() {
		if (data.call.state == PhoneData.CALL_ENDED) {
			data.call.clear();
			publishCall();
			dirty = true;
		}
	}

	/** Reabre a tela da ligação a partir da barra verde. */
	void expandCall() {
		data.call.minimized = false;
		dirty = true;
	}

	/** Liga a quem está em uma conversa direta (botão do cabeçalho); o celular abre o Telefone só se faltar algo a mostrar. */
	void callFromChat(String number) {
		startCall(number);
	}

	/** Há ligação chamando, tocando ou atendida? (A tela de "encerrada" não conta: já acabou.) */
	boolean hasCall() {
		int state = data.call.state;
		return state == PhoneData.CALL_INCOMING || state == PhoneData.CALL_OUTGOING || state == PhoneData.CALL_ACTIVE;
	}

	private void drawCall(Graphics2D g) {
		if (callScreenVisible() || callBarVisible()) {
			float[] screen = theme.screen();
			Shape oldClip = g.getClip();
			g.clip(new Rectangle2D.Float(screen[0], screen[1], screen[2], screen[3]));
			callScreen.render(g, this, screen[0], screen[1], screen[2], screen[3], new Color(0x2FB75A));
			g.setClip(oldClip);
		}
	}

	// ------------------------------------------------------------------ desenho

	/**
	 * Desenha a face inteira do aparelho. O Graphics2D já deve estar escalado
	 * para coordenadas lógicas; {@code pixelScale} é usado só para o cache do papel de parede.
	 */
	public void render(Graphics2D g, float pixelScale) {
		float snow = snowAlpha();
		if (snow <= 0.01f) {
			snowBase = null;
			renderFrame(g, pixelScale);
			return;
		}
		// Neve: a tela sem a neve fica pronta numa imagem; um quadro só de neve cola a imagem e desenha os flocos por cima (redesenhar
		// a tela inteira 12 vezes por segundo custava de 3 a 10 ms por quadro, conforme o tema).
		int w = Math.round(FACE_W * pixelScale), h = Math.round(FACE_H * pixelScale);
		if (snowBase == null || snowBase.getWidth() != w || snowBase.getHeight() != h) {
			snowBase = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			snowBaseStale = true;
		}
		if (snowBaseStale || dirty || isAnimating()) {
			Graphics2D bg = snowBase.createGraphics();
			bg.scale(pixelScale, pixelScale);
			renderFrame(bg, pixelScale);
			bg.dispose();
			snowBaseStale = false;
		}
		java.awt.geom.AffineTransform t = g.getTransform();
		Composite c = g.getComposite();
		g.setComposite(AlphaComposite.Src);
		g.scale(1 / pixelScale, 1 / pixelScale);
		g.drawImage(snowBase, 0, 0, null);
		g.setTransform(t);
		g.setComposite(c);
		float[] screen = theme.screen();
		Shape clip = g.getClip();
		float r = theme.screenRadius() * 2 + 2;
		g.clip(new java.awt.geom.RoundRectangle2D.Float(screen[0] + 1, screen[1] + 1, screen[2] - 2, screen[3] - 2, r, r));
		Wallpapers.snow(g, snowFrame < 0 ? 0 : snowFrame / (double) SNOW_FPS, screen[0], screen[1], screen[2], screen[3], snow);
		g.setClip(clip);
	}

	// ---- páginas da tela inicial (1.7)

	private boolean pressedHome;
	private float homeDownX, homeDownY;

	/** Caixa das bolinhas de página {x, y, w, h}: centradas, logo acima do dock (ou no pé da tela); null com uma página só. */
	private float[] pageDotsBox() {
		int pages = homePages();
		if (pages < 2) {
			return null;
		}
		float[] own = theme.pageDotsBox(this);
		if (own != null) {
			return own;
		}
		float[] screen = theme.screen();
		float top = screen[1] + screen[3] - 30;
		for (int i = 0; i < apps.size(); i++) {
			if (apps.get(i).dock()) {
				float[] r = theme.iconBox(this, i);
				if (r == null) {
					r = iconRect(i);
				}
				if (r != null) {
					top = Math.min(top, r[1] - 16);
				}
			}
		}
		float w = pages * PAGE_DOT_GAP + 12;
		return new float[] {screen[0] + screen[2] / 2f - w / 2f, top, w, 14};
	}

	private static final float PAGE_DOT_GAP = 14;

	/** A bolinha de página tocada; -1 fora delas. */
	private int pageDotAt(float x, float y) {
		float[] b = pageDotsBox();
		if (b == null || y < b[1] - 4 || y > b[1] + b[3] + 4 || x < b[0] || x > b[0] + b[2]) {
			return -1;
		}
		return Math.max(0, Math.min(homePages() - 1, (int) ((x - b[0]) / b[2] * homePages())));
	}

	private void drawPageDots(Graphics2D g) {
		if (openApp >= 0 && appOpen.value > 0.98 || unlock.value < 0.5 || theme.pageDotsBox(this) != null) {
			return;
		}
		float[] b = pageDotsBox();
		if (b == null) {
			return;
		}
		float alpha = (float) Math.max(0, Math.min(1, 1 - (openApp >= 0 ? appOpen.value : 0))) * (float) Math.min(1, unlock.value);
		int pages = homePages();
		float cy = b[1] + b[3] / 2f;
		for (int p = 0; p < pages; p++) {
			float cx = b[0] + 6 + PAGE_DOT_GAP * p + PAGE_DOT_GAP / 2f;
			boolean on = p == homePage;
			float r = on ? 3.4f : 2.6f;
			g.setColor(new Color(0, 0, 0, Math.round(70 * alpha)));
			g.fill(new java.awt.geom.Ellipse2D.Float(cx - r - 0.8f, cy - r - 0.8f, (r + 0.8f) * 2, (r + 0.8f) * 2));
			g.setColor(new Color(255, 255, 255, Math.round((on ? 245 : 140) * alpha)));
			g.fill(new java.awt.geom.Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2));
		}
	}

	private void renderFrame(Graphics2D g, float pixelScale) {
		videoSurface = null;
		renderScale = pixelScale;
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

		Composite src = g.getComposite();
		g.setComposite(AlphaComposite.Clear);
		g.fillRect(0, 0, FACE_W, FACE_H);
		g.setComposite(src);

		theme.render(g, this, pixelScale);
		drawPageDots(g);
		drawBadge(g);
		drawWelcome(g);
		drawCall(g);
		drawModal(g);
		drawBanner(g);
		drawFocus(g);
		theme.drawScreenMask(g, pixelScale);
	}

	/** A janela de confirmação, sobre a tela inteira (menos a moldura do aparelho). */
	private void drawModal(Graphics2D g) {
		ConfirmDialog m = modal;
		if (m == null) {
			return;
		}
		float[] screen = theme.screen();
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(screen[0], screen[1], screen[2], screen[3]));
		Color accent = accentOr(openApp >= 0 ? apps.get(openApp).c2() : new Color(0x1976D2));
		m.render(g, this, screen[0], screen[1], screen[2], screen[3], accent);
		g.setClip(oldClip);
	}

	/**
	 * Desenha o conteúdo de um app na área dada. Retorna false se o app ainda não
	 * tem conteúdo (o tema então mostra o "Em breve").
	 */
	boolean drawApp(Graphics2D g, App app, float[] body, Color accent) {
		AppContent content = still && stillActivity != PhonePayloads.ACTIVITY_HOME ? stillContent : contents.get(app.id());
		if (content == null) {
			return false;
		}
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(body[0], body[1], body[2], body[3]));
		content.render(g, this, body[0], body[1], body[2], body[3], accentOr(accent));
		g.setClip(oldClip);
		return true;
	}

	/** Bolinha vermelha com as mensagens não lidas, sobre o ícone de Mensagens na tela inicial. */
	/** Selos vermelhos nos ícones da tela inicial: Mensagens (não lidas), Telefone (perdidas), Mapa (localização nova), scroll.in. */
	private void drawBadge(Graphics2D g) {
		float visible = Ui.clamp01((unlock.f() - 0.85f) / 0.15f) * Ui.clamp01(1 - appOpen.f() * 6);
		if (visible <= 0) {
			return;
		}
		for (App app : apps) {
			int n = iconBadge(app.id());
			if (n > 0) {
				drawBadge(g, app.id(), n, visible);
			}
		}
	}

	private void drawBadge(Graphics2D g, String appId, int unread, float visible) {
		float[] c = iconCenter(appId);
		String count = unread > 99 ? "99+" : Integer.toString(unread);
		Composite old = g.getComposite();
		g.setComposite(AlphaComposite.SrcOver.derive(visible));
		g.setFont(Ui.font(Font.BOLD, 7f));
		float w = Math.max(12, Ui.textWidth(g, count) + 6.5f), x = c[0] + 8, y = c[1] - 17;
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(x - 1, y - 1, w + 2, 14, 14, 14));
		g.setColor(new Color(0xE5392E));
		g.fill(new RoundRectangle2D.Float(x, y, w, 12, 12, 12));
		g.setColor(Color.WHITE);
		Ui.centered(g, count, x + w / 2f, y + 8.7f);
		g.setComposite(old);
	}

	/** Retângulo do aviso, dentro da tela do tema: {x, y, w, h}. */
	private float[] bannerRect() {
		float[] screen = theme.screen();
		return new float[] {screen[0] + 6, screen[1] + 18, screen[2] - 12, 34};
	}

	private boolean inBanner(float x, float y) {
		return inside(bannerRect(), x, y);
	}

	private void drawBanner(Graphics2D g) {
		float b = banner.f();
		if (b <= 0.01f) {
			return;
		}
		float[] screen = theme.screen(), r = bannerRect();
		Shape oldClip = g.getClip();
		Composite old = g.getComposite();
		g.clip(new Rectangle2D.Float(screen[0], screen[1], screen[2], screen[3]));
		g.setComposite(AlphaComposite.SrcOver.derive(Ui.clamp01(b)));
		float y = r[1] - (1 - b) * 46;
		g.setColor(new Color(0, 0, 0, 70));
		g.fill(new RoundRectangle2D.Float(r[0], y + 1.6f, r[2], r[3], 12, 12));
		g.setColor(new Color(0x23252C));
		g.fill(new RoundRectangle2D.Float(r[0], y, r[2], r[3], 12, 12));
		// O scroll.in usa a cor do ícone dele; o resto, o verde de sempre.
		Color dot = "feed".equals(bannerGlyph) ? new Color(0xD32F2F) : new Color(0x35C759);
		g.setColor(dot);
		g.fill(new Ellipse2D.Float(r[0] + 7, y + 8, 18, 18));
		java.awt.geom.AffineTransform t = g.getTransform();
		g.translate(r[0] + 9, y + 10);
		g.scale(14 / 34f, 14 / 34f);
		Ui.glyph(g, bannerGlyph, Color.WHITE, "feed".equals(bannerGlyph) ? dot : Color.WHITE);
		g.setTransform(t);
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 8.4f));
		Ui.text(g, AppContent.fit(g, bannerTitle, r[2] - 38), r[0] + 30, y + 14);
		g.setColor(new Color(0xC9CCD6));
		g.setFont(Ui.font(Font.PLAIN, 7.6f));
		Ui.text(g, AppContent.fit(g, bannerText, r[2] - 38), r[0] + 30, y + 25.5f);
		g.setComposite(old);
		g.setClip(oldClip);
	}

	/** O nome da tecla que puxa o celular, para o aviso da tela de bloqueio ("U"); o jogo o atualiza (o PhoneOS não conhece as teclas). */
	private volatile String useKeyName = "U";

	public void setUseKeyName(String name) {
		if (!name.equals(useKeyName)) {
			useKeyName = name;
			dirty = true;
		}
	}

	String useKeyName() {
		return useKeyName;
	}

	/**
	 * O idioma (ou um pacote de recursos) mudou: o que foi montado com texto, como a hora, é refeito no próximo quadro.
	 * Quem chama segura a trava do PhoneOS.
	 */
	public void languageChanged() {
		lastClockMinute = -1;
		lastClock = "";
		// A moldura pronta (imagem em cache) pode ter texto desenhado, como a marca no aparelho: refaz no próximo quadro.
		theme.releaseCaches();
		dirty = true;
	}

	/**
	 * Imagem parada da tela, como os outros jogadores veem o celular de fora (terceira pessoa): a tela inicial do tema, sem relógio, sem
	 * nada do jogador (um PhoneOS novo, sem dados) e sem cursor nem destaque. Desenhada uma vez por tema; o tamanho é o da face
	 * ({@link #FACE_W} x {@link #FACE_H}) vezes a escala.
	 */
	public static java.awt.image.BufferedImage renderStill(String themeId, float pixelScale) {
		return renderStill(themeId, PhonePayloads.ACTIVITY_HOME, pixelScale);
	}

	/**
	 * Imagem parada de uma atividade (1.7, {@code PhonePayloads.ACTIVITY_*}): o app certo do tema com um desenho genérico no lugar do conteúdo
	 * ({@link StillContent}), ou a tela de ligação sem nome nem número. Nada do jogador: o PhoneOS é novo, sem dados.
	 */
	public static java.awt.image.BufferedImage renderStill(String themeId, int activity, float pixelScale) {
		PhoneOS os = new PhoneOS();
		os.still = true;
		os.stillActivity = activity < 0 || activity > PhonePayloads.MAX_ACTIVITY ? PhonePayloads.ACTIVITY_HOME : activity;
		os.stillContent = new StillContent(os.stillActivity);
		os.switchTheme(themeId);
		os.setAwake(true);
		switch (os.stillActivity) {
			case PhonePayloads.ACTIVITY_CALL -> stillCall(os.data.call);
			case PhonePayloads.ACTIVITY_CAMERA, PhonePayloads.ACTIVITY_RECORDING -> os.launch("camera");
			case PhonePayloads.ACTIVITY_MESSAGES -> os.launch("messages");
			case PhonePayloads.ACTIVITY_MAP -> os.launch("map");
			case PhonePayloads.ACTIVITY_FEED -> {
				// O ícone do scroll.in só existe com o servidor avisando; aqui não há servidor.
				os.data.feedAvailable = true;
				os.updateApps();
				os.launch("feed");
			}
			default -> {
			}
		}
		for (int i = 0; i < 240; i++) {
			os.step(1 / 60.0);
		}
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(Math.round(FACE_W * pixelScale), Math.round(FACE_H * pixelScale),
			java.awt.image.BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.scale(pixelScale, pixelScale);
		os.render(g, pixelScale);
		g.dispose();
		return img;
	}

	/**
	 * 1.8.2 (travada na primeira puxada): desenha um PhoneOS descartável do tema {@code frames} vezes, numa thread qualquer e sem dados do
	 * jogador (como o {@link #renderStill}), só para carregar fontes e deixar o Java2D e o JIT quentes antes do primeiro desenho de verdade.
	 */
	public static void warmUp(String themeId, float pixelScale, int frames) {
		PhoneOS os = new PhoneOS();
		os.still = true;
		os.stillActivity = PhonePayloads.ACTIVITY_HOME;
		os.stillContent = new StillContent(os.stillActivity);
		os.switchTheme(themeId);
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(Math.round(FACE_W * pixelScale), Math.round(FACE_H * pixelScale),
			java.awt.image.BufferedImage.TYPE_INT_ARGB);
		for (int i = 0; i < frames; i++) {
			// A puxada de verdade vai da tela de bloqueio para a inicial: as duas e a passagem entre elas, em ciclos de 1 s.
			if (i % 60 == 0) {
				os.setAwake(false);
			} else if (i % 60 == 15) {
				os.setAwake(true);
			}
			os.step(1 / 60.0);
			Graphics2D g = img.createGraphics();
			g.scale(pixelScale, pixelScale);
			os.render(g, pixelScale);
			g.dispose();
		}
	}

	/** Os temas, na ordem fixa em que viajam pela rede (o índice é o número do tema no pacote de pose). */
	public static final List<String> THEME_IDS = List.of("retro", "aero", "flat", "modern");

	/** Imagem parada (ver {@link #renderStill}): sem relógio. */
	private boolean still;
	private int stillActivity;
	private AppContent stillContent;

	/** Imagem parada (ligação vista de fora: sem nome nem número). */
	boolean isStill() {
		return still;
	}

	/** Uma ligação em andamento sem ninguém (a tela de ligação vista de fora). */
	private static void stillCall(PhoneData.Call call) {
		call.id = 1;
		call.state = PhoneData.CALL_ACTIVE;
		call.voice = true;
		call.parts = List.of(new PhoneData.CallPart("", true, true, false));
	}

	String clockText() {
		if (still) {
			return "";
		}
		return lastClock.isEmpty() ? LocalDateTime.now().format(timeFormat()) : lastClock;
	}
}
