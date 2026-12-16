package dev.migzu.handyphone.client.os;

/**
 * Todas as opções do celular que o jogador escolhe no app Ajustes, num lugar só. O PhoneOS guarda uma instância e avisa quem
 * salva quando algo muda; o mod grava os campos como estão no {@code handyphone.json} (Gson, campo a campo: um arquivo antigo
 * sem um campo fica com o padrão daqui). Valores fora da faixa (arquivo editado à mão) são corrigidos por {@link #normalize()}.
 * <p>
 * Os números são inteiros em porcentagem para o arquivo ficar legível. A tecla que puxa o celular não mora aqui: é do jogo
 * (Controles, {@code options.txt}).
 */
public final class PhoneSettings {
	/** Como o item escolhido pela roda é marcado no modo "na mão". */
	public enum Highlight {
		FLUID("fluid"), CALM("calm"), SIMPLE("simple");

		final String id;

		Highlight(String id) {
			this.id = id;
		}

		public String id() {
			return id;
		}

		static Highlight of(String id) {
			for (Highlight h : values()) {
				if (h.id.equals(id)) {
					return h;
				}
			}
			return FLUID;
		}
	}

	/** Desenho do cursor no modo expandido (no vidro, onde o mouse cai na tela). */
	public enum Cursor {
		CROSS("cross"), HAND("hand");

		final String id;

		Cursor(String id) {
			this.id = id;
		}

		public String id() {
			return id;
		}

		static Cursor of(String id) {
			for (Cursor c : values()) {
				if (c.id.equals(id)) {
					return c;
				}
			}
			return CROSS;
		}
	}

	public static final int MIN_SCROLL_SPEED = 50, MAX_SCROLL_SPEED = 200;

	// Aparência
	private String theme = PhoneOS.DEFAULT_THEME;
	/** Cor do aparelho em 0xRRGGBB; -1 = a cor do próprio tema. */
	private int accent = -1;
	/**
	 * Papel de parede (1.5, ver {@link Wallpapers}): "auto" = nunca escolheu (o do tema, e o de Natal em dezembro), "theme" = o do tema
	 * sempre, ou um dos prontos, ou "photo" (a foto guardada neste computador). Id desconhecido (versão futura) aparece como o do tema.
	 */
	private String wallpaper = Wallpapers.AUTO;
	/** Enfeite de fim de ano (neve, pisca-pisca e o papel de parede de Natal), só em dezembro. Arquivo sem o campo = ligado. */
	private boolean seasonal = true;
	/** Assistente de boas-vindas (1.5) terminado ou pulado: não aparece de novo. */
	private boolean welcomeDone = false;
	/** A versão das últimas Novidades já mostradas (1.8; vazio = nenhuma). Nunca aparecem duas vezes na mesma instalação. */
	private String newsSeen = "";
	/** Apps cuja dica de primeira vez já apareceu (1.8.1; nunca duas vezes). Arquivo sem o campo = nenhuma. */
	private java.util.List<String> tipsSeen = new java.util.ArrayList<>();
	/** A oferta do tour ("Conhecer o celular?") já apareceu (1.8.1; uma vez só). */
	private boolean tourOffered = false;
	/** Bolinhas de notificação ao lado da barra de itens (1.5). Arquivo sem o campo = ligadas. */
	private boolean hudIcons = true;
	/** Quais bolinhas aparecem (com a chave geral ligada): mensagens, chamadas perdidas, localização, scroll.in. Sem o campo = todas. */
	private boolean hudMessages = true, hudMissed = true, hudLive = true, hudFeed = true;
	/**
	 * Hora (do servidor, ms) da última vez que o jogador abriu o Telefone: as chamadas perdidas depois dela contam na bolinha. 0 = nunca
	 * (a primeira lista de chamadas não conta o histórico antigo). Não é uma opção: só fica no arquivo para valer entre sessões.
	 */
	private long callsSeenAt = 0;
	// Navegação
	private String highlight = Highlight.FLUID.id;
	/**
	 * Só para ler arquivos da 1.1 (a chave "Animação do destaque" saiu na 1.2: o estilo Simples é o parado). {@code false} vira o
	 * Simples em {@link #normalize()} e o campo some do arquivo (o Gson não grava null).
	 */
	private Boolean highlightAnimated;
	/** Cor do destaque da roda em 0xRRGGBB; -1 = automática (um tom diferente da cor de destaque, para não sumir nos botões). */
	private int highlightColor = -1;
	/** Cursor do modo expandido; arquivo antigo sem o campo = cruz. */
	private String cursorStyle = Cursor.CROSS.id;
	/** Velocidade da rolagem, em % do padrão. */
	private int scrollSpeed = 100;
	/** Quanto do balanço da caminhada sobra com o celular na mão, em %. */
	private int handSway = 10;
	private boolean controlsHint = true;
	// Sons
	private boolean uiSounds = true;
	private boolean keyboardSounds = true;
	/** Volume dos sons do celular, em %. */
	private int volume = 100;
	/** De qual tema vêm os sons; vazio = do tema em uso (o visual e os sons separados: Aero com os sons do Minimalista, etc.). */
	private String soundTheme = "";
	// Notificações
	private boolean notifyBanner = true;
	private boolean notifySound = true;
	// Privacidade (1.3): os outros jogadores veem o celular na sua mão (só o aparelho, nunca a tela). Arquivo sem o campo = ligado.
	private boolean showToOthers = true;
	/** O próprio número à vista (1.7): escondido por padrão, como um número de banco, com o olho em Contatos para mostrar (bom para quem faz live). */
	private boolean showNumber = false;
	/**
	 * Privacidade (1.7): com o celular à mostra, os outros veem também o que a tela mostra (genérico: ligação, câmera, mensagens, mapa;
	 * nunca o conteúdo). Arquivo sem o campo = desligado ("Só o celular", o padrão, para ninguém ser surpreendido).
	 */
	private boolean showActivity = false;
	/** Cópia das fotos que o jogador tira neste computador (1.3; ver LocalPhotos). Arquivo sem o campo = ligada. */
	private boolean localCopies = true;
	/** Teto da pasta de fotos deste computador, em MB (todas as pastas de servidor juntas). Só pelo arquivo. */
	private int localPhotosMb = 500;
	// Câmera (1.3): grade de terços no visor e temporizador do disparo (0, 3 ou 10 s). Lembrados como num celular de verdade.
	private boolean cameraGrid = false;
	private int cameraTimer = 0;
	/**
	 * Videochamada (1.8): o modo da câmera da última chamada, com que a próxima começa ao ligar a câmera (decisão do Migzu, 2026-12-13:
	 * sempre lembrado, sem opção nos Ajustes). {@link #CALL_MODE_DOLL} (padrão), {@link #CALL_MODE_REAL} ou {@link #CALL_MODE_BACK}.
	 */
	private int callCameraMode = CALL_MODE_DOLL;
	public static final int CALL_MODE_BACK = 0, CALL_MODE_DOLL = 1, CALL_MODE_REAL = 2;
	/**
	 * Mensagens de voz (1.7): falso (padrão, decisão do Migzu) = enquanto grava, a voz não vai para a proximidade nem para a ligação do
	 * Simple Voice Chat; verdadeiro = quem está perto (e na ligação) ouve como sempre.
	 */
	private boolean voicePublic = false;
	// Mídia (1.7): volume geral das mídias do celular (música, clipes, mensagens de voz), aleatório e repetir (0 = não, 1 = a lista, 2 = a música).
	private int mediaVolume = 70;
	private boolean musicShuffle = false;
	/** Cartão "tocando agora" ao lado do aparelho (1.8; arquivo antigo sem o campo = ligado). */
	private boolean sideCard = true;
	private int musicRepeat = 0;
	/** Velocidade das mensagens de voz (1.7), índice em {@link #VOICE_SPEEDS}; lembrada como no WhatsApp. */
	private int voiceSpeed = 0;
	/** Modo do celular (1.7): {@link #MODE_SOUND}, {@link #MODE_VIBRATE} ou {@link #MODE_SILENT}; vale para o toque e as notificações. */
	private int soundMode = MODE_SOUND;
	/**
	 * Toque das ligações e som das mensagens (1.7): vazio = o do tema de sons, o id de um tema ({@code retro}, {@code aero}...) ou
	 * {@code file:<nome>}, um arquivo da pasta de toques deste computador ({@link LocalTones}; nada vai ao servidor).
	 */
	private String ringtone = "", messageTone = "";
	/** Toque por contato (1.7): chave {@code <servidor>|<número>} (os números são de cada servidor), valor como {@link #ringtone}. */
	private java.util.Map<String, String> contactTones = new java.util.LinkedHashMap<>();

	public static final int MODE_SOUND = 0, MODE_VIBRATE = 1, MODE_SILENT = 2;
	/** Quantos toques por contato o arquivo guarda (os mais antigos saem). */
	public static final int MAX_CONTACT_TONES = 300;

	/** Velocidades das mensagens de voz, na ordem do botão. */
	public static final float[] VOICE_SPEEDS = {1f, 1.5f, 2f};

	/** Durações do temporizador da Câmera, em segundos, na ordem do botão (0 = desligado). */
	public static final int[] CAMERA_TIMERS = {0, 3, 10};

	public PhoneSettings copy() {
		PhoneSettings c = new PhoneSettings();
		c.theme = theme;
		c.accent = accent;
		c.wallpaper = wallpaper;
		c.seasonal = seasonal;
		c.welcomeDone = welcomeDone;
		c.newsSeen = newsSeen;
		c.tipsSeen = new java.util.ArrayList<>(tipsSeen);
		c.tourOffered = tourOffered;
		c.hudIcons = hudIcons;
		c.hudMessages = hudMessages;
		c.hudMissed = hudMissed;
		c.hudLive = hudLive;
		c.hudFeed = hudFeed;
		c.callsSeenAt = callsSeenAt;
		c.highlight = highlight;
		c.highlightAnimated = highlightAnimated;
		c.highlightColor = highlightColor;
		c.cursorStyle = cursorStyle;
		c.scrollSpeed = scrollSpeed;
		c.handSway = handSway;
		c.controlsHint = controlsHint;
		c.uiSounds = uiSounds;
		c.keyboardSounds = keyboardSounds;
		c.volume = volume;
		c.soundTheme = soundTheme;
		c.notifyBanner = notifyBanner;
		c.notifySound = notifySound;
		c.showToOthers = showToOthers;
		c.showNumber = showNumber;
		c.showActivity = showActivity;
		c.localCopies = localCopies;
		c.localPhotosMb = localPhotosMb;
		c.cameraGrid = cameraGrid;
		c.cameraTimer = cameraTimer;
		c.callCameraMode = callCameraMode;
		c.voicePublic = voicePublic;
		c.mediaVolume = mediaVolume;
		c.musicShuffle = musicShuffle;
		c.sideCard = sideCard;
		c.musicRepeat = musicRepeat;
		c.voiceSpeed = voiceSpeed;
		c.soundMode = soundMode;
		c.ringtone = ringtone;
		c.messageTone = messageTone;
		c.contactTones = new java.util.LinkedHashMap<>(contactTones);
		return c;
	}

	/** Corrige o que veio fora da faixa ou vazio (arquivo editado à mão ou de uma versão futura). */
	public PhoneSettings normalize() {
		if (theme == null || theme.isBlank()) {
			theme = PhoneOS.DEFAULT_THEME;
		}
		theme = theme.trim();
		if (accent != -1) {
			accent &= 0xFFFFFF;
		}
		wallpaper = wallpaper == null || wallpaper.isBlank() ? Wallpapers.AUTO : wallpaper.trim();
		highlight = Highlight.of(highlight).id;
		if (Boolean.FALSE.equals(highlightAnimated)) {
			highlight = Highlight.SIMPLE.id;
		}
		highlightAnimated = null;
		cursorStyle = Cursor.of(cursorStyle).id;
		if (highlightColor != -1) {
			highlightColor &= 0xFFFFFF;
		}
		scrollSpeed = clamp(scrollSpeed, MIN_SCROLL_SPEED, MAX_SCROLL_SPEED);
		handSway = clamp(handSway, 0, 100);
		volume = clamp(volume, 0, 100);
		mediaVolume = clamp(mediaVolume, 0, 100);
		musicRepeat = clamp(musicRepeat, 0, 2);
		soundTheme = soundTheme == null ? "" : soundTheme.trim();
		localPhotosMb = clamp(localPhotosMb, 50, 20_000);
		soundMode = clamp(soundMode, MODE_SOUND, MODE_SILENT);
		ringtone = cleanTone(ringtone);
		messageTone = cleanTone(messageTone);
		java.util.Map<String, String> tones = new java.util.LinkedHashMap<>();
		if (contactTones != null) {
			contactTones.forEach((k, v) -> {
				String t = cleanTone(v);
				if (k != null && k.length() <= 100 && k.indexOf('|') > 0 && !t.isEmpty() && tones.size() < MAX_CONTACT_TONES) {
					tones.put(k, t);
				}
			});
		}
		contactTones = tones;
		if (java.util.Arrays.stream(CAMERA_TIMERS).noneMatch(t -> t == cameraTimer)) {
			cameraTimer = 0;
		}
		if (newsSeen == null || newsSeen.length() > 16) {
			newsSeen = "";
		}
		java.util.List<String> tips = new java.util.ArrayList<>();
		if (tipsSeen != null) {
			for (String t : tipsSeen) {
				if (t != null && t.length() <= 32 && !tips.contains(t) && tips.size() < 64) {
					tips.add(t);
				}
			}
		}
		tipsSeen = tips;
		if (callCameraMode < CALL_MODE_BACK || callCameraMode > CALL_MODE_REAL) {
			callCameraMode = CALL_MODE_DOLL;
		}
		return this;
	}

	private static int clamp(int v, int min, int max) {
		return Math.max(min, Math.min(max, v));
	}

	public String theme() {
		return theme;
	}

	/** -1 = a cor do tema. */
	public int accent() {
		return accent;
	}

	public Highlight highlight() {
		return Highlight.of(highlight);
	}

	public Cursor cursorStyle() {
		return Cursor.of(cursorStyle);
	}

	/** -1 = automática. */
	public int highlightColor() {
		return highlightColor;
	}

	/** O destaque anda (ondula e cresce na troca de item): todos menos o Simples, que é parado. */
	public boolean highlightAnimated() {
		return highlight() != Highlight.SIMPLE;
	}

	public int scrollSpeed() {
		return scrollSpeed;
	}

	public int handSway() {
		return handSway;
	}

	public boolean controlsHint() {
		return controlsHint;
	}

	public boolean uiSounds() {
		return uiSounds;
	}

	public boolean keyboardSounds() {
		return keyboardSounds;
	}

	public int volume() {
		return volume;
	}

	/** Vazio = os sons do tema em uso. */
	public String soundTheme() {
		return soundTheme;
	}

	public boolean notifyBanner() {
		return notifyBanner;
	}

	public boolean notifySound() {
		return notifySound;
	}

	// Os setters devolvem se algo mudou (o PhoneOS só salva e redesenha nesse caso).

	boolean setTheme(String id) {
		if (id.equals(theme)) {
			return false;
		}
		theme = id;
		return true;
	}

	boolean setAccent(int rgb) {
		int v = rgb == -1 ? -1 : rgb & 0xFFFFFF;
		if (v == accent) {
			return false;
		}
		accent = v;
		return true;
	}

	boolean setHighlight(Highlight h) {
		if (h.id.equals(highlight)) {
			return false;
		}
		highlight = h.id;
		return true;
	}

	boolean setCursorStyle(Cursor c) {
		if (c.id.equals(cursorStyle)) {
			return false;
		}
		cursorStyle = c.id;
		return true;
	}

	boolean setHighlightColor(int rgb) {
		int v = rgb == -1 ? -1 : rgb & 0xFFFFFF;
		if (v == highlightColor) {
			return false;
		}
		highlightColor = v;
		return true;
	}

	boolean setScrollSpeed(int v) {
		v = clamp(v, MIN_SCROLL_SPEED, MAX_SCROLL_SPEED);
		if (v == scrollSpeed) {
			return false;
		}
		scrollSpeed = v;
		return true;
	}

	boolean setHandSway(int v) {
		v = clamp(v, 0, 100);
		if (v == handSway) {
			return false;
		}
		handSway = v;
		return true;
	}

	boolean setControlsHint(boolean v) {
		if (v == controlsHint) {
			return false;
		}
		controlsHint = v;
		return true;
	}

	boolean setUiSounds(boolean v) {
		if (v == uiSounds) {
			return false;
		}
		uiSounds = v;
		return true;
	}

	boolean setKeyboardSounds(boolean v) {
		if (v == keyboardSounds) {
			return false;
		}
		keyboardSounds = v;
		return true;
	}

	boolean setVolume(int v) {
		v = clamp(v, 0, 100);
		if (v == volume) {
			return false;
		}
		volume = v;
		return true;
	}

	boolean setSoundTheme(String id) {
		String v = id == null ? "" : id;
		if (v.equals(soundTheme)) {
			return false;
		}
		soundTheme = v;
		return true;
	}

	public String wallpaper() {
		return wallpaper;
	}

	boolean setWallpaper(String id) {
		String v = id == null || id.isBlank() ? Wallpapers.AUTO : id;
		if (v.equals(wallpaper)) {
			return false;
		}
		wallpaper = v;
		return true;
	}

	public boolean hudIcons() {
		return hudIcons;
	}

	boolean setHudIcons(boolean v) {
		if (v == hudIcons) {
			return false;
		}
		hudIcons = v;
		return true;
	}

	/** A bolinha do tipo ({@code PhoneData.Badges.MESSAGES...}) aparece? */
	public boolean hudShows(int type) {
		return switch (type) {
			case PhoneData.Badges.MESSAGES -> hudMessages;
			case PhoneData.Badges.MISSED -> hudMissed;
			case PhoneData.Badges.LIVE -> hudLive;
			default -> hudFeed;
		};
	}

	boolean setHudShows(int type, boolean v) {
		if (hudShows(type) == v) {
			return false;
		}
		switch (type) {
			case PhoneData.Badges.MESSAGES -> hudMessages = v;
			case PhoneData.Badges.MISSED -> hudMissed = v;
			case PhoneData.Badges.LIVE -> hudLive = v;
			default -> hudFeed = v;
		}
		return true;
	}

	public long callsSeenAt() {
		return callsSeenAt;
	}

	boolean setCallsSeenAt(long v) {
		if (v == callsSeenAt) {
			return false;
		}
		callsSeenAt = v;
		return true;
	}

	public boolean welcomeDone() {
		return welcomeDone;
	}

	public String newsSeen() {
		return newsSeen;
	}

	/** A dica de primeira vez deste app já apareceu. */
	public boolean tipSeen(String appId) {
		return tipsSeen != null && tipsSeen.contains(appId);
	}

	boolean setTipSeen(String appId) {
		if (tipSeen(appId)) {
			return false;
		}
		tipsSeen = tipsSeen == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(tipsSeen);
		tipsSeen.add(appId);
		return true;
	}

	public boolean tourOffered() {
		return tourOffered;
	}

	boolean setTourOffered(boolean v) {
		if (v == tourOffered) {
			return false;
		}
		tourOffered = v;
		return true;
	}

	boolean setNewsSeen(String v) {
		String clean = v == null ? "" : v;
		if (clean.equals(newsSeen)) {
			return false;
		}
		newsSeen = clean;
		return true;
	}

	boolean setWelcomeDone(boolean v) {
		if (v == welcomeDone) {
			return false;
		}
		welcomeDone = v;
		return true;
	}

	public boolean seasonal() {
		return seasonal;
	}

	boolean setSeasonal(boolean v) {
		if (v == seasonal) {
			return false;
		}
		seasonal = v;
		return true;
	}

	/** Os outros jogadores veem o celular na mão deste (Ajustes > Privacidade). */
	public boolean showNumber() {
		return showNumber;
	}

	boolean setShowNumber(boolean v) {
		if (v == showNumber) {
			return false;
		}
		showNumber = v;
		return true;
	}

	public boolean showToOthers() {
		return showToOthers;
	}

	/** Os três níveis de Ajustes > Privacidade (1.7): ninguém vê o celular, só o aparelho (como na 1.3), ou também o que a tela mostra. */
	public static final int VIEW_HIDDEN = 0, VIEW_PHONE = 1, VIEW_ACTIVITY = 2;

	public int othersView() {
		return !showToOthers ? VIEW_HIDDEN : showActivity ? VIEW_ACTIVITY : VIEW_PHONE;
	}

	boolean setOthersView(int v) {
		if (v == othersView() || v < VIEW_HIDDEN || v > VIEW_ACTIVITY) {
			return false;
		}
		showToOthers = v != VIEW_HIDDEN;
		// Escondido não esquece o "o que estou fazendo": continua guardado só se a pessoa o escolheu antes.
		if (v != VIEW_HIDDEN) {
			showActivity = v == VIEW_ACTIVITY;
		}
		return true;
	}

	/** "O que faço" escolhido (guardado mesmo com o nível Escondido). */
	boolean showActivity() {
		return showActivity;
	}

	void setShowActivity(boolean v) {
		showActivity = v;
	}

	boolean setShowToOthers(boolean v) {
		if (v == showToOthers) {
			return false;
		}
		showToOthers = v;
		return true;
	}

	boolean setNotifyBanner(boolean v) {
		if (v == notifyBanner) {
			return false;
		}
		notifyBanner = v;
		return true;
	}

	boolean setNotifySound(boolean v) {
		if (v == notifySound) {
			return false;
		}
		notifySound = v;
		return true;
	}

	public boolean voicePublic() {
		return voicePublic;
	}

	boolean setVoicePublic(boolean v) {
		if (v == voicePublic) {
			return false;
		}
		voicePublic = v;
		return true;
	}

	public int mediaVolume() {
		return mediaVolume;
	}

	boolean setMediaVolume(int v) {
		v = clamp(v, 0, 100);
		if (v == mediaVolume) {
			return false;
		}
		mediaVolume = v;
		return true;
	}

	public boolean sideCard() {
		return sideCard;
	}

	boolean setSideCard(boolean v) {
		if (v == sideCard) {
			return false;
		}
		sideCard = v;
		return true;
	}

	public boolean musicShuffle() {
		return musicShuffle;
	}

	boolean setMusicShuffle(boolean v) {
		if (v == musicShuffle) {
			return false;
		}
		musicShuffle = v;
		return true;
	}

	public int musicRepeat() {
		return musicRepeat;
	}

	boolean setMusicRepeat(int v) {
		v = clamp(v, 0, 2);
		if (v == musicRepeat) {
			return false;
		}
		musicRepeat = v;
		return true;
	}

	public int voiceSpeed() {
		return voiceSpeed;
	}

	boolean setVoiceSpeed(int index) {
		int v = clamp(index, 0, VOICE_SPEEDS.length - 1);
		if (v == voiceSpeed) {
			return false;
		}
		voiceSpeed = v;
		return true;
	}

	/** Um toque como gravado: vazio, um id simples de tema ou {@code file:<nome válido>}; o resto vira vazio (o do tema de sons). */
	static String cleanTone(String tone) {
		if (tone == null) {
			return "";
		}
		tone = tone.trim();
		if (tone.startsWith(LocalTones.PREFIX)) {
			return LocalTones.validName(tone.substring(LocalTones.PREFIX.length())) ? tone : "";
		}
		return tone.matches("[a-z0-9_]{1,24}") ? tone : "";
	}

	public int soundMode() {
		return soundMode;
	}

	boolean setSoundMode(int mode) {
		int v = clamp(mode, MODE_SOUND, MODE_SILENT);
		if (v == soundMode) {
			return false;
		}
		soundMode = v;
		return true;
	}

	public String ringtone() {
		return ringtone;
	}

	boolean setRingtone(String tone) {
		String v = cleanTone(tone);
		if (v.equals(ringtone)) {
			return false;
		}
		ringtone = v;
		return true;
	}

	public String messageTone() {
		return messageTone;
	}

	boolean setMessageTone(String tone) {
		String v = cleanTone(tone);
		if (v.equals(messageTone)) {
			return false;
		}
		messageTone = v;
		return true;
	}

	/** O toque escolhido para um contato neste servidor, ou vazio (o toque padrão). */
	public String contactTone(String place, String number) {
		String t = contactTones.get(place + "|" + number);
		return t == null ? "" : t;
	}

	/** Todos os toques por contato (cópia; para ler do arquivo). */
	public java.util.Map<String, String> contactTones() {
		return new java.util.LinkedHashMap<>(contactTones);
	}

	boolean setContactTone(String place, String number, String tone) {
		if (place == null || place.isEmpty() || number == null || number.isEmpty()) {
			return false;
		}
		String key = place + "|" + number, v = cleanTone(tone);
		if (v.equals(contactTone(place, number))) {
			return false;
		}
		contactTones.remove(key);
		if (!v.isEmpty()) {
			while (contactTones.size() >= MAX_CONTACT_TONES) {
				contactTones.remove(contactTones.keySet().iterator().next());
			}
			contactTones.put(key, v);
		}
		return true;
	}

	boolean setContactTones(java.util.Map<String, String> tones) {
		contactTones = new java.util.LinkedHashMap<>(tones == null ? java.util.Map.of() : tones);
		normalize();
		return true;
	}

	public boolean localCopies() {
		return localCopies;
	}

	boolean setLocalCopies(boolean v) {
		if (v == localCopies) {
			return false;
		}
		localCopies = v;
		return true;
	}

	public int localPhotosMb() {
		return localPhotosMb;
	}

	boolean setLocalPhotosMb(int mb) {
		int v = clamp(mb, 50, 20_000);
		if (v == localPhotosMb) {
			return false;
		}
		localPhotosMb = v;
		return true;
	}

	public boolean cameraGrid() {
		return cameraGrid;
	}

	boolean setCameraGrid(boolean v) {
		if (v == cameraGrid) {
			return false;
		}
		cameraGrid = v;
		return true;
	}

	/** Segundos do temporizador da Câmera (0 = desligado). */
	public int cameraTimer() {
		return cameraTimer;
	}

	boolean setCameraTimer(int seconds) {
		if (seconds == cameraTimer || java.util.Arrays.stream(CAMERA_TIMERS).noneMatch(t -> t == seconds)) {
			return false;
		}
		cameraTimer = seconds;
		return true;
	}

	/** O modo da câmera da última videochamada ({@code CALL_MODE_*}). */
	public int callCameraMode() {
		return callCameraMode;
	}

	boolean setCallCameraMode(int mode) {
		if (mode == callCameraMode || mode < CALL_MODE_BACK || mode > CALL_MODE_REAL) {
			return false;
		}
		callCameraMode = mode;
		return true;
	}
}
