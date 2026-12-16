package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Assistente de boas-vindas (1.5): na primeira vez que o jogador puxa o celular, umas telas curtas para escolher o estilo, o papel de
 * parede, ver ou trocar a tecla e aprender os dois jeitos de usar (na mão e expandido). Cobre a tela inteira como a da ligação, por cima
 * do app aberto. "Pular" a qualquer momento; terminado ou pulado, não volta (Ajustes > "Rever introdução" o abre de novo).
 * <p>
 * Chaves das áreas: {@code welcome:next|back|skip}, {@code welcome:theme:<id>}, {@code welcome:wallpaper:<id>},
 * {@code welcome:shortcut:change|cancel}.
 */
final class WelcomeScreen extends AppContent {
	enum Page { HELLO, THEME, WALLPAPER, SHORTCUT, CONTROLS }

	/**
	 * As Novidades da 1.8 (no mesmo lugar e com os mesmos botões do assistente): uma vez para quem atualizou, revistas pelo app Sobre.
	 */
	enum NewsPage {
		VIDEOCALL("videocall"), SELFIE("selfie"), MUSIC_CARD("music_card"), FEED("feed"), MORE("more");

		final String key;

		NewsPage(String key) {
			this.key = key;
		}
	}

	private static final Color BG_TOP = new Color(0xF6F7FB), BG_BOTTOM = new Color(0xE9ECF4);
	private static final float PAD = 10f;

	private Page page = Page.HELLO;
	/** Mostrando as Novidades (e não o assistente), e em qual página. */
	private boolean news;
	private int newsIndex;
	private List<NewsPage> newsPages = List.of();
	/** Mostrando o tour (1.8.1: um capítulo por app, com o que fica escondido), e em qual capítulo. */
	private boolean tour;
	private int tourIndex;
	private List<String> chapters = List.of();

	Page page() {
		return page;
	}

	/** Volta à primeira tela (ao abrir de novo). */
	void reset() {
		page = Page.HELLO;
		news = false;
		tour = false;
	}

	/** Os capítulos do tour: a tela inicial e os apps com dica que existem neste servidor (o scroll.in só com ele). */
	static List<String> tourChapters(PhoneOS os) {
		List<String> out = new ArrayList<>();
		out.add("home");
		for (String app : TipCard.APPS) {
			if (os.allApps().stream().anyMatch(a -> a.id().equals(app))) {
				out.add(app);
			}
		}
		return out;
	}

	/** Abre o tour no capítulo dado. */
	void startTour(PhoneOS os, int chapter) {
		tour = true;
		chapters = tourChapters(os);
		tourIndex = Math.max(0, Math.min(chapter, chapters.size() - 1));
	}

	boolean showingTour() {
		return tour;
	}

	/** O capítulo à vista (o id do app, ou "home"); só com {@link #showingTour()}. */
	String tourChapter() {
		return chapters.get(tourIndex);
	}

	List<String> tourChapters() {
		return chapters;
	}

	/** Abre as Novidades na primeira página. */
	void startNews(PhoneOS os) {
		news = true;
		newsIndex = 0;
		newsPages = List.of(NewsPage.values());
	}

	boolean showingNews() {
		return news;
	}

	/** A página das Novidades à vista (só com {@link #showingNews()}). */
	NewsPage newsPage() {
		return newsPages.get(newsIndex);
	}

	List<NewsPage> newsPages() {
		return newsPages;
	}

	/** Só para os testes: as páginas das Novidades (a dos jogos sem o app instalado, para a captura). */
	void useNewsPages(List<NewsPage> pages) {
		newsPages = List.copyOf(pages);
		newsIndex = 0;
	}

	@Override
	String firstFocus() {
		return "welcome:next";
	}

	/** Voltar (botão direito, Esc): a tela anterior; na primeira, fica (para sair há o "Pular"). */
	@Override
	boolean back(PhoneOS os) {
		if (os.shortcutKeys().capturing()) {
			os.shortcutKeys().cancelCapture();
			return true;
		}
		if (news) {
			newsIndex = Math.max(0, newsIndex - 1);
			return true;
		}
		if (tour) {
			tourIndex = Math.max(0, tourIndex - 1);
			return true;
		}
		if (page.ordinal() > 0) {
			page = Page.values()[page.ordinal() - 1];
		}
		return true;
	}

	private void go(PhoneOS os, int delta) {
		os.shortcutKeys().cancelCapture();
		if (news) {
			int next = newsIndex + delta;
			if (next >= newsPages.size()) {
				os.finishWelcome();
				return;
			}
			newsIndex = Math.max(0, next);
			return;
		}
		if (tour) {
			int next = tourIndex + delta;
			if (next >= chapters.size()) {
				os.finishWelcome();
				return;
			}
			tourIndex = Math.max(0, next);
			return;
		}
		int next = page.ordinal() + delta;
		if (next >= Page.values().length) {
			os.finishWelcome();
			return;
		}
		page = Page.values()[Math.max(0, next)];
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		g.setPaint(new GradientPaint(0, y, BG_TOP, 0, y + h, BG_BOTTOM));
		g.fill(new Rectangle2D.Float(x, y, w, h));
		float top = y + os.welcomeTopInset(), bottom = y + h - os.welcomeBottomInset();
		float rx = x + PAD, rw = w - 2 * PAD;
		if (news) {
			drawNews(g, os, x, w, top, bottom, rx, rw, accent);
			return;
		}
		if (tour) {
			drawTour(g, os, x, w, top, bottom, rx, rw, accent);
			return;
		}

		// Pontos de progresso e "Pular" no alto.
		int n = Page.values().length;
		float dotsW = n * 9f;
		for (int i = 0; i < n; i++) {
			float cx = x + (w - dotsW) / 2f + i * 9f + 4.5f;
			boolean on = i == page.ordinal();
			g.setColor(on ? accent : new Color(0xC3C7D2));
			float r = on ? 3f : 2.2f;
			g.fill(new Ellipse2D.Float(cx - r, top + 12 - r, 2 * r, 2 * r));
		}
		if (page != Page.CONTROLS) {
			g.setFont(Ui.font(Font.BOLD, 8f));
			String skip = Lang.t("handyphone.welcome.skip");
			float sw = Ui.textWidth(g, skip) + 12;
			boolean down = hit("welcome:skip", rx + rw - sw, top + 3, sw, 18, PhoneSound.BUTTON, os::finishWelcome);
			g.setColor(down ? INK : MUTED);
			Ui.text(g, skip, rx + rw - sw + 6, top + 15);
		}

		float cy = top + 32;
		switch (page) {
			case HELLO -> drawHello(g, os, rx, cy, rw, bottom, accent);
			case THEME -> drawTheme(g, os, rx, cy, rw, accent);
			case WALLPAPER -> drawWallpaper(g, os, rx, cy, rw, accent);
			case SHORTCUT -> drawShortcut(g, os, rx, cy, rw, accent);
			case CONTROLS -> drawControls(g, os, rx, cy, rw, accent);
		}

		// Botões do pé: Voltar (menos na primeira) e Próximo / Começar / Concluir.
		float bh = 24f, by = bottom - bh - 8;
		String nextLabel = Lang.t(switch (page) {
			case HELLO -> "handyphone.welcome.start";
			case CONTROLS -> "handyphone.welcome.finish";
			default -> "handyphone.welcome.next";
		});
		if (page == Page.HELLO) {
			button(g, "welcome:next", nextLabel, rx, by, rw, bh, accent, () -> go(os, 1));
		} else {
			float bw = (rw - 6) / 2f;
			button(g, "welcome:back", Lang.t("handyphone.welcome.back"), rx, by, bw, bh, new Color(0x9096A3), () -> go(os, -1));
			button(g, "welcome:next", nextLabel, rx + bw + 6, by, bw, bh, accent, () -> go(os, 1));
		}
	}

	/** Uma página das Novidades: pontos, "Pular", o selo "Novidades da 1.8", título, texto, a figura e os botões do pé. */
	private void drawNews(Graphics2D g, PhoneOS os, float x, float w, float top, float bottom, float rx, float rw, Color accent) {
		int n = newsPages.size();
		float dotsW = n * 9f;
		for (int i = 0; i < n; i++) {
			float cx = x + (w - dotsW) / 2f + i * 9f + 4.5f;
			boolean on = i == newsIndex;
			g.setColor(on ? accent : new Color(0xC3C7D2));
			float r = on ? 3f : 2.2f;
			g.fill(new Ellipse2D.Float(cx - r, top + 12 - r, 2 * r, 2 * r));
		}
		boolean last = newsIndex == n - 1;
		if (!last) {
			g.setFont(Ui.font(Font.BOLD, 8f));
			String skip = Lang.t("handyphone.welcome.skip");
			float sw = Ui.textWidth(g, skip) + 12;
			boolean down = hit("welcome:skip", rx + rw - sw, top + 3, sw, 18, PhoneSound.BUTTON, os::finishWelcome);
			g.setColor(down ? INK : MUTED);
			Ui.text(g, skip, rx + rw - sw + 6, top + 15);
		}
		NewsPage p = newsPage();
		float cy = top + 30;
		g.setColor(accent);
		g.setFont(Ui.font(Font.BOLD, 8f));
		Ui.text(g, fit(g, Lang.t("handyphone.news.title"), rw), rx, cy + 8);
		float ry = title(g, Lang.t("handyphone.news." + p.key + ".title"), Lang.t("handyphone.news." + p.key + ".body"), rx, cy + 12, rw);
		float bh = 24f, by = bottom - bh - 8;
		float artH = Math.min(150f, by - 8 - ry);
		if (artH > 30) {
			NewsArt.draw(g, p, rx, ry + Math.max(0, (by - 8 - ry - artH) / 2f), rw, artH, accent);
		}
		String nextLabel = Lang.t(last ? "handyphone.welcome.finish" : "handyphone.welcome.next");
		if (newsIndex == 0) {
			button(g, "welcome:next", nextLabel, rx, by, rw, bh, accent, () -> go(os, 1));
		} else {
			float bw = (rw - 6) / 2f;
			button(g, "welcome:back", Lang.t("handyphone.welcome.back"), rx, by, bw, bh, new Color(0x9096A3), () -> go(os, -1));
			button(g, "welcome:next", nextLabel, rx + bw + 6, by, bw, bh, accent, () -> go(os, 1));
		}
	}

	/** Um capítulo do tour: pontos, "Pular", o selo "Conhecer o celular", o ícone do app grande, o nome e os itens da dica. */
	private void drawTour(Graphics2D g, PhoneOS os, float x, float w, float top, float bottom, float rx, float rw, Color accent) {
		int n = chapters.size();
		float gap = Math.min(9f, (rw - 60) / Math.max(1, n));
		float dotsW = n * gap;
		for (int i = 0; i < n; i++) {
			float cx = x + (w - dotsW) / 2f + i * gap + gap / 2f;
			boolean on = i == tourIndex;
			g.setColor(on ? accent : new Color(0xC3C7D2));
			float r = on ? 3f : 2.2f;
			g.fill(new Ellipse2D.Float(cx - r, top + 12 - r, 2 * r, 2 * r));
		}
		boolean last = tourIndex == n - 1;
		if (!last) {
			g.setFont(Ui.font(Font.BOLD, 8f));
			String skip = Lang.t("handyphone.welcome.skip");
			float sw = Ui.textWidth(g, skip) + 12;
			boolean down = hit("welcome:skip", rx + rw - sw, top + 3, sw, 18, PhoneSound.BUTTON, os::finishWelcome);
			g.setColor(down ? INK : MUTED);
			Ui.text(g, skip, rx + rw - sw + 6, top + 15);
		}
		String chapter = tourChapter();
		float cy = top + 30;
		g.setColor(accent);
		g.setFont(Ui.font(Font.BOLD, 8f));
		Ui.text(g, fit(g, Lang.t("handyphone.tour.title"), rw), rx, cy + 8);

		// O ícone grande do app (a tela inicial usa o do Clima: tocar no relógio o abre).
		float icon = 60f, iy = cy + 22;
		PhoneOS.App app = PhoneOS.appInfo(chapter.equals("home") ? "weather" : chapter);
		if (app != null) {
			TipCard.appIcon(g, app.id(), app.c1(), app.c2(), rx + (rw - icon) / 2f, iy, icon);
		}
		float ty = iy + icon + 22;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 14f));
		String name = chapter.equals("home") ? Lang.t("handyphone.tour.home") : app != null ? app.name() : chapter;
		Ui.centered(g, fit(g, name, rw), rx + rw / 2f, ty);
		ty += 16;
		g.setFont(Ui.font(Font.PLAIN, 10f));
		for (String item : TipCard.items(chapter)) {
			List<String> lines = wrap(g, item, rw - 14);
			g.setColor(accent);
			g.fill(new Ellipse2D.Float(rx + 1, ty + 5f, 5f, 5f));
			g.setColor(INK);
			for (String line : lines) {
				Ui.text(g, line, rx + 12, ty + 10);
				ty += 13.6f;
			}
			ty += 8;
		}
		float bh = 24f, by = bottom - bh - 8;
		String nextLabel = Lang.t(last ? "handyphone.welcome.finish" : "handyphone.welcome.next");
		if (tourIndex == 0) {
			button(g, "welcome:next", nextLabel, rx, by, rw, bh, accent, () -> go(os, 1));
		} else {
			float bw = (rw - 6) / 2f;
			button(g, "welcome:back", Lang.t("handyphone.welcome.back"), rx, by, bw, bh, new Color(0x9096A3), () -> go(os, -1));
			button(g, "welcome:next", nextLabel, rx + bw + 6, by, bw, bh, accent, () -> go(os, 1));
		}
	}

	private static float title(Graphics2D g, String title, String subtitle, float rx, float y, float rw) {
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 13f));
		Ui.text(g, fit(g, title, rw), rx, y + 12);
		float yy = y + 22;
		if (subtitle != null) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8f));
			for (String line : wrap(g, subtitle, rw)) {
				Ui.text(g, line, rx, yy + 8);
				yy += 11;
			}
		}
		return yy + 8;
	}

	/** Quebra simples por palavras (os textos daqui são curtos). */
	private static List<String> wrap(Graphics2D g, String text, float width) {
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String test = line.isEmpty() ? word : line + " " + word;
			if (Ui.textWidth(g, test) > width && !line.isEmpty()) {
				lines.add(line.toString());
				line.setLength(0);
				line.append(word);
			} else {
				line.setLength(0);
				line.append(test);
			}
		}
		if (!line.isEmpty()) {
			lines.add(line.toString());
		}
		return lines;
	}

	// ------------------------------------------------------------------ telas

	private void drawHello(Graphics2D g, PhoneOS os, float rx, float y, float rw, float bottom, Color accent) {
		// Um celular de blocos com um balão laranja, como o ícone do mod.
		float cx = rx + rw / 2f, py = y + 28, pw = 52, ph = 84;
		g.setColor(new Color(0x26305E));
		g.fill(new RoundRectangle2D.Float(cx - pw / 2f, py, pw, ph, 12, 12));
		g.setPaint(new GradientPaint(0, py + 8, accent.brighter(), 0, py + ph - 14, accent));
		g.fill(new RoundRectangle2D.Float(cx - pw / 2f + 5, py + 9, pw - 10, ph - 24, 5, 5));
		g.setColor(new Color(0xF3E6CC));
		g.fill(new RoundRectangle2D.Float(cx - 7, py + ph - 11, 14, 4, 4, 4));
		Color orange = new Color(0xFF7A1A);
		g.setColor(orange);
		g.fill(new RoundRectangle2D.Float(cx + 6, py - 14, 38, 24, 10, 10));
		GeneralPath tail = new GeneralPath();
		tail.moveTo(cx + 12, py + 8);
		tail.lineTo(cx + 8, py + 16);
		tail.lineTo(cx + 20, py + 9);
		tail.closePath();
		g.fill(tail);
		g.setColor(Color.WHITE);
		for (int i = 0; i < 3; i++) {
			g.fill(new Ellipse2D.Float(cx + 14 + i * 8, py - 5, 5, 5));
		}
		float ty = py + ph + 22;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 13f));
		for (String line : wrap(g, Lang.t("handyphone.welcome.hello.title"), rw - 6)) {
			Ui.centered(g, line, cx, ty);
			ty += 16;
		}
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 8.4f));
		float ly = ty + 2;
		for (String line : wrap(g, Lang.t("handyphone.welcome.hello.text"), rw - 10)) {
			Ui.centered(g, line, cx, ly);
			ly += 12;
		}
	}

	private void drawTheme(Graphics2D g, PhoneOS os, float rx, float y, float rw, Color accent) {
		float ry = title(g, Lang.t("handyphone.welcome.theme.title"), Lang.t("handyphone.welcome.theme.text"), rx, y, rw);
		float ch = 34f;
		for (Theme theme : os.themes) {
			boolean selected = theme == os.theme;
			boolean down = hit("welcome:theme:" + theme.id(), rx, ry, rw, ch, PhoneSound.SELECT, () -> os.setTheme(theme.id()));
			card(g, rx, ry, rw, ch, down, selected ? accent : null);
			// Amostra: a cor do tema numa bolinha.
			g.setColor(theme.accent());
			g.fill(new Ellipse2D.Float(rx + 8, ry + ch / 2f - 6, 12, 12));
			g.setColor(INK);
			g.setFont(Ui.font(Font.BOLD, 9.4f));
			Ui.text(g, theme.name(), rx + 27, ry + 14);
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.2f));
			Ui.text(g, fit(g, theme.description(), rw - 50), rx + 27, ry + 25);
			radio(g, rx + rw - 13, ry + ch / 2f, selected, accent);
			ry += ch + 4;
		}
	}

	private void drawWallpaper(Graphics2D g, PhoneOS os, float rx, float y, float rw, Color accent) {
		float ry = title(g, Lang.t("handyphone.welcome.wallpaper.title"), Lang.t("handyphone.welcome.wallpaper.text"), rx, y, rw);
		List<String> options = new ArrayList<>();
		options.add(Wallpapers.THEME);
		if (os.seasonalActive()) {
			options.add(Wallpapers.CHRISTMAS);
		}
		options.add(Wallpapers.HILLS);
		options.add(Wallpapers.BLOCKS);
		options.add(Wallpapers.PLAIN);
		String chosen = os.wallpaperChoice();
		if (chosen.isEmpty()) {
			chosen = Wallpapers.THEME;
		}
		float gap = 5f, tw = (rw - 2 * gap) / 3f, picH = Math.round((tw - 8f) * 1.45f), th = picH + 17f;
		for (int i = 0; i < options.size(); i++) {
			String id = options.get(i);
			float tx = rx + (i % 3) * (tw + gap), ty = ry + (i / 3) * (th + gap);
			boolean selected = id.equals(chosen);
			boolean down = hit("welcome:wallpaper:" + id, tx, ty, tw, th, PhoneSound.SELECT, () -> os.welcomeWallpaper(id));
			card(g, tx, ty, tw, th, down, selected ? accent : null);
			RoundRectangle2D pic = new RoundRectangle2D.Float(tx + 4, ty + 4, tw - 8, picH, 6, 6);
			java.awt.Shape clip = g.getClip();
			g.clip(pic);
			g.drawImage(SettingsApp.thumb(os, id, tw - 8, picH), Math.round(tx + 4), Math.round(ty + 4), Math.round(tw - 8), Math.round(picH), null);
			g.setClip(clip);
			g.setColor(selected ? accent : INK);
			g.setFont(Ui.font(Font.BOLD, 7.8f));
			Ui.centered(g, fit(g, Lang.t("handyphone.settings.wallpaper." + id), tw - 6), tx + tw / 2f, ty + th - 5);
		}
		ry += ((options.size() + 2) / 3) * (th + gap);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		for (String line : wrap(g, Lang.t("handyphone.welcome.wallpaper.later"), rw)) {
			Ui.text(g, line, rx + 2, ry + 8);
			ry += 10;
		}
	}

	private void drawShortcut(Graphics2D g, PhoneOS os, float rx, float y, float rw, Color accent) {
		ShortcutKeys keys = os.shortcutKeys();
		boolean listening = keys.capturing();
		float ry = title(g, Lang.t("handyphone.welcome.shortcut.title"), Lang.t("handyphone.welcome.shortcut.text"), rx, y, rw) + 6;
		g.setFont(Ui.font(Font.BOLD, 16f));
		String name = listening ? "…" : os.useKeyName();
		float kw = Math.max(46f, Math.min(rw - 20, Ui.textWidth(g, name) + 26f)), kh = 42f, kx = rx + (rw - kw) / 2f;
		g.setColor(new Color(0xD9DCE5));
		g.fill(new RoundRectangle2D.Float(kx, ry + 3, kw, kh, 10, 10));
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(kx, ry, kw, kh - 1, 10, 10));
		g.setStroke(new BasicStroke(listening ? 1.4f : 0.8f));
		g.setColor(listening ? accent : LINE);
		g.draw(new RoundRectangle2D.Float(kx, ry, kw, kh - 1, 10, 10));
		g.setColor(INK);
		Ui.centered(g, fit(g, name, kw - 10), rx + rw / 2f, ry + kh / 2f + 5f);
		ry += kh + 16;
		g.setFont(Ui.font(Font.PLAIN, 7.6f));
		if (listening) {
			g.setColor(accent);
			Ui.centered(g, fit(g, Lang.t("handyphone.settings.shortcut.listening"), rw), rx + rw / 2f, ry);
			ry += 10;
			g.setColor(MUTED);
			Ui.centered(g, fit(g, Lang.t("handyphone.settings.shortcut.cancel_hint"), rw), rx + rw / 2f, ry);
		} else {
			String conflict = keys.conflict();
			if (!conflict.isEmpty()) {
				g.setColor(new Color(0xC2410C));
				Ui.centered(g, fit(g, Lang.t("handyphone.settings.shortcut.conflict", conflict), rw), rx + rw / 2f, ry);
			}
		}
		ry += 12;
		if (listening) {
			button(g, "welcome:shortcut:cancel", Lang.t("handyphone.settings.shortcut.cancel"), rx, ry, rw, 22, new Color(0x7A7D88), keys::cancelCapture);
		} else {
			button(g, "welcome:shortcut:change", Lang.t("handyphone.settings.shortcut.change"), rx, ry, rw, 22, new Color(0x5B6170), keys::startCapture);
		}
		ry += 30;
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		for (String line : wrap(g, Lang.t("handyphone.welcome.shortcut.later"), rw)) {
			Ui.text(g, line, rx + 2, ry + 8);
			ry += 10;
		}
	}

	private void drawControls(Graphics2D g, PhoneOS os, float rx, float y, float rw, Color accent) {
		float ry = title(g, Lang.t("handyphone.welcome.controls.title"), null, rx, y, rw);
		ry = controlsCard(g, rx, ry, rw, accent, false, Lang.t("handyphone.welcome.controls.hand"),
			Lang.t("handyphone.welcome.controls.hand.sub"), new String[][] {
			{"wheel", Lang.t("handyphone.welcome.controls.hand.wheel")},
			{"left", Lang.t("handyphone.welcome.controls.hand.left")},
			{"right", Lang.t("handyphone.welcome.controls.hand.right")},
			{"middle", Lang.t("handyphone.welcome.controls.hand.middle")}});
		ry += 6;
		controlsCard(g, rx, ry, rw, accent, true, Lang.t("handyphone.welcome.controls.expanded"),
			Lang.t("handyphone.welcome.controls.expanded.sub"), new String[][] {
			{"left", Lang.t("handyphone.welcome.controls.expanded.left")},
			{"wheel", Lang.t("handyphone.welcome.controls.expanded.wheel")},
			{"middle", Lang.t("handyphone.welcome.controls.expanded.middle", os.useKeyName())}});
	}

	/** Cartão com um título e linhas "mouse com o botão marcado + o que faz". */
	private static float controlsCard(Graphics2D g, float rx, float ry, float rw, Color accent, boolean expanded, String title, String subtitle, String[][] rows) {
		float rowH = 16f, head = 31f, h = head + rows.length * rowH + 4;
		card(g, rx, ry, rw, h, false, null);
		// Selo: celular pequeno na mão (de lado) ou grande no meio.
		g.setColor(accent);
		if (expanded) {
			g.fill(new RoundRectangle2D.Float(rx + 8, ry + 5, 9, 13, 3, 3));
		} else {
			g.fill(new RoundRectangle2D.Float(rx + 10, ry + 9, 6, 9, 2, 2));
		}
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 9f));
		Ui.text(g, fit(g, title, rw - 30), rx + 24, ry + 14);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		Ui.text(g, fit(g, subtitle, rw - 30), rx + 24, ry + 24);
		float y = ry + head;
		for (String[] row : rows) {
			mouse(g, rx + 14, y + rowH / 2f, row[0], accent);
			g.setColor(INK);
			g.setFont(Ui.font(Font.PLAIN, 7.8f));
			Ui.text(g, fit(g, row[1], rw - 34), rx + 26, y + rowH / 2f + 3);
			y += rowH;
		}
		return ry + h;
	}

	/** Mouse pequeno com a parte usada marcada: botão esquerdo, direito, do meio ou a roda (setas). */
	private static void mouse(Graphics2D g, float cx, float cy, String part, Color accent) {
		float w = 9f, h = 13f, x = cx - w / 2f, y = cy - h / 2f;
		RoundRectangle2D body = new RoundRectangle2D.Float(x, y, w, h, 8, 8);
		java.awt.Shape clip = g.getClip();
		g.clip(body);
		g.setColor(accent);
		switch (part) {
			case "left" -> g.fill(new Rectangle2D.Float(x, y, w / 2f, h * 0.42f));
			case "right" -> g.fill(new Rectangle2D.Float(cx, y, w / 2f, h * 0.42f));
			default -> {
			}
		}
		g.setClip(clip);
		g.setStroke(new BasicStroke(0.9f));
		g.setColor(new Color(0x4A4F5C));
		g.draw(body);
		g.draw(new Line2D.Float(x, y + h * 0.42f, x + w, y + h * 0.42f));
		g.draw(new Line2D.Float(cx, y, cx, y + h * 0.42f));
		boolean wheel = part.equals("wheel") || part.equals("middle");
		g.setColor(wheel ? accent : new Color(0x4A4F5C));
		g.fill(new RoundRectangle2D.Float(cx - 1.1f, y + 1.6f, 2.2f, 3.6f, 2, 2));
		if (part.equals("wheel")) {
			g.setStroke(new BasicStroke(0.8f));
			g.draw(new Line2D.Float(cx + 6, cy - 3, cx + 6, cy + 3));
			g.draw(new Line2D.Float(cx + 4.6f, cy - 1.6f, cx + 6, cy - 3));
			g.draw(new Line2D.Float(cx + 7.4f, cy - 1.6f, cx + 6, cy - 3));
			g.draw(new Line2D.Float(cx + 4.6f, cy + 1.6f, cx + 6, cy + 3));
			g.draw(new Line2D.Float(cx + 7.4f, cy + 1.6f, cx + 6, cy + 3));
		}
	}

	// ------------------------------------------------------------------ peças (como as dos Ajustes)

	private static void card(Graphics2D g, float x, float y, float w, float h, boolean down, Color outline) {
		RoundRectangle2D row = new RoundRectangle2D.Float(x, y, w, h, 8, 8);
		g.setColor(down ? PRESSED : Color.WHITE);
		g.fill(row);
		g.setStroke(new BasicStroke(outline != null ? 1.4f : 0.7f));
		g.setColor(outline != null ? outline : LINE);
		g.draw(row);
	}

	private static void radio(Graphics2D g, float cx, float cy, boolean selected, Color accent) {
		g.setStroke(new BasicStroke(1.2f));
		g.setColor(selected ? accent : new Color(0xA9ABB5));
		g.draw(new Ellipse2D.Float(cx - 5.5f, cy - 5.5f, 11, 11));
		if (selected) {
			g.fill(new Ellipse2D.Float(cx - 3f, cy - 3f, 6, 6));
		}
	}
}
