package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

/**
 * O recorte da foto de perfil (1.5): a foto inteira com um círculo por cima; arrastar move a foto e a roda dá zoom (expandido). Na mão, os botões
 * "−", "+" e as setas fazem o mesmo. O resultado é um quadrado em pixels da foto, que o servidor recorta de novo a partir da foto guardada.
 * <p>
 * Chaves: {@code crop:zoom_out|zoom_in|left|up|down|right|use|cancel}.
 */
final class AvatarCropper {
	private final AppContent host;
	private long photoId = -1;
	/** Centro do recorte, em pixels da foto, e o zoom (1 = o lado menor da foto inteiro no círculo). */
	private float cx = -1, cy = -1, zoom = 1f;
	static final float MAX_ZOOM = 4f, ZOOM_STEP = 1.2f;
	/** Onde o círculo ficou no último desenho (centro e raio), para o arrastar. */
	private float circleX, circleY, circleR;
	private float dragX = Float.NaN, dragY;
	private boolean dragging;

	AvatarCropper(AppContent host) {
		this.host = host;
	}

	void open(long photo) {
		photoId = photo;
		cx = cy = -1;
		zoom = 1f;
		dragging = false;
	}

	long photoId() {
		return photoId;
	}

	/** O quadrado escolhido {x, y, lado}, em pixels da foto; null se a foto ainda não chegou. */
	int[] square(BufferedImage img) {
		if (img == null) {
			return null;
		}
		float side = Math.min(img.getWidth(), img.getHeight()) / zoom;
		clamp(img);
		return new int[] {Math.round(cx - side / 2f), Math.round(cy - side / 2f), Math.round(side)};
	}

	private void clamp(BufferedImage img) {
		float side = Math.min(img.getWidth(), img.getHeight()) / zoom;
		if (cx < 0) {
			cx = img.getWidth() / 2f;
			cy = img.getHeight() / 2f;
		}
		cx = Math.max(side / 2f, Math.min(img.getWidth() - side / 2f, cx));
		cy = Math.max(side / 2f, Math.min(img.getHeight() - side / 2f, cy));
	}

	/** Roda: zoom em volta do centro do círculo. */
	void scroll(float amount) {
		zoom = Math.max(1f, Math.min(MAX_ZOOM, zoom * (float) Math.pow(ZOOM_STEP, amount)));
	}

	/** Arrastar (expandido): a foto acompanha o dedo. */
	void drag(BufferedImage img, float x, float y) {
		if (img == null || circleR <= 0) {
			return;
		}
		if (!dragging) {
			if (Math.hypot(x - circleX, y - circleY) > circleR * 1.4f) {
				return;
			}
			dragging = true;
			dragX = x;
			dragY = y;
			return;
		}
		float scale = (2 * circleR) / (Math.min(img.getWidth(), img.getHeight()) / zoom);
		cx -= (x - dragX) / scale;
		cy -= (y - dragY) / scale;
		dragX = x;
		dragY = y;
		clamp(img);
	}

	void release() {
		dragging = false;
	}

	/** Mexe um décimo do recorte (botões de seta, para o modo "na mão"). */
	private void nudge(BufferedImage img, int dx, int dy) {
		if (img == null) {
			return;
		}
		float side = Math.min(img.getWidth(), img.getHeight()) / zoom;
		cx += dx * side * 0.1f;
		cy += dy * side * 0.1f;
		clamp(img);
	}

	/**
	 * Desenha a foto, o círculo e os botões.
	 *
	 * @param use chamado com o quadrado escolhido ao tocar em "Usar"
	 */
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent, String title, java.util.function.Consumer<int[]> use,
		Runnable cancel) {
		BufferedImage img = os.data.photos.full(photoId, os.backend, os.time);
		g.setColor(new Color(0x101014));
		g.fill(new Rectangle2D.Float(x, y, w, h));
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 9.6f));
		Ui.text(g, AppContent.fit(g, title, w - 12), x + 8, y + 14);
		float controlsH = 64, areaY = y + 22, areaH = h - 22 - controlsH;
		float r = Math.min(w - 24, areaH - 8) / 2f;
		circleX = x + w / 2f;
		circleY = areaY + areaH / 2f;
		circleR = r;
		if (img == null) {
			g.setColor(new Color(0xB9BCC8));
			g.setFont(Ui.font(Font.PLAIN, 8.2f));
			Ui.centered(g, Lang.t("handyphone.photo.viewer.loading"), circleX, circleY);
		} else {
			clamp(img);
			float side = Math.min(img.getWidth(), img.getHeight()) / zoom;
			float scale = (2 * r) / side;
			java.awt.Shape clip = g.getClip();
			g.clip(new Rectangle2D.Float(x, areaY, w, areaH));
			g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			float ix = circleX - cx * scale, iy = circleY - cy * scale;
			g.drawImage(img, Math.round(ix), Math.round(iy), Math.round(img.getWidth() * scale), Math.round(img.getHeight() * scale), null);
			// Escurece fora do círculo.
			Path2D shade = new Path2D.Float(Path2D.WIND_EVEN_ODD);
			shade.append(new Rectangle2D.Float(x, areaY, w, areaH), false);
			shade.append(new Ellipse2D.Float(circleX - r, circleY - r, 2 * r, 2 * r), false);
			g.setColor(new Color(0, 0, 0, 150));
			g.fill(shade);
			g.setClip(clip);
			g.setColor(Color.WHITE);
			g.setStroke(new BasicStroke(1.4f));
			g.draw(new Ellipse2D.Float(circleX - r, circleY - r, 2 * r, 2 * r));
		}
		// Botões: zoom e setas numa linha, Cancelar e Usar embaixo.
		float by = y + h - controlsH + 6, bs = 18, gap = 4;
		String[][] row = {{"crop:zoom_out", "−"}, {"crop:zoom_in", "+"}, {"crop:left", "←"}, {"crop:up", "↑"}, {"crop:down", "↓"}, {"crop:right", "→"}};
		float rowW = row.length * bs + (row.length - 1) * gap + 8, bx = x + (w - rowW) / 2f;
		for (int i = 0; i < row.length; i++) {
			String key = row[i][0];
			float px = bx + i * (bs + gap) + (i >= 2 ? 8 : 0);
			Runnable act = switch (key) {
				case "crop:zoom_out" -> () -> scroll(-1);
				case "crop:zoom_in" -> () -> scroll(1);
				case "crop:left" -> () -> nudge(img, -1, 0);
				case "crop:right" -> () -> nudge(img, 1, 0);
				case "crop:up" -> () -> nudge(img, 0, -1);
				default -> () -> nudge(img, 0, 1);
			};
			boolean down = host.hit(key, px, by, bs, bs, PhoneSound.BUTTON, act);
			g.setColor(down ? new Color(0x5B6170) : new Color(0x3A3E48));
			g.fill(new Ellipse2D.Float(px, by, bs, bs));
			g.setColor(Color.WHITE);
			g.setFont(Ui.font(Font.BOLD, 10f));
			Ui.centered(g, row[i][1], px + bs / 2f, by + bs / 2f + 3.6f);
		}
		float bw = (w - 18) / 2f, by2 = y + h - 30;
		host.button(g, "crop:cancel", Lang.t("handyphone.cancel"), x + 6, by2, bw, 22, new Color(0x5B6170), cancel);
		host.button(g, "crop:use", Lang.t("handyphone.avatar.use"), x + 12 + bw, by2, bw, 22, accent, () -> {
			int[] sq = square(img);
			if (sq != null) {
				use.accept(sq);
			}
		});
	}
}
