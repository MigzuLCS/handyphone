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

/**
 * As figuras das Novidades da 1.8 ({@link WelcomeScreen} no modo de novidades): desenhadas pelo próprio celular, na cor de destaque do
 * tema, sem imagem no jar e sem texto preso a um idioma (o pouco texto vem das chaves que já existem).
 */
final class NewsArt {
	private static final Color DARK = new Color(0x26305E), CARD = Color.WHITE, SOFT = new Color(0xDDE1EA), SKY = new Color(0x8EC5FF),
		GRASS = new Color(0x5FAE4E), RED = new Color(0xE5484D), GREEN = new Color(0x2FB36A);

	private NewsArt() {
	}

	static void draw(Graphics2D g, WelcomeScreen.NewsPage page, float x, float y, float w, float h, Color accent) {
		g.setStroke(new BasicStroke(1.2f));
		switch (page) {
			case VIDEOCALL -> videocall(g, x, y, w, h, accent);
			case SELFIE -> selfie(g, x, y, w, h, accent);
			case MUSIC_CARD -> musicCard(g, x, y, w, h, accent);
			case FEED -> feed(g, x, y, w, h, accent);
			case MORE -> more(g, x, y, w, h, accent);
		}
	}

	/** Uma paisagem (céu, sol, morro) num retângulo arredondado: o "vídeo". */
	private static void scene(Graphics2D g, float x, float y, float w, float h, float arc) {
		java.awt.Shape old = g.getClip();
		RoundRectangle2D.Float box = new RoundRectangle2D.Float(x, y, w, h, arc, arc);
		g.clip(box);
		g.setPaint(new GradientPaint(0, y, SKY, 0, y + h, new Color(0xD7ECFF)));
		g.fill(box);
		g.setColor(new Color(0xFFE08A));
		g.fill(new Ellipse2D.Float(x + w * 0.68f, y + h * 0.14f, w * 0.16f, w * 0.16f));
		g.setColor(GRASS);
		g.fill(new Ellipse2D.Float(x - w * 0.2f, y + h * 0.62f, w * 0.9f, h * 0.8f));
		g.setColor(GRASS.darker());
		g.fill(new Ellipse2D.Float(x + w * 0.35f, y + h * 0.7f, w * 0.9f, h * 0.8f));
		g.setClip(old);
	}

	/** O boneco: cabeça quadrada e ombros, como o da câmera da frente. */
	private static void doll(Graphics2D g, float cx, float cy, float s) {
		g.setColor(new Color(0x3F6FB5));
		g.fill(new RoundRectangle2D.Float(cx - s * 0.9f, cy + s * 0.55f, s * 1.8f, s * 0.9f, s * 0.3f, s * 0.3f));
		g.setColor(new Color(0xC8946A));
		g.fill(new Rectangle2D.Float(cx - s * 0.5f, cy - s * 0.5f, s, s));
		g.setColor(new Color(0x4A3020));
		g.fill(new Rectangle2D.Float(cx - s * 0.5f, cy - s * 0.5f, s, s * 0.25f));
		g.setColor(Color.WHITE);
		g.fill(new Rectangle2D.Float(cx - s * 0.3f, cy, s * 0.18f, s * 0.12f));
		g.fill(new Rectangle2D.Float(cx + s * 0.12f, cy, s * 0.18f, s * 0.12f));
	}

	private static void videocall(Graphics2D g, float x, float y, float w, float h, Color accent) {
		float bw = Math.min(w * 0.62f, h * 0.62f), bh = Math.min(h, bw * 1.5f), bx = x + (w - bw) / 2f, by = y + (h - bh) / 2f;
		g.setColor(DARK);
		g.fill(new RoundRectangle2D.Float(bx, by, bw, bh, 14, 14));
		scene(g, bx + 4, by + 4, bw - 8, bh - 8, 10);
		// Eu, no canto (o boneco).
		float pw = bw * 0.32f, ph = pw * 1.3f, px = bx + bw - pw - 8, py = by + 8;
		g.setColor(new Color(0x1C2340));
		g.fill(new RoundRectangle2D.Float(px, py, pw, ph, 6, 6));
		doll(g, px + pw / 2f, py + ph * 0.42f, pw * 0.36f);
		g.setColor(Color.WHITE);
		g.draw(new RoundRectangle2D.Float(px, py, pw, ph, 6, 6));
		// Desligar e câmera.
		float r = bw * 0.1f, cy = by + bh - r - 8;
		g.setColor(RED);
		g.fill(new Ellipse2D.Float(bx + bw / 2f + 4, cy - r, 2 * r, 2 * r));
		g.setColor(accent);
		g.fill(new Ellipse2D.Float(bx + bw / 2f - 2 * r - 4, cy - r, 2 * r, 2 * r));
		g.setColor(Color.WHITE);
		float cx = bx + bw / 2f - r - 4;
		g.fill(new RoundRectangle2D.Float(cx - r * 0.55f, cy - r * 0.35f, r * 0.8f, r * 0.7f, 2, 2));
		GeneralPath lens = new GeneralPath();
		lens.moveTo(cx + r * 0.25f, cy);
		lens.lineTo(cx + r * 0.6f, cy - r * 0.3f);
		lens.lineTo(cx + r * 0.6f, cy + r * 0.3f);
		lens.closePath();
		g.fill(lens);
	}

	private static void selfie(Graphics2D g, float x, float y, float w, float h, Color accent) {
		// Os três modos, em pílulas, com o de agora aceso, e o botão de virar embaixo.
		String[] labels = {Lang.t("handyphone.call.mode.back"), Lang.t("handyphone.call.mode.doll"), Lang.t("handyphone.call.real_selfie")};
		float pillH = 22, gap = 8, total = labels.length * pillH + (labels.length - 1) * gap + 18 + 34;
		float py = y + Math.max(0, (h - total) / 2f);
		g.setFont(Ui.font(Font.BOLD, 8.4f));
		for (int i = 0; i < labels.length; i++) {
			boolean on = i == 2;
			g.setColor(on ? accent : CARD);
			g.fill(new RoundRectangle2D.Float(x + 10, py, w - 20, pillH, pillH, pillH));
			g.setColor(on ? Color.WHITE : AppContent.INK);
			Ui.centered(g, AppContent.fit(g, labels[i], w - 40), x + w / 2f, py + pillH / 2f + 3f);
			py += pillH + gap;
		}
		float r = 15, cx = x + w / 2f, cy = py + 10 + r;
		g.setColor(DARK);
		g.fill(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
		g.setColor(Color.WHITE);
		g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(new java.awt.geom.Arc2D.Float(cx - 8, cy - 8, 16, 16, 30, 140, java.awt.geom.Arc2D.OPEN));
		g.draw(new java.awt.geom.Arc2D.Float(cx - 8, cy - 8, 16, 16, 210, 140, java.awt.geom.Arc2D.OPEN));
		arrowHead(g, cx - 7.5f, cy - 3.5f, -1);
		arrowHead(g, cx + 7.5f, cy + 3.5f, 1);
	}

	private static void arrowHead(Graphics2D g, float x, float y, int dir) {
		GeneralPath p = new GeneralPath();
		p.moveTo(x - 2.5f, y - dir * 2.5f);
		p.lineTo(x, y + dir * 0.5f);
		p.lineTo(x + 2.5f, y - dir * 2.5f);
		g.draw(p);
	}

	private static void musicCard(Graphics2D g, float x, float y, float w, float h, Color accent) {
		// O celular (de lado, com as teclas de volume) e o cartão "tocando agora" ao lado, com o × no canto.
		float ph = Math.min(h, 120), pw = ph * 0.42f, px = x + 10, py = y + (h - ph) / 2f;
		g.setColor(DARK);
		g.fill(new RoundRectangle2D.Float(px, py, pw, ph, 10, 10));
		g.setPaint(new GradientPaint(0, py, accent.brighter(), 0, py + ph, accent));
		g.fill(new RoundRectangle2D.Float(px + 4, py + 6, pw - 8, ph - 12, 5, 5));
		g.setColor(new Color(0x9AA1B5));
		g.fill(new RoundRectangle2D.Float(px + pw, py + ph * 0.22f, 3, ph * 0.12f, 2, 2));
		g.fill(new RoundRectangle2D.Float(px + pw, py + ph * 0.37f, 3, ph * 0.12f, 2, 2));
		float cw = w - pw - 34, chh = Math.min(64, ph * 0.6f), cx = px + pw + 14, cy = py + (ph - chh) / 2f;
		g.setColor(CARD);
		g.fill(new RoundRectangle2D.Float(cx, cy, cw, chh, 10, 10));
		float d = Math.min(chh - 18, cw * 0.36f), dy = cy + (chh - d) / 2f, bx = cx + d + 14, bw = cx + cw - 12 - bx;
		g.setColor(new Color(0x2B2B2B));
		g.fill(new Ellipse2D.Float(cx + 8, dy, d, d));
		g.setColor(new Color(0x7BC74D));
		g.fill(new Ellipse2D.Float(cx + 8 + d * 0.35f, dy + d * 0.35f, d * 0.3f, d * 0.3f));
		g.setColor(SOFT);
		g.fill(new RoundRectangle2D.Float(bx, cy + 16, bw, 6, 6, 6));
		g.fill(new RoundRectangle2D.Float(bx, cy + 27, bw * 0.6f, 5, 5, 5));
		g.setColor(accent);
		g.fill(new RoundRectangle2D.Float(bx, cy + chh - 16, bw * 0.7f, 3, 3, 3));
		// O ×, destacado.
		float xr = 8, xx = cx + cw - 4, xy = cy + 4;
		g.setColor(RED);
		g.fill(new Ellipse2D.Float(xx - xr, xy - xr, 2 * xr, 2 * xr));
		g.setColor(Color.WHITE);
		g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(new Line2D.Float(xx - 3, xy - 3, xx + 3, xy + 3));
		g.draw(new Line2D.Float(xx + 3, xy - 3, xx - 3, xy + 3));
	}

	private static void feed(Graphics2D g, float x, float y, float w, float h, Color accent) {
		float cw = w - 24, cx = x + 12, ch = Math.min(h - 26, cw * 0.82f), cy = y + 24;
		g.setColor(CARD);
		g.fill(new RoundRectangle2D.Float(cx, cy, cw, ch, 10, 10));
		g.setColor(accent);
		g.fill(new Ellipse2D.Float(cx + 7, cy + 6, 11, 11));
		g.setColor(SOFT);
		g.fill(new RoundRectangle2D.Float(cx + 22, cy + 9, cw * 0.35f, 5, 5, 5));
		scene(g, cx, cy + 22, cw, ch - 40, 0);
		g.setColor(new Color(0xFF7B72));
		heart(g, cx + 14, cy + ch - 9, 5);
		// "Nova" chegando no alto, com a seta.
		float pw = Math.min(cw * 0.6f, 90), px = x + (w - pw) / 2f, py = y + 2;
		g.setColor(accent);
		g.fill(new RoundRectangle2D.Float(px, py, pw, 16, 16, 16));
		g.setColor(Color.WHITE);
		g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		float ax = px + 12, ay = py + 8;
		g.draw(new Line2D.Float(ax, ay + 4, ax, ay - 4));
		arrowHead(g, ax, ay - 3.5f, -1);
		g.fill(new RoundRectangle2D.Float(px + 22, py + 6, pw - 32, 4, 4, 4));
	}

	private static void heart(Graphics2D g, float cx, float cy, float r) {
		GeneralPath p = new GeneralPath();
		p.moveTo(cx, cy + r);
		p.curveTo(cx - r * 2, cy - r * 0.2f, cx - r * 0.8f, cy - r * 1.6f, cx, cy - r * 0.5f);
		p.curveTo(cx + r * 0.8f, cy - r * 1.6f, cx + r * 2, cy - r * 0.2f, cx, cy + r);
		g.fill(p);
	}

	private static void more(Graphics2D g, float x, float y, float w, float h, Color accent) {
		// Três linhas com visto: tradução, opção do servidor, correções.
		float rh = 26, gap = 8, total = 3 * rh + 2 * gap, ry = y + Math.max(0, (h - total) / 2f);
		for (int i = 0; i < 3; i++) {
			g.setColor(CARD);
			g.fill(new RoundRectangle2D.Float(x + 10, ry, w - 20, rh, 10, 10));
			g.setColor(i == 0 ? accent : i == 1 ? new Color(0x4C9AFF) : GREEN);
			g.fill(new Ellipse2D.Float(x + 17, ry + 6, 14, 14));
			g.setColor(Color.WHITE);
			g.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			GeneralPath check = new GeneralPath();
			check.moveTo(x + 20.5f, ry + 13);
			check.lineTo(x + 23.5f, ry + 16);
			check.lineTo(x + 28, ry + 10);
			g.draw(check);
			g.setColor(SOFT);
			g.fill(new RoundRectangle2D.Float(x + 38, ry + 10, (w - 60) * (i == 1 ? 0.75f : i == 2 ? 0.55f : 0.9f), 6, 6, 6));
			ry += rh + gap;
		}
	}
}
