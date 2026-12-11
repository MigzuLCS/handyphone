package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.net.PhonePayloads;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;

/**
 * O miolo de um app visto de fora (1.7, {@link PhoneOS#renderStill(String, int, float)}): um desenho genérico no lugar do conteúdo, para os
 * outros saberem o que a pessoa está fazendo sem ver nada dela. Câmera: um visor com um morro e o céu (gravando: ponto vermelho e o botão
 * de parar); mensagens: balões sem texto; mapa: um mapa inventado com um alfinete; scroll.in: publicações com fotos inventadas. Nenhum texto.
 */
final class StillContent extends AppContent {
	private final int activity;

	StillContent(int activity) {
		this.activity = activity;
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		java.awt.Shape clip = g.getClip();
		g.clip(new Rectangle2D.Float(x, y, w, h));
		switch (activity) {
			case PhonePayloads.ACTIVITY_CAMERA, PhonePayloads.ACTIVITY_RECORDING -> camera(g, x, y, w, h,
				activity == PhonePayloads.ACTIVITY_RECORDING);
			case PhonePayloads.ACTIVITY_MESSAGES -> messages(g, x, y, w, h, accent);
			case PhonePayloads.ACTIVITY_MAP -> map(g, x, y, w, h, accent);
			case PhonePayloads.ACTIVITY_FEED -> feed(g, x, y, w, h);
			default -> {
			}
		}
		g.setClip(clip);
	}

	private static void camera(Graphics2D g, float x, float y, float w, float h, boolean recording) {
		g.setColor(new Color(0x0B0B0E));
		g.fill(new Rectangle2D.Float(x, y, w, h));
		float vh = h * 0.74f;
		// Visor: céu, sol, morros de blocos.
		g.setPaint(new GradientPaint(0, y, new Color(0x5FB2F2), 0, y + vh, new Color(0xCDEBFF)));
		g.fill(new Rectangle2D.Float(x, y, w, vh));
		g.setColor(new Color(255, 240, 170));
		g.fill(new Ellipse2D.Float(x + w * 0.68f, y + vh * 0.14f, w * 0.14f, w * 0.14f));
		Path2D back = new Path2D.Float();
		back.moveTo(x, y + vh * 0.62f);
		back.curveTo(x + w * 0.3f, y + vh * 0.48f, x + w * 0.55f, y + vh * 0.7f, x + w, y + vh * 0.55f);
		back.lineTo(x + w, y + vh);
		back.lineTo(x, y + vh);
		back.closePath();
		g.setColor(new Color(0x7DBF5A));
		g.fill(back);
		Path2D front = new Path2D.Float();
		front.moveTo(x, y + vh * 0.8f);
		front.curveTo(x + w * 0.35f, y + vh * 0.7f, x + w * 0.7f, y + vh * 0.86f, x + w, y + vh * 0.76f);
		front.lineTo(x + w, y + vh);
		front.lineTo(x, y + vh);
		front.closePath();
		g.setColor(new Color(0x4E9A35));
		g.fill(front);
		// Grade de terços, bem leve.
		g.setColor(new Color(255, 255, 255, 70));
		g.setStroke(new BasicStroke(0.6f));
		for (int i = 1; i < 3; i++) {
			g.draw(new Line2D.Float(x + w * i / 3f, y, x + w * i / 3f, y + vh));
			g.draw(new Line2D.Float(x, y + vh * i / 3f, x + w, y + vh * i / 3f));
		}
		if (recording) {
			g.setColor(new Color(0xE53935));
			g.fill(new Ellipse2D.Float(x + 10, y + 10, 11, 11));
		}
		// Disparador.
		float cx = x + w / 2f, cy = y + vh + (h - vh) / 2f, r = Math.min(20f, (h - vh) * 0.32f);
		g.setColor(Color.WHITE);
		g.setStroke(new BasicStroke(2.4f));
		g.draw(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
		if (recording) {
			g.setColor(new Color(0xE53935));
			float q = r * 0.75f;
			g.fill(new RoundRectangle2D.Float(cx - q / 2f, cy - q / 2f, q, q, 4, 4));
		} else {
			float in = r - 3.5f;
			g.fill(new Ellipse2D.Float(cx - in, cy - in, 2 * in, 2 * in));
		}
	}

	private static void messages(Graphics2D g, float x, float y, float w, float h, Color accent) {
		g.setColor(new Color(0xF2F3F7));
		g.fill(new Rectangle2D.Float(x, y, w, h));
		// Balões alternados, de larguras diferentes, só com "linhas" claras no lugar do texto.
		float[][] bubbles = {{0, 0.62f, 1}, {1, 0.48f, 1}, {0, 0.7f, 2}, {1, 0.4f, 1}, {1, 0.58f, 2}, {0, 0.5f, 1}, {1, 0.66f, 1}};
		float by = y + 12f;
		Color mine = accent, theirs = new Color(0xDCDFE6);
		for (float[] b : bubbles) {
			boolean own = b[0] == 1;
			float bw = (w - 24) * b[1], lines = b[2], bh = 9f + lines * 8f;
			if (by + bh > y + h - 34) {
				break;
			}
			float bx = own ? x + w - 10 - bw : x + 10;
			g.setColor(own ? mine : theirs);
			g.fill(new RoundRectangle2D.Float(bx, by, bw, bh, 12, 12));
			g.setColor(own ? new Color(255, 255, 255, 120) : new Color(0, 0, 0, 30));
			for (int i = 0; i < lines; i++) {
				float lw = (bw - 16) * (i == lines - 1 && lines > 1 ? 0.6f : 1f);
				g.fill(new RoundRectangle2D.Float(bx + 8, by + 6.5f + i * 8f, lw, 3.4f, 3.4f, 3.4f));
			}
			by += bh + 7f;
		}
		// Campo de digitar.
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(x + 8, y + h - 28, w - 40, 20, 20, 20));
		g.setColor(mine);
		g.fill(new Ellipse2D.Float(x + w - 28, y + h - 28, 20, 20));
	}

	/** scroll.in: publicações em sequência, cada uma com a bolinha do autor, uma "foto" de paisagem inventada e as linhas de curtir. */
	private static void feed(Graphics2D g, float x, float y, float w, float h) {
		g.setColor(new Color(0xFAFAFA));
		g.fill(new Rectangle2D.Float(x, y, w, h));
		Color red = new Color(0xD32F2F);
		// Cores das "fotos": dia, pôr do sol, noite.
		Color[][] skies = {{new Color(0x6CB8F0), new Color(0xD5EEFF), new Color(0x5DA544)}, {new Color(0xF08A5D), new Color(0xFFD59A), new Color(0x8A6A4F)},
			{new Color(0x27306B), new Color(0x5A5FA8), new Color(0x2E4A3A)}};
		float py = y + 8;
		for (int i = 0; py < y + h; i++) {
			// Cabeçalho: bolinha e duas linhas no lugar do nome.
			g.setColor(i % 2 == 0 ? new Color(0xFFB3AC) : new Color(0xB9C6E8));
			g.fill(new Ellipse2D.Float(x + 8, py, 14, 14));
			g.setColor(new Color(0, 0, 0, 60));
			g.fill(new RoundRectangle2D.Float(x + 27, py + 3, w * 0.32f, 3.6f, 3.6f, 3.6f));
			g.setColor(new Color(0, 0, 0, 28));
			g.fill(new RoundRectangle2D.Float(x + 27, py + 9, w * 0.2f, 3f, 3f, 3f));
			py += 19;
			// A foto (quadrada).
			Color[] c = skies[i % skies.length];
			float ph = w;
			g.setPaint(new GradientPaint(0, py, c[0], 0, py + ph * 0.7f, c[1]));
			g.fill(new Rectangle2D.Float(x, py, w, ph));
			Path2D hill = new Path2D.Float();
			hill.moveTo(x, py + ph * 0.72f);
			hill.curveTo(x + w * 0.3f, py + ph * (0.58f + 0.06f * (i % 2)), x + w * 0.65f, py + ph * 0.8f, x + w, py + ph * 0.66f);
			hill.lineTo(x + w, py + ph);
			hill.lineTo(x, py + ph);
			hill.closePath();
			g.setColor(c[2]);
			g.fill(hill);
			py += ph + 6;
			// Coração (curtido) e a linha da legenda.
			heart(g, x + 14, py + 5, 5.2f, red);
			g.setColor(new Color(0, 0, 0, 45));
			g.fill(new RoundRectangle2D.Float(x + 26, py + 3, w * 0.5f, 3.6f, 3.6f, 3.6f));
			py += 20;
		}
	}

	private static void heart(Graphics2D g, float cx, float cy, float r, Color color) {
		Path2D p = new Path2D.Float();
		p.moveTo(cx, cy + r);
		p.curveTo(cx - r * 1.6f, cy - r * 0.1f, cx - r * 0.9f, cy - r * 1.3f, cx, cy - r * 0.45f);
		p.curveTo(cx + r * 0.9f, cy - r * 1.3f, cx + r * 1.6f, cy - r * 0.1f, cx, cy + r);
		p.closePath();
		g.setColor(color);
		g.fill(p);
	}

	private static void map(Graphics2D g, float x, float y, float w, float h, Color accent) {
		g.setColor(new Color(0xD6EBBE));
		g.fill(new Rectangle2D.Float(x, y, w, h));
		// Água, floresta e um caminho.
		g.setColor(new Color(0x9FD0F0));
		Path2D water = new Path2D.Float();
		water.moveTo(x + w * 0.55f, y);
		water.curveTo(x + w * 0.62f, y + h * 0.25f, x + w * 0.9f, y + h * 0.3f, x + w, y + h * 0.28f);
		water.lineTo(x + w, y);
		water.closePath();
		g.fill(water);
		g.fill(new Ellipse2D.Float(x + w * 0.05f, y + h * 0.66f, w * 0.34f, h * 0.18f));
		g.setColor(new Color(0xA9D48A));
		g.fill(new Ellipse2D.Float(x + w * 0.08f, y + h * 0.12f, w * 0.4f, h * 0.22f));
		g.fill(new Ellipse2D.Float(x + w * 0.58f, y + h * 0.6f, w * 0.36f, h * 0.24f));
		g.setColor(new Color(0, 0, 0, 22));
		g.setStroke(new BasicStroke(0.6f));
		for (float gx = x + 16; gx < x + w; gx += 32) {
			g.draw(new Line2D.Float(gx, y, gx, y + h));
		}
		for (float gy = y + 16; gy < y + h; gy += 32) {
			g.draw(new Line2D.Float(x, gy, x + w, gy));
		}
		g.setColor(new Color(0xFFF7E0));
		g.setStroke(new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		Path2D road = new Path2D.Float();
		road.moveTo(x - 4, y + h * 0.48f);
		road.curveTo(x + w * 0.3f, y + h * 0.4f, x + w * 0.5f, y + h * 0.58f, x + w + 4, y + h * 0.46f);
		g.draw(road);
		// O alfinete no meio.
		float px = x + w / 2f, py = y + h * 0.5f;
		java.awt.geom.AffineTransform t = g.getTransform();
		g.translate(px - 17 * 1.4f, py - 28 * 1.4f);
		g.scale(1.4f, 1.4f);
		Ui.glyph(g, "map", accent, Color.WHITE);
		g.setTransform(t);
	}
}
