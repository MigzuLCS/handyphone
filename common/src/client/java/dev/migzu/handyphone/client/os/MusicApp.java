package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.List;

/**
 * App Música (1.7): os discos do jogo e as músicas da pasta {@code handyphone/music/}, só para o próprio jogador. Duas abas (Discos,
 * Minhas músicas), a lista e a página "Tocando agora" (capa, barra de tempo, aleatório, anterior, tocar/pausar, próxima, repetir, volume).
 */
final class MusicApp extends AppContent {
	private static final float MARGIN = 6f, ROW_H = 34f, MINI_H = 40f;
	static final Color INK_SOFT = new Color(0x2A2A33);

	private static final float FOLDER_ROW_H = 38;
	private boolean localTab;
	/** Busca (lupa): filtra a aba aberta por nome e artista, sem acento nem maiúsculas. */
	private final Field query = new Field(40, false);
	private boolean searching;
	private boolean nowPage;
	private float scroll, contentH;

	/** Abre direto na página "Tocando agora" (a barra da tela inicial). */
	void showNow() {
		nowPage = true;
	}

	@Override
	void opened(PhoneOS os) {
		nowPage = false;
		closeSearch();
		scroll = 0;
		os.rescanMusic();
	}

	@Override
	void resumed(PhoneOS os) {
		os.rescanMusic();
	}

	@Override
	boolean back(PhoneOS os) {
		if (nowPage) {
			nowPage = false;
			return true;
		}
		if (searching) {
			closeSearch();
			return true;
		}
		return false;
	}

	@Override
	void scroll(PhoneOS os, float amount) {
		if (!nowPage) {
			scroll -= amount * SCROLL_STEP;
		}
	}

	@Override
	String firstFocus() {
		return nowPage ? "music:play" : null;
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		if (nowPage && os.music.current() != null) {
			drawNow(g, os, x, y, w, h, accent);
		} else {
			nowPage = false;
			drawList(g, os, x, y, w, h, accent);
		}
	}

	// ------------------------------------------------------------------ lista

	private void drawList(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		// Abas (ou o campo de busca) e a lupa.
		float tabY = y + 6, tabH = 22, lens = 20;
		if (searching) {
			field(g, os, "music:search:field", query, Lang.t("handyphone.music.search"), rx, tabY + 1, rw - lens - 2, tabH - 2, accent);
			iconButton(g, "music:search:close", rx + rw - lens / 2f, tabY + tabH / 2f, 18, "close", MUTED, this::closeSearch);
		} else {
			drawTabs(g, rx, tabY, rw - lens - 2, tabH);
			iconButton(g, "music:search", rx + rw - lens / 2f, tabY + tabH / 2f, 18, "search", MUTED, () -> {
				searching = true;
				query.set("");
				focus = query;
				scroll = 0;
			});
		}

		boolean mini = os.music.current() != null;
		float top = tabY + tabH + 6, bottom = y + h - (mini ? MINI_H + 4 : 0);
		List<MusicTrack> all = localTab ? os.musicFiles() : os.musicDiscs();
		List<MusicTrack> tracks = filter(all);
		if (tracks.isEmpty() && !all.isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8.4f));
			Ui.centered(g, Lang.t("handyphone.music.no_results"), x + w / 2f, top + 40);
		} else if (tracks.isEmpty()) {
			drawEmpty(g, os, rx, top, rw, bottom - top);
		} else {
			// Na aba do computador, "Abrir pasta" no fim da lista (1.7: depois da primeira música não havia outro atalho).
			boolean folderRow = localTab && !searching;
			contentH = tracks.size() * ROW_H + (folderRow ? FOLDER_ROW_H : 0);
			scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - (bottom - top))));
			Shape clip = g.getClip();
			g.clip(new Rectangle2D.Float(x, top, w, bottom - top));
			MusicTrack cur = os.music.current();
			for (int i = 0; i < tracks.size(); i++) {
				float ry = top + i * ROW_H - scroll;
				if (ry + ROW_H < top || ry > bottom) {
					continue;
				}
				MusicTrack t = tracks.get(i);
				int index = i;
				boolean down = ry >= top - 1 && ry + ROW_H <= bottom + 1
					&& hit("music:track:" + t.id(), rx, ry, rw, ROW_H - 2, PhoneSound.BUTTON, () -> os.playMusic(tracks, index));
				if (down) {
					g.setColor(PRESSED);
					g.fill(new RoundRectangle2D.Float(rx, ry, rw, ROW_H - 2, 8, 8));
				}
				cover(g, t, rx + 3, ry + 3, ROW_H - 8);
				boolean isCur = cur != null && cur.id().equals(t.id());
				float tx = rx + ROW_H + 2, tw = rw - ROW_H - (isCur ? 22 : 6);
				g.setColor(isCur ? accent : INK);
				g.setFont(Ui.font(Font.BOLD, 8.6f));
				Ui.text(g, fit(g, t.title(), tw), tx, ry + 13.5f);
				g.setColor(MUTED);
				g.setFont(Ui.font(Font.PLAIN, 7f));
				String sub = t.artist().isEmpty() ? time(t.durationMs()) : t.durationMs() > 0 ? t.artist() + " · " + time(t.durationMs()) : t.artist();
				Ui.text(g, fit(g, sub, tw), tx, ry + 24.5f);
				if (isCur) {
					bars(g, rx + rw - 16, ry + 9, accent, os.music.playing() ? os.musicPhase() : 0);
				}
			}
			float fy = top + tracks.size() * ROW_H - scroll + 8;
			if (folderRow && fy + 22 >= top && fy <= bottom) {
				button(g, "music:open_folder", Lang.t("handyphone.music.open_folder"), rx + 14, fy, rw - 28, 22, new Color(0x5B6170), os::openMusicFolder);
			}
			g.setClip(clip);
		}
		if (mini) {
			drawMini(g, os, rx, y + h - MINI_H - 2, rw, MINI_H, accent);
		}
	}

	private void drawTabs(Graphics2D g, float rx, float tabY, float rw, float tabH) {
		g.setColor(new Color(0, 0, 0, 18));
		g.fill(new RoundRectangle2D.Float(rx, tabY, rw, tabH, tabH, tabH));
		String[] keys = {"music:tab:discs", "music:tab:local"};
		String[] labels = {Lang.t("handyphone.music.tab.discs"), Lang.t("handyphone.music.tab.local")};
		for (int i = 0; i < 2; i++) {
			boolean sel = (i == 1) == localTab;
			float tx = rx + 2 + i * (rw - 4) / 2f, tw = (rw - 4) / 2f;
			boolean local = i == 1;
			boolean down = hit(keys[i], tx, tabY, tw, tabH, PhoneSound.SELECT, () -> {
				if (localTab != local) {
					localTab = local;
					scroll = 0;
				}
			});
			if (sel) {
				g.setColor(Color.WHITE);
				g.fill(new RoundRectangle2D.Float(tx, tabY + 2, tw, tabH - 4, tabH - 4, tabH - 4));
			}
			g.setColor(sel || down ? INK : MUTED);
			g.setFont(Ui.font(Font.BOLD, 7.6f));
			Ui.centered(g, fit(g, labels[i], tw - 4), tx + tw / 2f, tabY + tabH / 2f + 2.9f);
		}
	}

	private void closeSearch() {
		searching = false;
		query.set("");
		if (focus == query) {
			focus = null;
		}
		scroll = 0;
	}

	private List<MusicTrack> filter(List<MusicTrack> all) {
		String q = plain(query.value());
		if (!searching || q.isEmpty()) {
			return all;
		}
		return all.stream().filter(t -> plain(t.title()).contains(q) || plain(t.artist()).contains(q)).toList();
	}

	/** Sem acento e em minúsculas, para a busca achar "musica" em "Música". */
	static String plain(String s) {
		return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(java.util.Locale.ROOT);
	}

	private void drawEmpty(Graphics2D g, PhoneOS os, float x, float y, float w, float h) {
		float cy = y + 30;
		g.setColor(new Color(0, 0, 0, 22));
		g.fill(new Ellipse2D.Float(x + w / 2f - 22, cy - 4, 44, 44));
		java.awt.geom.AffineTransform t = g.getTransform();
		g.translate(x + w / 2f - 15, cy + 3);
		g.scale(30 / 34f, 30 / 34f);
		Ui.glyph(g, "music", MUTED, new Color(0xE4E5EA));
		g.setTransform(t);
		cy += 60;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 9.4f));
		if (!localTab) {
			Ui.centered(g, Lang.t("handyphone.music.no_discs"), x + w / 2f, cy);
			return;
		}
		Ui.centered(g, Lang.t("handyphone.music.empty.title"), x + w / 2f, cy);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7.6f));
		Ui.centered(g, Lang.t("handyphone.music.empty.line1"), x + w / 2f, cy + 15);
		Ui.centered(g, Lang.t("handyphone.music.empty.line2"), x + w / 2f, cy + 26);
		button(g, "music:open_folder", Lang.t("handyphone.music.open_folder"), x + 14, cy + 38, w - 28, 22, new Color(0x5B6170), os::openMusicFolder);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 6.8f));
		Ui.centered(g, Lang.t("handyphone.music.mp3_hint"), x + w / 2f, cy + 76);
	}

	/** Barra de "tocando" no pé da lista: capa, nome, tocar/pausar, próxima; tocar no resto abre a página. */
	private void drawMini(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		MusicTrack t = os.music.current();
		boolean down = hit("music:now", x, y, w - 58, h, PhoneSound.BUTTON, () -> nowPage = true);
		g.setColor(new Color(0, 0, 0, 40));
		g.fill(new RoundRectangle2D.Float(x, y + 1.5f, w, h, 12, 12));
		g.setColor(down ? new Color(0x34343E) : INK_SOFT);
		g.fill(new RoundRectangle2D.Float(x, y, w, h, 12, 12));
		cover(g, t, x + 5, y + 5, h - 10);
		float tx = x + h + 1, tw = w - h - 62;
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 8.2f));
		Ui.text(g, fit(g, t.title(), tw), tx, y + 16.5f);
		g.setColor(new Color(0xB8B9C4));
		g.setFont(Ui.font(Font.PLAIN, 6.8f));
		Ui.text(g, fit(g, t.artist().isEmpty() ? Lang.t("handyphone.music.now_playing") : t.artist(), tw), tx, y + 27.5f);
		progressLine(g, os, x + 10, y + h - 4, w - 20);
		playButton(g, os, "music:mini:play", x + w - 44, y + h / 2f, 22, Color.WHITE, INK_SOFT);
		iconButton(g, "music:mini:next", x + w - 17, y + h / 2f, 20, "next", Color.WHITE, os.music::next);
	}

	private static void progressLine(Graphics2D g, PhoneOS os, float x, float y, float w) {
		MusicTrack t = os.music.current();
		float f = t.durationMs() > 0 ? Math.min(1f, os.musicPosition() / (float) t.durationMs()) : 0f;
		g.setColor(new Color(255, 255, 255, 40));
		g.fill(new RoundRectangle2D.Float(x, y - 1, w, 2, 2, 2));
		g.setColor(new Color(255, 255, 255, 200));
		g.fill(new RoundRectangle2D.Float(x, y - 1, w * f, 2, 2, 2));
	}

	// ------------------------------------------------------------------ tocando agora

	private void drawNow(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		MusicTrack t = os.music.current();
		float rx = x + MARGIN + 8, rw = w - 2 * MARGIN - 16;
		float size = Math.min(rw, h * 0.42f);
		float cy = y + 10;
		// Sombra e capa.
		g.setColor(new Color(0, 0, 0, 35));
		g.fill(new RoundRectangle2D.Float(x + (w - size) / 2f, cy + 3, size, size, 16, 16));
		cover(g, t, x + (w - size) / 2f, cy, size);
		cy += size + 20;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 11.5f));
		Ui.centered(g, fit(g, t.title(), rw), x + w / 2f, cy);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 8f));
		Ui.centered(g, fit(g, t.artist().isEmpty() ? (t.disc() ? Lang.t("handyphone.music.tab.discs") : Lang.t("handyphone.music.tab.local")) : t.artist(), rw),
			x + w / 2f, cy + 13);
		cy += 28;
		// Barra de tempo: tocar nela vai para o ponto.
		long pos = os.musicPosition(), dur = t.durationMs();
		float f = dur > 0 ? Math.min(1f, pos / (float) dur) : 0f;
		hit("music:seek", rx - 4, cy - 8, rw + 8, 16, null, () -> {
			if (dur > 0) {
				os.seekMusic((long) (Math.max(0f, Math.min(1f, (pointerX - rx) / rw)) * dur));
			}
		});
		g.setColor(new Color(0, 0, 0, 30));
		g.fill(new RoundRectangle2D.Float(rx, cy - 1.5f, rw, 3, 3, 3));
		g.setColor(accent);
		g.fill(new RoundRectangle2D.Float(rx, cy - 1.5f, rw * f, 3, 3, 3));
		g.fill(new Ellipse2D.Float(rx + rw * f - 4, cy - 4, 8, 8));
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 6.8f));
		Ui.text(g, time(pos), rx, cy + 12);
		String total = dur > 0 ? time(dur) : "";
		Ui.text(g, total, rx + rw - Ui.textWidth(g, total), cy + 12);
		cy += 34;
		// Controles.
		float cx = x + w / 2f;
		toggleIcon(g, "music:shuffle", cx - 64, cy, "shuffle", os.music.shuffle(), accent, () -> os.setMusicShuffle(!os.music.shuffle()));
		iconButton(g, "music:prev", cx - 34, cy, 24, "prev", INK, os.music::previous);
		playButton(g, os, "music:play", cx, cy, 36, accent, Color.WHITE);
		iconButton(g, "music:next", cx + 34, cy, 24, "next", INK, os.music::next);
		int repeat = os.music.repeat();
		toggleIcon(g, "music:repeat", cx + 64, cy, repeat == MusicPlayer.REPEAT_ONE ? "repeat_one" : "repeat", repeat != MusicPlayer.REPEAT_OFF, accent,
			() -> os.setMusicRepeat((repeat + 1) % 3));
		cy += 36;
		// Volume: "−", a barra (tocar nela escolhe), "+".
		int vol = os.settings().mediaVolume();
		float vx = rx + 18, vw = rw - 36;
		iconButton(g, "music:vol:minus", rx + 6, cy, 18, "vol_low", MUTED, () -> os.setMediaVolume(vol - 10));
		iconButton(g, "music:vol:plus", rx + rw - 6, cy, 18, "vol_high", MUTED, () -> os.setMediaVolume(vol + 10));
		hit("music:vol", vx, cy - 8, vw, 16, null, () -> os.setMediaVolume(Math.round(Math.max(0f, Math.min(1f, (pointerX - vx) / vw)) * 100)));
		g.setColor(new Color(0, 0, 0, 30));
		g.fill(new RoundRectangle2D.Float(vx, cy - 1.5f, vw, 3, 3, 3));
		g.setColor(MUTED);
		g.fill(new RoundRectangle2D.Float(vx, cy - 1.5f, vw * vol / 100f, 3, 3, 3));
		g.fill(new Ellipse2D.Float(vx + vw * vol / 100f - 3.5f, cy - 3.5f, 7, 7));
	}

	// ------------------------------------------------------------------ peças

	private void playButton(Graphics2D g, PhoneOS os, String key, float cx, float cy, float d, Color bg, Color fg) {
		boolean down = hit(key, cx - d / 2f - 2, cy - d / 2f - 2, d + 4, d + 4, PhoneSound.BUTTON, os.music::toggle);
		g.setColor(down ? Ui.shade(bg, 0.8f) : bg);
		g.fill(new Ellipse2D.Float(cx - d / 2f, cy - d / 2f, d, d));
		drawIcon(g, os.music.playing() ? "pause" : "play", cx, cy, d * 0.42f, fg);
	}

	private void iconButton(Graphics2D g, String key, float cx, float cy, float d, String icon, Color color, Runnable action) {
		boolean down = hit(key, cx - d / 2f - 2, cy - d / 2f - 2, d + 4, d + 4, PhoneSound.BUTTON, action);
		if (down) {
			g.setColor(new Color(128, 128, 128, 60));
			g.fill(new Ellipse2D.Float(cx - d / 2f - 2, cy - d / 2f - 2, d + 4, d + 4));
		}
		drawIcon(g, icon, cx, cy, d * 0.46f, color);
	}

	private void toggleIcon(Graphics2D g, String key, float cx, float cy, String icon, boolean on, Color accent, Runnable action) {
		iconButton(g, key, cx, cy, 20, icon, on ? accent : MUTED, action);
		if (on) {
			g.setColor(accent);
			g.fill(new Ellipse2D.Float(cx - 1.5f, cy + 9, 3, 3));
		}
	}

	/** Ícones desenhados (sem fonte): tocar, pausar, anterior, próxima, aleatório, repetir, volume. {@code s} = meia largura. */
	static void drawIcon(Graphics2D g, String icon, float cx, float cy, float s, Color color) {
		g.setColor(color);
		java.awt.Stroke old = g.getStroke();
		switch (icon) {
			case "play" -> {
				Path2D p = new Path2D.Float();
				p.moveTo(cx - s * 0.7f, cy - s);
				p.lineTo(cx + s, cy);
				p.lineTo(cx - s * 0.7f, cy + s);
				p.closePath();
				g.fill(p);
			}
			case "pause" -> {
				g.fill(new RoundRectangle2D.Float(cx - s * 0.62f, cy - s * 0.8f, s * 0.42f, s * 1.6f, s * 0.2f, s * 0.2f));
				g.fill(new RoundRectangle2D.Float(cx + s * 0.2f, cy - s * 0.8f, s * 0.42f, s * 1.6f, s * 0.2f, s * 0.2f));
			}
			case "next", "prev" -> {
				float dir = icon.equals("next") ? 1 : -1;
				Path2D p = new Path2D.Float();
				p.moveTo(cx - dir * s * 0.8f, cy - s * 0.8f);
				p.lineTo(cx + dir * s * 0.5f, cy);
				p.lineTo(cx - dir * s * 0.8f, cy + s * 0.8f);
				p.closePath();
				g.fill(p);
				g.fill(new RoundRectangle2D.Float(dir > 0 ? cx + s * 0.55f : cx - s * 0.85f, cy - s * 0.8f, s * 0.3f, s * 1.6f, 1.5f, 1.5f));
			}
			case "shuffle" -> {
				g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				Path2D a = new Path2D.Float();
				a.moveTo(cx - s, cy - s * 0.6f);
				a.curveTo(cx, cy - s * 0.6f, cx, cy + s * 0.6f, cx + s * 0.9f, cy + s * 0.6f);
				Path2D b = new Path2D.Float();
				b.moveTo(cx - s, cy + s * 0.6f);
				b.curveTo(cx, cy + s * 0.6f, cx, cy - s * 0.6f, cx + s * 0.9f, cy - s * 0.6f);
				g.draw(a);
				g.draw(b);
				arrowHead(g, cx + s, cy - s * 0.6f, s * 0.35f);
				arrowHead(g, cx + s, cy + s * 0.6f, s * 0.35f);
			}
			case "repeat", "repeat_one" -> {
				g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new RoundRectangle2D.Float(cx - s, cy - s * 0.6f, 2 * s, s * 1.2f, s * 0.7f, s * 0.7f));
				arrowHead(g, cx + s * 0.25f, cy - s * 0.6f, s * 0.35f);
				if (icon.equals("repeat_one")) {
					g.setFont(Ui.font(Font.BOLD, s * 0.95f));
					Ui.centered(g, "1", cx, cy + s * 0.34f);
				}
			}
			case "vol_low", "vol_high" -> {
				Path2D p = new Path2D.Float();
				p.moveTo(cx - s, cy - s * 0.35f);
				p.lineTo(cx - s * 0.45f, cy - s * 0.35f);
				p.lineTo(cx + s * 0.1f, cy - s * 0.85f);
				p.lineTo(cx + s * 0.1f, cy + s * 0.85f);
				p.lineTo(cx - s * 0.45f, cy + s * 0.35f);
				p.lineTo(cx - s, cy + s * 0.35f);
				p.closePath();
				g.fill(p);
				g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new java.awt.geom.Arc2D.Float(cx - s * 0.3f, cy - s * 0.45f, s * 0.9f, s * 0.9f, -50, 100, java.awt.geom.Arc2D.OPEN));
				if (icon.equals("vol_high")) {
					g.draw(new java.awt.geom.Arc2D.Float(cx - s * 0.55f, cy - s * 0.85f, s * 1.7f, s * 1.7f, -50, 100, java.awt.geom.Arc2D.OPEN));
				}
			}
			case "search" -> {
				g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new Ellipse2D.Float(cx - s * 0.85f, cy - s * 0.85f, s * 1.3f, s * 1.3f));
				g.draw(new java.awt.geom.Line2D.Float(cx + s * 0.3f, cy + s * 0.3f, cx + s * 0.9f, cy + s * 0.9f));
			}
			case "close" -> {
				g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new java.awt.geom.Line2D.Float(cx - s * 0.6f, cy - s * 0.6f, cx + s * 0.6f, cy + s * 0.6f));
				g.draw(new java.awt.geom.Line2D.Float(cx + s * 0.6f, cy - s * 0.6f, cx - s * 0.6f, cy + s * 0.6f));
			}
			default -> {
			}
		}
		g.setStroke(old);
	}

	private static void arrowHead(Graphics2D g, float x, float y, float r) {
		Path2D p = new Path2D.Float();
		p.moveTo(x + r * 0.3f, y);
		p.lineTo(x - r, y - r);
		p.lineTo(x - r, y + r);
		p.closePath();
		g.fill(p);
	}

	/** Três barrinhas subindo e descendo ao lado da música que toca ({@code phase} 0 = paradas). */
	private static void bars(Graphics2D g, float x, float y, Color color, float phase) {
		g.setColor(color);
		for (int i = 0; i < 3; i++) {
			float hgt = phase == 0 ? 4 + i * 2 : 4 + 9 * (0.5f + 0.5f * (float) Math.sin(phase * 7 + i * 2.1f));
			g.fill(new RoundRectangle2D.Float(x + i * 4, y + 13 - hgt, 2.6f, hgt, 1.5f, 1.5f));
		}
	}

	/** A capa: a imagem que veio (textura do disco, em pixels nítidos) ou um disco de vinil na cor da música. */
	static void cover(Graphics2D g, MusicTrack t, float x, float y, float size) {
		RoundRectangle2D box = new RoundRectangle2D.Float(x, y, size, size, size * 0.18f, size * 0.18f);
		Color base = new Color(t.color());
		g.setPaint(new GradientPaint(x, y, Ui.shade(base, 1.15f), x + size, y + size, Ui.shade(base, 0.7f)));
		g.fill(box);
		if (t.cover() != null) {
			Object hint = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
			float in = size * 0.14f;
			g.drawImage(t.cover(), Math.round(x + in), Math.round(y + in), Math.round(size - 2 * in), Math.round(size - 2 * in), null);
			if (hint != null) {
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, hint);
			}
			return;
		}
		float r = size * 0.36f, cx = x + size / 2f, cy = y + size / 2f;
		g.setColor(new Color(0x18181C));
		g.fill(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
		g.setColor(new Color(255, 255, 255, 30));
		g.setStroke(new BasicStroke(Math.max(0.5f, size / 60f)));
		g.draw(new Ellipse2D.Float(cx - r * 0.75f, cy - r * 0.75f, r * 1.5f, r * 1.5f));
		g.setColor(base);
		g.fill(new Ellipse2D.Float(cx - r * 0.38f, cy - r * 0.38f, r * 0.76f, r * 0.76f));
		g.setColor(new Color(0x18181C));
		g.fill(new Ellipse2D.Float(cx - r * 0.08f, cy - r * 0.08f, r * 0.16f, r * 0.16f));
	}

	static String time(long ms) {
		long s = Math.max(0, ms / 1000);
		return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
	}
}
