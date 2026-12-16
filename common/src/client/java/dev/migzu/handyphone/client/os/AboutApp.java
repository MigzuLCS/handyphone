package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.GeneralPath;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import javax.imageio.ImageIO;

/**
 * App Sobre: o ícone do mod, o nome, a versão, os créditos, os links das páginas do mod (Modrinth e CurseForge) e a linha que abre a
 * página Apoiadores ({@link SupportersPage}; fica aqui e não na tela inicial para não atrapalhar a navegação, decisão do Migzu em 2026-11-26).
 */
final class AboutApp extends AppContent {
	private static final float MARGIN = 10f, ICON = 58f, ROW_H = 22f;
	private static final String MODRINTH = "https://modrinth.com/mod/handyphone";
	private static final String CURSEFORGE = "https://www.curseforge.com/minecraft/mc-mods/handyphone";
	private static BufferedImage icon;
	private static boolean iconTried;
	private static final float HEADER_H = 22f;
	private final SupportersPage supporters = new SupportersPage();
	private boolean onSupporters;
	/** A página "Conhecer o celular" (1.8.1): a lista de capítulos do tour. */
	private boolean onTour;
	private float tourScroll, tourMaxScroll;
	/** Rolagem da página principal (no Clássico ela não cabe inteira). */
	private float mainScroll, mainMaxScroll;

	boolean onTour() {
		return onTour;
	}

	/** A página Apoiadores está aberta (para os testes). */
	boolean onSupporters() {
		return onSupporters;
	}

	SupportersPage supporters() {
		return supporters;
	}

	@Override
	void opened(PhoneOS os) {
		onSupporters = false;
		onTour = false;
		mainScroll = 0;
	}

	@Override
	boolean back(PhoneOS os) {
		if (onSupporters) {
			onSupporters = false;
			return true;
		}
		if (onTour) {
			onTour = false;
			return true;
		}
		return false;
	}

	@Override
	void scroll(PhoneOS os, float amount) {
		if (onSupporters) {
			supporters.scroll(os, amount);
		} else if (onTour) {
			float next = Math.max(0, Math.min(tourScroll - amount * SCROLL_STEP, tourMaxScroll));
			if (Math.abs(next - tourScroll) > 0.01f) {
				tourScroll = next;
				os.playScrollTick();
			}
		} else {
			float next = Math.max(0, Math.min(mainScroll - amount * SCROLL_STEP, mainMaxScroll));
			if (Math.abs(next - mainScroll) > 0.01f) {
				mainScroll = next;
				os.playScrollTick();
			}
		}
	}

	@Override
	String firstFocus() {
		return onSupporters ? supporters.firstFocus() : onTour ? "tour:all" : null;
	}

	private static BufferedImage icon() {
		if (!iconTried) {
			iconTried = true;
			try (InputStream in = AboutApp.class.getResourceAsStream("/assets/handyphone/icon.png")) {
				icon = in == null ? null : ImageIO.read(in);
			} catch (Exception e) {
				icon = null;
			}
		}
		return icon;
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		if (onSupporters) {
			header(g, os, x + MARGIN, y, w - 2 * MARGIN, Lang.t("handyphone.app.supporters"));
			java.awt.Shape oldClip = g.getClip();
			g.clip(new java.awt.geom.Rectangle2D.Float(x, y + HEADER_H, w, h - HEADER_H));
			supporters.draw(g, this, os, x, y + HEADER_H, w, h - HEADER_H, accent);
			g.setClip(oldClip);
			return;
		}
		if (onTour) {
			header(g, os, x + MARGIN, y, w - 2 * MARGIN, Lang.t("handyphone.tour.title"));
			java.awt.Shape oldClip = g.getClip();
			g.clip(new java.awt.geom.Rectangle2D.Float(x, y + HEADER_H, w, h - HEADER_H));
			drawTourList(g, os, x + MARGIN, y + HEADER_H + 8 - tourScroll, w - 2 * MARGIN, y + h, accent);
			g.setClip(oldClip);
			return;
		}
		float bottom = y + h;
		y -= mainScroll;
		float cx = x + w / 2f, ry = y + 22f;
		BufferedImage img = icon();
		if (img != null) {
			Object old = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			java.awt.Shape oldClip = g.getClip();
			g.clip(new RoundRectangle2D.Float(Math.round(cx - ICON / 2f), Math.round(ry), Math.round(ICON), Math.round(ICON), 16, 16));
			g.drawImage(img, Math.round(cx - ICON / 2f), Math.round(ry), Math.round(ICON), Math.round(ICON), null);
			g.setClip(oldClip);
			if (old != null) {
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, old);
			}
		}
		ry += ICON + 18f;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 12.5f));
		Ui.centered(g, "Migzu's HandyPhone", cx, ry);
		ry += 12f;
		if (!os.modVersion().isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8f));
			Ui.centered(g, Lang.t("handyphone.settings.about.version", os.modVersion()), cx, ry);
			ry += 6f;
		}

		// Créditos num cartão, uma linha cada; as duas últimas são os links das páginas do mod (abrem no navegador).
		float rx = x + MARGIN, rw = w - 2 * MARGIN, top = ry + 12f;
		String[][] rows = {
			{null, Lang.t("handyphone.settings.about.author")},
			{null, Lang.t("handyphone.settings.about.font")},
			{MODRINTH, "Modrinth"},
			{CURSEFORGE, "CurseForge"},
		};
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(rx, top, rw, rows.length * ROW_H, 10, 10));
		for (int i = 0; i < rows.length; i++) {
			float rowY = top + i * ROW_H;
			String url = rows[i][0];
			boolean down = false;
			if (url != null) {
				down = hit("link:" + rows[i][1].toLowerCase(java.util.Locale.ROOT), rx, rowY, rw, ROW_H, PhoneSound.BUTTON, () -> {
					os.openLink(url);
					os.notify("HandyPhone", Lang.t("handyphone.about.opening"), -1);
				});
				if (down) {
					g.setColor(PRESSED);
					g.fill(new RoundRectangle2D.Float(rx, rowY, rw, ROW_H, 10, 10));
				}
			}
			if (i > 0) {
				g.setColor(LINE);
				g.setStroke(new BasicStroke(0.6f));
				g.draw(new Line2D.Float(rx + 8, rowY, rx + rw - 8, rowY));
			}
			Color ink = url != null ? Ui.shade(accent, 0.85f) : INK;
			g.setColor(ink);
			g.setFont(Ui.font(url != null ? Font.BOLD : Font.PLAIN, 8.2f));
			Ui.text(g, fit(g, rows[i][1], rw - 30), rx + 8, rowY + ROW_H / 2f + 3f);
			if (url != null) {
				// Seta de "abre fora": diagonal com a ponta no canto de cima.
				float ax = rx + rw - 13, ay = rowY + ROW_H / 2f;
				g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new Line2D.Float(ax - 3f, ay + 3f, ax + 3f, ay - 3f));
				GeneralPath tip = new GeneralPath();
				tip.moveTo(ax - 0.5f, ay - 3f);
				tip.lineTo(ax + 3f, ay - 3f);
				tip.lineTo(ax + 3f, ay + 0.5f);
				g.draw(tip);
			}
		}
		// Apoiadores: uma linha à parte, que abre a página com a lista.
		float sy = top + rows.length * ROW_H + 8f;
		boolean down = hit("supporters", rx, sy, rw, ROW_H + 2f, PhoneSound.LIST_ITEM, () -> {
			supporters.reset();
			onSupporters = true;
		});
		g.setColor(down ? PRESSED : Color.WHITE);
		g.fill(new RoundRectangle2D.Float(rx, sy, rw, ROW_H + 2f, 10, 10));
		SupportersPage.heart(g, rx + 13f, sy + (ROW_H + 2f) / 2f, 10f, SupportersPage.HEART);
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 8.6f));
		Ui.text(g, fit(g, Lang.t("handyphone.app.supporters"), rw - 40), rx + 23f, sy + (ROW_H + 2f) / 2f + 3f);
		g.setColor(new Color(0xA9ABB5));
		g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		float chx = rx + rw - 11, chy = sy + (ROW_H + 2f) / 2f;
		GeneralPath chev = new GeneralPath();
		chev.moveTo(chx - 2, chy - 4);
		chev.lineTo(chx + 2, chy);
		chev.lineTo(chx - 2, chy + 4);
		g.draw(chev);

		// Novidades da 1.8: abre a mesma tela que aparece uma vez depois de atualizar (rever não conta como "de novo").
		float ny = sy + ROW_H + 2f + 6f;
		boolean newsDown = hit("news", rx, ny, rw, ROW_H + 2f, PhoneSound.LIST_ITEM, os::showNews);
		g.setColor(newsDown ? PRESSED : Color.WHITE);
		g.fill(new RoundRectangle2D.Float(rx, ny, rw, ROW_H + 2f, 10, 10));
		star(g, rx + 13f, ny + (ROW_H + 2f) / 2f, 5.5f, accent);
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 8.6f));
		Ui.text(g, fit(g, Lang.t("handyphone.about.news"), rw - 40), rx + 23f, ny + (ROW_H + 2f) / 2f + 3f);
		g.setColor(new Color(0xA9ABB5));
		g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		float nhy = ny + (ROW_H + 2f) / 2f;
		GeneralPath chev2 = new GeneralPath();
		chev2.moveTo(chx - 2, nhy - 4);
		chev2.lineTo(chx + 2, nhy);
		chev2.lineTo(chx - 2, nhy + 4);
		g.draw(chev2);

		// Conhecer o celular (1.8.1): a lista dos capítulos do tour.
		float ty = ny + ROW_H + 2f + 6f;
		boolean tourDown = hit("tour", rx, ty, rw, ROW_H + 2f, PhoneSound.LIST_ITEM, () -> {
			onTour = true;
			tourScroll = 0;
		});
		g.setColor(tourDown ? PRESSED : Color.WHITE);
		g.fill(new RoundRectangle2D.Float(rx, ty, rw, ROW_H + 2f, 10, 10));
		bulb(g, rx + 13f, ty + (ROW_H + 2f) / 2f, accent);
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 8.6f));
		Ui.text(g, fit(g, Lang.t("handyphone.tour.title"), rw - 40), rx + 23f, ty + (ROW_H + 2f) / 2f + 3f);
		g.setColor(new Color(0xA9ABB5));
		g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		float thy = ty + (ROW_H + 2f) / 2f;
		GeneralPath chev3 = new GeneralPath();
		chev3.moveTo(chx - 2, thy - 4);
		chev3.lineTo(chx + 2, thy);
		chev3.lineTo(chx - 2, thy + 4);
		g.draw(chev3);
		mainMaxScroll = Math.max(0, ty + ROW_H + 2f + 10f + mainScroll - bottom);
	}

	/** Lâmpada pequena (a linha "Conhecer o celular"). */
	private static void bulb(Graphics2D g, float cx, float cy, Color color) {
		g.setColor(color);
		g.fill(new java.awt.geom.Ellipse2D.Float(cx - 4f, cy - 6f, 8f, 8f));
		g.fill(new RoundRectangle2D.Float(cx - 2.4f, cy + 1f, 4.8f, 3.2f, 1.2f, 1.2f));
		g.fill(new RoundRectangle2D.Float(cx - 1.8f, cy + 4.6f, 3.6f, 1.6f, 1f, 1f));
	}

	/** "Ver tudo" e um cartão por capítulo (ícone e nome); tocar abre o tour naquele capítulo. */
	private void drawTourList(Graphics2D g, PhoneOS os, float rx, float y, float rw, float bottom, Color accent) {
		button(g, "tour:all", Lang.t("handyphone.tour.all"), rx, y, rw, 24, accent, () -> os.showTour(0));
		y += 32;
		java.util.List<String> chapters = WelcomeScreen.tourChapters(os);
		float rowH = 30f;
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(rx, y, rw, chapters.size() * rowH, 10, 10));
		for (int i = 0; i < chapters.size(); i++) {
			String chapter = chapters.get(i);
			int index = i;
			float rowY = y + i * rowH;
			boolean down = hit("tour:" + chapter, rx, rowY, rw, rowH, PhoneSound.LIST_ITEM, () -> os.showTour(index));
			if (down) {
				g.setColor(PRESSED);
				g.fill(new RoundRectangle2D.Float(rx, rowY, rw, rowH, 10, 10));
			}
			if (i > 0) {
				g.setColor(LINE);
				g.setStroke(new BasicStroke(0.6f));
				g.draw(new Line2D.Float(rx + 34, rowY, rx + rw - 8, rowY));
			}
			PhoneOS.App app = PhoneOS.appInfo(chapter.equals("home") ? "weather" : chapter);
			if (app != null) {
				TipCard.appIcon(g, app.id(), app.c1(), app.c2(), rx + 7, rowY + 5, 20);
			}
			g.setColor(INK);
			g.setFont(Ui.font(Font.BOLD, 8.6f));
			String name = chapter.equals("home") ? Lang.t("handyphone.tour.home") : app != null ? app.name() : chapter;
			Ui.text(g, fit(g, name, rw - 50), rx + 34, rowY + rowH / 2f + 3f);
			g.setColor(new Color(0xA9ABB5));
			g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			float chx = rx + rw - 11, chy = rowY + rowH / 2f;
			GeneralPath chev = new GeneralPath();
			chev.moveTo(chx - 2, chy - 4);
			chev.lineTo(chx + 2, chy);
			chev.lineTo(chx - 2, chy + 4);
			g.draw(chev);
		}
		y += chapters.size() * rowH + 8;
		tourMaxScroll = Math.max(0, y + tourScroll - bottom);
	}

	/** Estrela de cinco pontas (a linha das Novidades). */
	private static void star(Graphics2D g, float cx, float cy, float r, Color color) {
		GeneralPath p = new GeneralPath();
		for (int i = 0; i < 10; i++) {
			double a = -Math.PI / 2 + i * Math.PI / 5;
			float rr = i % 2 == 0 ? r : r * 0.45f;
			float px = cx + (float) Math.cos(a) * rr, py = cy + (float) Math.sin(a) * rr;
			if (i == 0) {
				p.moveTo(px, py);
			} else {
				p.lineTo(px, py);
			}
		}
		p.closePath();
		g.setColor(color);
		g.fill(p);
	}

	/** Cabeçalho da página Apoiadores: seta de voltar (ao Sobre) e o nome. */
	private void header(Graphics2D g, PhoneOS os, float rx, float y, float rw, String title) {
		boolean down = hit("about:back", rx - 4, y, 26, HEADER_H, PhoneSound.BUTTON, () -> {
			back(os);
			os.navigatedBack();
		});
		g.setColor(down ? MUTED : INK);
		g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		float cy = y + HEADER_H / 2f + 1f;
		GeneralPath chev = new GeneralPath();
		chev.moveTo(rx + 6, cy - 5);
		chev.lineTo(rx + 1.5f, cy);
		chev.lineTo(rx + 6, cy + 5);
		g.draw(chev);
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.text(g, fit(g, title, rw - 20), rx + 13, cy + 3.6f);
		g.setColor(LINE);
		g.setStroke(new BasicStroke(0.6f));
		g.draw(new Line2D.Float(rx, y + HEADER_H - 0.5f, rx + rw, y + HEADER_H - 0.5f));
	}
}
