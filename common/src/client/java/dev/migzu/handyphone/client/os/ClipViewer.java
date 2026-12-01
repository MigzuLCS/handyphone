package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/**
 * Um clipe aberto (1.6 C), dentro da tela do próprio app (fundo e cores do app; o Migzu achou que um fundo preto quebrava o ritmo): o
 * vídeo num cartão 16:9 no alto, tocar nele toca ou pausa; embaixo o botão de tocar/pausar, a barra (tocar nela pula para aquele ponto), o
 * tempo e, para os clipes da própria galeria, Enviar e Apagar. Enquanto o arquivo não chega, a miniatura e "Carregando". Não é um app: usa
 * as áreas de toque do app que o hospeda.
 */
final class ClipViewer {
	private final AppContent host;
	private long clipId;
	private boolean own;

	ClipViewer(AppContent host) {
		this.host = host;
	}

	/** Na Galeria: clipes próprios mostram Enviar e Apagar. */
	void open(long id, PhoneOS os) {
		open(id, os, true);
	}

	/** {@code actions} falso (numa conversa, no scroll.in): só assistir. */
	void open(long id, PhoneOS os, boolean actions) {
		clipId = id;
		own = false;
		if (actions) {
			for (PhoneData.GalleryClip c : os.data.clips) {
				if (c.id() == id) {
					own = true;
				}
			}
		}
		os.openClip(id);
	}

	long clipId() {
		return clipId;
	}

	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent, Runnable onDelete) {
		draw(g, os, x, y, w, h, accent, null, onDelete);
	}

	/** @param onSend "Enviar" (para uma conversa), só para clipes próprios; null = sem o botão */
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent, Runnable onSend, Runnable onDelete) {
		ClipPlayer player = os.clipPlayer();
		float barH = own ? 28 : 0;

		// O vídeo: um cartão no alto, no formato do clipe (16:9 da Câmera; um GIF pode ser quadrado ou em pé), com a moldura discreta das
		// listas do app; alto demais, ele encolhe e fica no meio.
		BufferedImage frame = player != null && player.id == clipId ? player.frame() : null;
		BufferedImage shown = frame != null ? frame : os.data.photos.peekThumb(clipId);
		float ratio = shown != null ? (float) shown.getHeight() / shown.getWidth() : 9f / 16f;
		float vw = w - 12, vh = vw * ratio, maxH = Math.max(40, h - 8 - 44 - barH);
		if (vh > maxH) {
			vh = maxH;
			vw = vh / ratio;
		}
		float vx = x + (w - vw) / 2f, vy = y + 8;
		g.setColor(Color.BLACK);
		g.fill(new RoundRectangle2D.Float(vx, vy, vw, vh, 10, 10));
		if (frame != null && os.videoHole(g, player, frame, vx, vy, vw, vh, 10)) {
			// O quadro sai pelo vidro (PhoneOS.VideoSurface).
		} else if (shown != null) {
			AppContent.drawCover(g, shown, vx, vy, vw, vh, 10);
		} else {
			os.data.photos.thumb(clipId, os.backend, os.time);
		}
		ClipPlayer.State state = player != null ? player.state() : ClipPlayer.State.LOADING;
		host.hit("clip:toggle", vx, vy, vw, vh, PhoneSound.BUTTON, () -> {
			if (player != null) {
				player.toggle(os, os.clipAudio());
			}
		});
		if (state != ClipPlayer.State.PLAYING && state != ClipPlayer.State.LOADING && state != ClipPlayer.State.ERROR) {
			drawBigPlay(g, vx + vw / 2f, vy + vh / 2f);
		}
		g.setColor(AppContent.LINE);
		g.setStroke(new BasicStroke(0.8f));
		g.draw(new RoundRectangle2D.Float(vx, vy, vw, vh, 10, 10));
		g.setFont(Ui.font(Font.PLAIN, 8.2f));
		if (state == ClipPlayer.State.ERROR) {
			g.setColor(new Color(0xE4E6EC));
			Ui.centered(g, Lang.t("handyphone.clip.viewer.error"), vx + vw / 2f, vy + vh / 2f + 3);
		} else if (state == ClipPlayer.State.LOADING) {
			g.setColor(AppContent.MUTED);
			String dots = ".".repeat(1 + (int) (os.time * 3) % 3);
			Ui.centered(g, Lang.t("handyphone.photo.viewer.loading") + dots, vx + vw / 2f, vy + vh + 14);
		}

		// Controles: tocar/pausar, tempo, barra, na largura toda (o vídeo em pé é mais estreito).
		float cx0 = x + 6, cw0 = w - 12;
		if (player != null && state != ClipPlayer.State.LOADING && state != ClipPlayer.State.ERROR) {
			float cy = vy + vh + 20;
			boolean playing = state == ClipPlayer.State.PLAYING;
			boolean down = host.hit("clip:play", cx0, cy - 11, 22, 22, PhoneSound.BUTTON, () -> player.toggle(os, os.clipAudio()));
			g.setColor(down ? Ui.shade(accent, 0.8f) : accent);
			g.fill(new Ellipse2D.Float(cx0 + 1, cy - 10, 20, 20));
			g.setColor(Color.WHITE);
			if (playing) {
				g.fill(new RoundRectangle2D.Float(cx0 + 7.5f, cy - 4.5f, 2.4f, 9, 1, 1));
				g.fill(new RoundRectangle2D.Float(cx0 + 12.1f, cy - 4.5f, 2.4f, 9, 1, 1));
			} else {
				Path2D tri = new Path2D.Float();
				tri.moveTo(cx0 + 8.5f, cy - 5);
				tri.lineTo(cx0 + 15.5f, cy);
				tri.lineTo(cx0 + 8.5f, cy + 5);
				tri.closePath();
				g.fill(tri);
			}
			long pos = player.positionMs(), dur = Math.max(1, player.durationMs());
			g.setFont(Ui.font(Font.PLAIN, 7.2f));
			String now = clock(pos), total = clock(dur);
			float bx = cx0 + 28, bw = cw0 - 28;
			g.setColor(AppContent.MUTED);
			Ui.text(g, now + " / " + total, cx0 + cw0 - Ui.textWidth(g, now + " / " + total), cy + 13);
			host.hit("clip:seek", bx, cy - 7, bw, 14, PhoneSound.SELECT, () -> {
				float fraction = Math.max(0f, Math.min(1f, (host.pointerX - bx) / bw));
				player.seek(os, os.clipAudio(), (long) (fraction * dur));
			});
			float fraction = Math.min(1f, pos / (float) dur);
			g.setColor(AppContent.LINE);
			g.fill(new RoundRectangle2D.Float(bx, cy - 1.5f, bw, 3, 3, 3));
			g.setColor(accent);
			g.fill(new RoundRectangle2D.Float(bx, cy - 1.5f, Math.max(3, bw * fraction), 3, 3, 3));
			g.setColor(Color.WHITE);
			g.fill(new Ellipse2D.Float(bx + bw * fraction - 4.5f, cy - 4.5f, 9, 9));
			g.setColor(accent);
			g.setStroke(new BasicStroke(1.4f));
			g.draw(new Ellipse2D.Float(bx + bw * fraction - 4.5f, cy - 4.5f, 9, 9));
			if (!player.hasAudio()) {
				g.setColor(AppContent.MUTED);
				g.setFont(Ui.font(Font.PLAIN, 6.6f));
				Ui.text(g, Lang.t("handyphone.clip.viewer.silent"), bx, cy + 13);
			}
		}

		if (own) {
			long id = clipId;
			float by = y + h - barH + 3, bx = x + 6, bw = w - 12;
			if (onSend != null && !os.localOnly()) {
				bw = (w - 18) / 2f;
				boolean sendDown = host.hit("clip:send", bx, by, bw, 22, PhoneSound.BUTTON, onSend);
				g.setColor(sendDown ? Ui.shade(accent, 0.8f) : accent);
				g.fill(new RoundRectangle2D.Float(bx, by, bw, 22, 8, 8));
				g.setColor(Color.WHITE);
				g.setFont(Ui.font(Font.BOLD, 8f));
				Ui.centered(g, Lang.t("handyphone.photo.viewer.send"), bx + bw / 2f, by + 13.9f);
				bx += bw + 6;
			}
			float delX = bx, delW = bw;
			boolean down = host.hit("clip:delete", delX, by, delW, 22, PhoneSound.BUTTON, () ->
				os.confirm(Lang.t("handyphone.clip.delete.title"), Lang.t("handyphone.clip.delete.message"), Lang.t("handyphone.gallery.action.delete"),
					true, () -> {
						os.closeClip();
						os.deletePhoto(id);
						onDelete.run();
					}));
			Color c = new Color(0x7B7F8C);
			g.setColor(down ? Ui.shade(c, 0.8f) : c);
			g.fill(new RoundRectangle2D.Float(delX, by, delW, 22, 8, 8));
			g.setColor(Color.WHITE);
			g.setFont(Ui.font(Font.BOLD, 8f));
			Ui.centered(g, Lang.t("handyphone.photo.viewer.delete"), delX + delW / 2f, by + 13.9f);
		}
	}

	/**
	 * O clipe tocando no próprio lugar da imagem (1.6, no scroll.in: na publicação, com as curtidas embaixo; pedido do Migzu). Tocar toca ou
	 * pausa ali mesmo; tocando, uma barrinha de progresso e o tempo aparecem sobre o vídeo. Um clipe por vez: tocar outro para o anterior.
	 *
	 * @param hitTop    de onde a área de toque começa (a parte visível, numa lista que rola)
	 * @param hitBottom até onde vai
	 */
	static void drawInline(AppContent host, Graphics2D g, PhoneOS os, long id, BufferedImage thumb, float x, float y, float w, float h, float arc,
		Color accent, String key, float hitTop, float hitBottom) {
		ClipPlayer player = os.clipPlayer();
		boolean mine = player != null && player.id == id;
		BufferedImage frame = mine ? player.frame() : null;
		BufferedImage shown = frame != null ? frame : thumb;
		if (frame != null && os.videoHole(g, player, frame, x, y, w, h, arc)) {
			// O quadro sai pelo vidro (PhoneOS.VideoSurface).
		} else if (shown != null) {
			AppContent.drawCover(g, shown, x, y, w, h, arc);
		} else {
			g.setColor(new Color(0xD3D5DD));
			g.fill(new RoundRectangle2D.Float(x, y, w, h, arc, arc));
		}
		if (hitBottom - hitTop > 2) {
			host.hit(key, x, hitTop, w, hitBottom - hitTop, PhoneSound.BUTTON, () -> {
				ClipPlayer p = os.clipPlayer();
				if (p != null && p.id == id && p.state() == ClipPlayer.State.LOADING) {
					// Baixando: tocar de novo não recomeça o download.
				} else if (p != null && p.id == id && p.state() != ClipPlayer.State.ERROR) {
					p.toggle(os, os.clipAudio());
				} else {
					os.openClip(id);
				}
			});
		}
		ClipPlayer.State state = mine ? player.state() : null;
		if (state == ClipPlayer.State.ERROR) {
			g.setColor(new Color(0, 0, 0, 140));
			g.fill(new RoundRectangle2D.Float(x, y, w, h, arc, arc));
			g.setColor(Color.WHITE);
			g.setFont(Ui.font(Font.PLAIN, 7.6f));
			Ui.centered(g, Lang.t("handyphone.clip.viewer.error"), x + w / 2f, y + h / 2f + 3);
			return;
		}
		if (state == ClipPlayer.State.LOADING) {
			// Baixando: um anel girando no meio.
			g.setColor(Color.WHITE);
			g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			int start = (int) (os.time * 360) % 360;
			g.draw(new java.awt.geom.Arc2D.Float(x + w / 2f - 9, y + h / 2f - 9, 18, 18, -start, 260, java.awt.geom.Arc2D.OPEN));
			return;
		}
		if (state != ClipPlayer.State.PLAYING) {
			drawBigPlay(g, x + w / 2f, y + h / 2f);
		}
		if (!mine) {
			PhoneData.GalleryClip clip = os.data.clip(id);
			if (clip != null) {
				GalleryApp.drawClipBadge(g, x, y + h - Math.min(w, h), Math.min(w, h), clip.durationMs());
			}
			return;
		}
		// Tocando ou pausado: a barrinha de progresso no pé do vídeo e o tempo no canto.
		long dur = Math.max(1, player.durationMs());
		float fraction = Math.min(1f, player.positionMs() / (float) dur);
		g.setColor(new Color(255, 255, 255, 90));
		g.fill(new Rectangle2D.Float(x, y + h - 3, w, 3));
		g.setColor(accent);
		g.fill(new Rectangle2D.Float(x, y + h - 3, w * fraction, 3));
		String time = clock(player.positionMs()) + " / " + clock(dur);
		g.setFont(Ui.font(Font.BOLD, 6.6f));
		float tw = Ui.textWidth(g, time), bw = tw + 10, bh = 11, bx = x + w - bw - 4, by = y + h - bh - 6;
		g.setColor(new Color(0, 0, 0, 150));
		g.fill(new RoundRectangle2D.Float(bx, by, bw, bh, bh, bh));
		g.setColor(Color.WHITE);
		Ui.text(g, time, bx + 5, by + bh / 2f + 2.4f);
	}

	/** Triângulo de tocar grande no meio do vídeo, num círculo escuro. */
	static void drawBigPlay(Graphics2D g, float cx, float cy) {
		g.setColor(new Color(0, 0, 0, 130));
		g.fill(new Ellipse2D.Float(cx - 16, cy - 16, 32, 32));
		g.setColor(Color.WHITE);
		g.setStroke(new BasicStroke(1.2f));
		g.draw(new Ellipse2D.Float(cx - 16, cy - 16, 32, 32));
		Path2D tri = new Path2D.Float();
		tri.moveTo(cx - 5, cy - 8);
		tri.lineTo(cx + 9, cy);
		tri.lineTo(cx - 5, cy + 8);
		tri.closePath();
		g.fill(tri);
	}

	static String clock(long ms) {
		long s = ms / 1000;
		return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
	}
}
