package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Papéis de parede prontos (1.5): cada um é desenhado com as cores do tema em uso, para combinar com a moldura e os ícones. O
 * padrão ({@link #DEFAULT}, id vazio) é o desenho de sempre de cada tema, que continua no próprio tema (pixel a pixel igual).
 * Também mora aqui o enfeite de Natal (neve e pisca-pisca), que só aparece em dezembro ({@link Season}).
 * <p>
 * Estilo dos ícones: blocos (pixel), sem marca de terceiros. Tudo em coordenadas lógicas da face; o tema guarda a imagem pronta.
 */
final class Wallpapers {
	private Wallpapers() {
	}

	static final String DEFAULT = "", BLOCKS = "blocks", HILLS = "hills", PLAIN = "plain", CHRISTMAS = "christmas", PHOTO = "photo";
	/** Escolhas que só existem no arquivo: "auto" = o do tema (e o de Natal em dezembro; quem nunca escolheu), "theme" = o do tema sempre. */
	static final String AUTO = "auto", THEME = "theme";

	/** Os papéis de parede de sempre, na ordem da lista dos Ajustes (o de Natal só entra em dezembro). */
	static final List<String> IDS = List.of(DEFAULT, HILLS, BLOCKS, PLAIN);

	/** Cores de um tema: céu (cima, baixo), três tons de terreno (claro a escuro), mosaico, cor lisa e o "sol". */
	record Palette(int skyTop, int skyBottom, int[] ground, int[] mosaic, int plain, int sun) {
	}

	private static final Map<String, Palette> PALETTES = Map.of(
		"retro", new Palette(0xFFE27A, 0xF9A30F, new int[] {0xE07A00, 0xB45300, 0x7A3200},
			new int[] {0xFFD23A, 0xFBB828, 0xF9A30F, 0xE8890A, 0xD86A00}, 0xE8890A, 0xFFF4C2),
		"aero", new Palette(0x0A3C8E, 0x3FA9E6, new int[] {0x1C7FD6, 0x0F5BAE, 0x073A80},
			new int[] {0x062E7A, 0x0E4C9E, 0x1866BE, 0x1C7FD6, 0x3FA9E6}, 0x0E4C9E, 0xD8F3FF),
		"flat", new Palette(0x6FAFAE, 0xC6CFBE, new int[] {0x4A8C94, 0x2B3A52, 0x1A2436},
			new int[] {0x5A9A9C, 0x649FA0, 0x6FAFAE, 0x7DAFA6, 0x8DB0A2}, 0x5E9C9C, 0xF3E6C8),
		"modern", new Palette(0x0B1026, 0x3A1258, new int[] {0x5B2A86, 0x3A1A60, 0x1A0F33},
			new int[] {0x1A1F5C, 0x3A1A7A, 0x5A1670, 0x7A2A4A, 0x2A2F8A}, 0x161338, 0xFFC53D));

	static Palette palette(String themeId) {
		return PALETTES.getOrDefault(themeId, PALETTES.get("flat"));
	}

	/**
	 * Desenha o papel de parede {@code id} cobrindo a face inteira. Devolve false para o padrão (o tema desenha o seu) ou um id
	 * desconhecido (arquivo de outra versão: fica o padrão, sem reescrever o arquivo).
	 */
	static boolean paint(Graphics2D g, String themeId, String id, java.awt.image.BufferedImage photo, float sx, float sy, float sw, float sh,
		float faceW, float faceH) {
		Palette p = palette(themeId);
		if (id != null && id.startsWith(PHOTO)) {
			if (photo == null) {
				return false;
			}
			photo(g, photo, sx, sy, sw, sh, faceW, faceH);
			return true;
		}
		// Blocos com bordas retas, como os ícones (sem suavizar as quinas).
		g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_OFF);
		switch (id == null ? DEFAULT : id) {
			case HILLS -> hills(g, p, sx, sy, sw, sh, faceW, faceH);
			case BLOCKS -> blocks(g, p, sx, sy, sw, sh, faceW, faceH);
			case PLAIN -> {
				Color c = new Color(p.plain);
				g.setPaint(new GradientPaint(0, sy, Ui.shade(c, 1.08f), 0, sy + sh, Ui.shade(c, 0.86f)));
				g.fill(new Rectangle2D.Float(0, 0, faceW, faceH));
			}
			case CHRISTMAS -> christmas(g, p, sx, sy, sw, sh, faceW, faceH);
			default -> {
				g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
				return false;
			}
		}
		return true;
	}

	// ------------------------------------------------------------------ foto da galeria

	/** A foto cobrindo a tela (corta o que sobra, centrada), um pouco escurecida para os nomes dos ícones aparecerem. */
	private static void photo(Graphics2D g, java.awt.image.BufferedImage img, float sx, float sy, float sw, float sh, float faceW, float faceH) {
		g.setColor(Color.BLACK);
		g.fill(new Rectangle2D.Float(0, 0, faceW, faceH));
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		float scale = Math.max(sw / img.getWidth(), sh / img.getHeight());
		float w = img.getWidth() * scale, h = img.getHeight() * scale;
		java.awt.Shape clip = g.getClip();
		g.clip(new Rectangle2D.Float(sx, sy, sw, sh));
		g.drawImage(img, Math.round(sx + (sw - w) / 2f), Math.round(sy + (sh - h) / 2f), Math.round(w), Math.round(h), null);
		// Escurece mais em cima (barra de status) e embaixo (dock), menos no meio.
		g.setPaint(new java.awt.LinearGradientPaint(0, sy, 0, sy + sh, new float[] {0f, 0.25f, 0.7f, 1f},
			new Color[] {new Color(0, 0, 0, 90), new Color(0, 0, 0, 35), new Color(0, 0, 0, 35), new Color(0, 0, 0, 110)}));
		g.fill(new Rectangle2D.Float(sx, sy, sw, sh));
		g.setClip(clip);
	}

	// ------------------------------------------------------------------ paisagem de blocos

	private static void hills(Graphics2D g, Palette p, float sx, float sy, float sw, float sh, float faceW, float faceH) {
		g.setPaint(new GradientPaint(0, sy, new Color(p.skyTop), 0, sy + sh * 0.7f, new Color(p.skyBottom)));
		g.fill(new Rectangle2D.Float(0, 0, faceW, faceH));
		float b = 6f; // lado de um bloco
		// Sol (ou lua) de blocos, com um halo em degraus.
		float cx = sx + sw * 0.7f, cy = sy + sh * 0.3f;
		disc(g, cx, cy, 3.8f, b, Ui.alpha(new Color(p.sun), 55));
		disc(g, cx, cy, 2.2f, b, new Color(p.sun));
		// Três camadas de morros em degraus: a de trás mais clara e mais alta.
		Random r = new Random(11);
		for (int layer = 0; layer < 3; layer++) {
			Color c = new Color(p.ground[layer]);
			float base = sy + sh * (0.62f + layer * 0.11f);
			int cols = (int) Math.ceil(faceW / b) + 1;
			double phase = r.nextDouble() * 6;
			for (int i = 0; i < cols; i++) {
				double wave = Math.sin(i * (0.16 + layer * 0.05) + phase) * (4 - layer) + Math.sin(i * 0.37 + phase * 2) * 1.6;
				int rows = (int) Math.round(wave);
				float top = base - rows * b;
				g.setColor(c);
				g.fill(new Rectangle2D.Float(i * b, top, b, faceH - top));
				// Uma fileira mais clara no alto de cada coluna (a "grama").
				g.setColor(Ui.shade(c, 1.18f));
				g.fill(new Rectangle2D.Float(i * b, top, b, b * 0.5f));
			}
		}
	}

	/** Disco feito de blocos de lado {@code b}, raio em blocos. */
	private static void disc(Graphics2D g, float cx, float cy, float radius, float b, Color c) {
		g.setColor(c);
		int n = (int) Math.ceil(radius);
		for (int x = -n; x <= n; x++) {
			for (int y = -n; y <= n; y++) {
				if (x * x + y * y <= radius * radius) {
					g.fill(new Rectangle2D.Float(cx + x * b - b / 2f, cy + y * b - b / 2f, b, b));
				}
			}
		}
	}

	// ------------------------------------------------------------------ mosaico

	private static void blocks(Graphics2D g, Palette p, float sx, float sy, float sw, float sh, float faceW, float faceH) {
		float b = 12f;
		Random r = new Random(5);
		int cols = (int) Math.ceil(faceW / b), rows = (int) Math.ceil(faceH / b);
		for (int j = 0; j < rows; j++) {
			for (int i = 0; i < cols; i++) {
				// Diagonal: do primeiro tom ao último, com um sorteio de um tom para o lado (textura de bloco).
				float t = (i / (float) cols + j / (float) rows) / 2f;
				int k = Math.max(0, Math.min(p.mosaic.length - 1, Math.round(t * (p.mosaic.length - 1) + (r.nextFloat() - 0.5f) * 1.6f)));
				Color c = new Color(p.mosaic[k]);
				float x = i * b, y = j * b;
				g.setColor(c);
				g.fill(new Rectangle2D.Float(x, y, b, b));
				// Bisel de um pixel do bloco: claro em cima e à esquerda, escuro embaixo e à direita.
				float e = b / 8f;
				g.setColor(Ui.shade(c, 1.06f));
				g.fill(new Rectangle2D.Float(x, y, b, e));
				g.fill(new Rectangle2D.Float(x, y, e, b));
				g.setColor(Ui.shade(c, 0.92f));
				g.fill(new Rectangle2D.Float(x, y + b - e, b, e));
				g.fill(new Rectangle2D.Float(x + b - e, y, e, b));
			}
		}
	}

	// ------------------------------------------------------------------ Natal

	// Neve ao luar: só a beirada de cima é branca; o corpo é azulado, para os nomes dos ícones (brancos) e o aviso do bloqueio aparecerem.
	private static final int SNOW = 0xDCE7F7, SNOW_BODY = 0x7F97C0, SNOW_DEEP = 0x56698F;
	private static final int[] LIGHTS = {0xE53935, 0xFFC53D, 0x42A5F5, 0x43C46A};

	private static void christmas(Graphics2D g, Palette p, float sx, float sy, float sw, float sh, float faceW, float faceH) {
		// Noite azul com um pouco da cor do tema.
		Color top = mix(new Color(0x0A1430), new Color(p.skyTop), 0.08f), bottom = mix(new Color(0x24406E), new Color(p.skyBottom), 0.1f);
		g.setPaint(new GradientPaint(0, sy, top, 0, sy + sh * 0.8f, bottom));
		g.fill(new Rectangle2D.Float(0, 0, faceW, faceH));
		float b = 4f;
		Random r = new Random(25);
		// Estrelas: blocos pequenos, algumas em cruz.
		for (int i = 0; i < 26; i++) {
			float x = sx + r.nextFloat() * sw, y = sy + 14 + r.nextFloat() * sh * 0.5f;
			x = Math.round(x / b) * b;
			y = Math.round(y / b) * b;
			int a = 120 + r.nextInt(120);
			g.setColor(new Color(255, 255, 255, a));
			g.fill(new Rectangle2D.Float(x, y, b * 0.6f, b * 0.6f));
			if (i % 6 == 0) {
				g.setColor(new Color(255, 255, 255, a / 2));
				g.fill(new Rectangle2D.Float(x - b * 0.6f, y, b * 0.6f, b * 0.6f));
				g.fill(new Rectangle2D.Float(x + b * 0.6f, y, b * 0.6f, b * 0.6f));
				g.fill(new Rectangle2D.Float(x, y - b * 0.6f, b * 0.6f, b * 0.6f));
				g.fill(new Rectangle2D.Float(x, y + b * 0.6f, b * 0.6f, b * 0.6f));
			}
		}
		// Lua de blocos, no meio da tela à direita (longe do relógio do bloqueio e da barra de status).
		float mx = sx + sw * 0.8f, my = sy + sh * 0.5f;
		disc(g, mx, my, 2.8f, b, new Color(0xF4F0DC));
		disc(g, mx + b * 1.4f, my - b * 1.1f, 2.3f, b, mix(top, bottom, 0.5f));

		// Chão de neve em degraus.
		float ground = sy + sh * 0.8f;
		int cols = (int) Math.ceil(faceW / b) + 1;
		for (int i = 0; i < cols; i++) {
			int rows = (int) Math.round(Math.sin(i * 0.12) * 2 + Math.sin(i * 0.31 + 1) * 1.2);
			float t0 = ground - rows * b;
			g.setPaint(new GradientPaint(0, ground, new Color(SNOW_BODY), 0, faceH, new Color(SNOW_DEEP)));
			g.fill(new Rectangle2D.Float(i * b, t0, b, faceH - t0));
			g.setColor(new Color(SNOW));
			g.fill(new Rectangle2D.Float(i * b, t0, b, b * 1.5f));
		}
		// Pinheiros: dois pequenos atrás e um grande com estrela e luzes.
		tree(g, sx + sw * 0.16f, ground + b, b, 7, false, r);
		tree(g, sx + sw * 0.84f, ground + b * 0.5f, b, 8, false, r);
		tree(g, sx + sw * 0.52f, ground + b * 2, b * 1.25f, 11, true, r);
	}

	/** Pinheiro de blocos com {@code tiers} fileiras (a ponta no alto), base em {@code baseY}. */
	private static void tree(Graphics2D g, float cx, float baseY, float b, int tiers, boolean dressed, Random r) {
		Color dark = new Color(0x14502A), mid = new Color(0x1E6B3A), light = new Color(0x2E8B4A);
		// Tronco.
		g.setColor(new Color(0x5A3A1E));
		g.fill(new Rectangle2D.Float(cx - b, baseY - b * 2, b * 2, b * 2));
		// Copa: larguras de cima para baixo em três andares, cada um começando um pouco mais largo (1,3,5 / 3,5,7 / 5,7,9).
		int[] widths = new int[tiers];
		int per = Math.max(1, tiers / 3);
		for (int i = 0; i < tiers; i++) {
			int floor = Math.min(2, i / per), inFloor = i - floor * per;
			widths[i] = 1 + 2 * (inFloor + floor);
		}
		float topY = baseY - b * 2 - tiers * b;
		for (int i = 0; i < tiers; i++) {
			int w = widths[i];
			float rowY = topY + i * b, left = cx - w * b / 2f;
			for (int k = 0; k < w; k++) {
				g.setColor(k < w / 3 ? light : k >= w - w / 3 ? dark : mid);
				g.fill(new Rectangle2D.Float(left + k * b, rowY, b, b));
			}
			// Neve no alto de cada andar (a fileira que começa um andar é mais estreita que a de cima).
			if (i == 0 || w < widths[i - 1]) {
				g.setColor(new Color(255, 255, 255, 190));
				g.fill(new Rectangle2D.Float(left, rowY, w * b * 0.55f, b * 0.45f));
			}
			if (dressed && i % 2 == 1 && w >= 3) {
				// Luzes nas pontas e uma perto do meio, nas fileiras alternadas.
				int[] spots = {0, w - 1, w / 2 + (i % 4 == 1 ? 1 : -1)};
				for (int s2 = 0; s2 < spots.length; s2++) {
					int k = Math.max(0, Math.min(w - 1, spots[s2]));
					g.setColor(new Color(LIGHTS[(i + s2) % LIGHTS.length]));
					g.fill(new Rectangle2D.Float(left + k * b + b * 0.2f, rowY + b * 0.25f, b * 0.6f, b * 0.6f));
				}
			}
		}
		if (dressed) {
			// Estrela de blocos dourada no alto.
			Color gold = new Color(0xFFD23A);
			g.setColor(Ui.alpha(gold, 70));
			g.fill(new Rectangle2D.Float(cx - b * 1.5f, topY - b * 2.5f, b * 3, b * 3));
			g.setColor(gold);
			g.fill(new Rectangle2D.Float(cx - b / 2f, topY - b * 2f, b, b * 2));
			g.fill(new Rectangle2D.Float(cx - b * 1f, topY - b * 1.5f, b * 2, b));
		}
	}

	// ------------------------------------------------------------------ enfeites de dezembro (por cima do papel de parede)

	/** Flocos caindo: blocos brancos pequenos. Desenhados entre o papel de parede e os ícones. {@code time} em segundos. */
	static void snow(Graphics2D g, double time, float sx, float sy, float sw, float sh, float alpha) {
		if (alpha <= 0.01f) {
			return;
		}
		Random r = new Random(41);
		for (int i = 0; i < 42; i++) {
			float size = 1.6f + r.nextFloat() * 1.8f;
			float speed = 9f + r.nextFloat() * 14f + size * 3f;
			float x0 = r.nextFloat() * sw, y0 = r.nextFloat() * sh, sway = 2f + r.nextFloat() * 5f, freq = 0.4f + r.nextFloat() * 0.6f;
			float y = (float) ((y0 + time * speed) % (sh + 10)) - 5;
			float x = x0 + (float) Math.sin(time * freq + i) * sway;
			x = ((x % sw) + sw) % sw;
			int a = Math.round((150 + 90 * (size - 1.6f) / 1.8f) * alpha);
			g.setColor(new Color(255, 255, 255, Math.max(0, Math.min(255, a))));
			g.fill(new Rectangle2D.Float(sx + x, sy + y, size, size));
		}
	}

	/** Pisca-pisca pendurado logo abaixo da barra de status, de lado a lado. */
	static void garland(Graphics2D g, float x0, float y, float w, float alpha) {
		if (alpha <= 0.01f) {
			return;
		}
		int a = Math.round(255 * alpha);
		int sags = Math.max(2, Math.round(w / 70f));
		float seg = w / sags, sag = 5f;
		Path2D wire = new Path2D.Float();
		wire.moveTo(x0, y);
		for (int s = 0; s < sags; s++) {
			float a0 = x0 + s * seg;
			wire.quadTo(a0 + seg / 2f, y + sag * 2, a0 + seg, y);
		}
		g.setStroke(new BasicStroke(0.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(new Color(0x1E, 0x5A, 0x32, a));
		g.draw(wire);
		int bulbs = Math.round(w / 13f);
		for (int i = 1; i < bulbs; i++) {
			float x = x0 + w * i / bulbs;
			// Altura do fio nesse ponto (parábola de cada arco).
			float u = ((x - x0) % seg) / seg;
			float by = y + sag * 4 * u * (1 - u);
			Color c = new Color(LIGHTS[i % LIGHTS.length]);
			g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.round(70 * alpha)));
			g.fill(new Ellipse2D.Float(x - 3.2f, by - 0.6f, 6.4f, 6.8f));
			g.setColor(new Color(0x2A, 0x2A, 0x2A, a));
			g.fill(new Rectangle2D.Float(x - 0.9f, by - 0.4f, 1.8f, 1.2f));
			g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), a));
			g.fill(new Ellipse2D.Float(x - 1.6f, by + 0.6f, 3.2f, 4.2f));
			g.setColor(new Color(255, 255, 255, Math.round(150 * alpha)));
			g.fill(new Ellipse2D.Float(x - 0.9f, by + 1.2f, 1.1f, 1.4f));
		}
	}

	private static Color mix(Color a, Color b, float t) {
		return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t), Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
			Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
	}
}
