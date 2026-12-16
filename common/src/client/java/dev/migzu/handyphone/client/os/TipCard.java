package dev.migzu.handyphone.client.os;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Dica de primeira vez de um app (1.8.1): um cartão curto no pé da tela com o que fica escondido naquele app (no máximo 2 itens). Aparece
 * uma vez por app ({@code tipsSeen} no handyphone.json), some ao tocar em qualquer lugar ou ao voltar, e respeita Ajustes > "Dicas na
 * tela". Os mesmos textos são os capítulos do tour ({@link #items}).
 * <p>
 * Chaves das áreas: {@code tip:ok}, {@code scrim}.
 */
final class TipCard extends ConfirmDialog {
	/** Os apps com dica (e os capítulos do tour depois da tela inicial), na ordem do tour. */
	static final List<String> APPS = List.of("messages", "contacts", "phone", "camera", "gallery", "feed", "map", "music", "settings");
	/** Quantos itens cada dica tem (chaves {@code handyphone.tip.<app>.1} e {@code .2}). */
	private static final int MAX_ITEMS = 2;

	private final String appId;
	private final Color c1, c2;

	TipCard(String appId, Color c1, Color c2, Runnable onClose) {
		super(Lang.t("handyphone.tip.title"), "", Lang.t("handyphone.tip.ok"), false, null, onClose, onClose);
		this.appId = appId;
		this.c1 = c1;
		this.c2 = c2;
	}

	String appId() {
		return appId;
	}

	/** Os textos da dica (ou do capítulo do tour) de um app; vazio se o app não tem dica. */
	static List<String> items(String appId) {
		List<String> out = new ArrayList<>();
		for (int i = 1; i <= MAX_ITEMS; i++) {
			String key = "handyphone.tip." + appId + "." + i;
			if (Lang.has(key)) {
				out.add(Lang.t(key));
			}
		}
		return out;
	}

	@Override
	String firstFocus() {
		return "tip:ok";
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		// Tocar fora do cartão também fecha (é só uma dica).
		hit("scrim", x, y, w, h, null, () -> {
			os.closeModal();
			cancel();
			os.afterModal();
		});
		g.setColor(new Color(0, 0, 0, 90));
		g.fill(new Rectangle2D.Float(x, y, w, h));

		float cw = w - 20, cx = x + 10, pad = 11, textX = cx + pad + 12, textW = cw - 2 * pad - 12;
		g.setFont(Ui.font(Font.PLAIN, 8.6f));
		List<List<String>> wrapped = new ArrayList<>();
		int lineCount = 0;
		for (String item : items(appId)) {
			List<String> lines = MessagesApp.wrap(g, item, textW);
			wrapped.add(lines);
			lineCount += lines.size();
		}
		float lineH = 11.4f, icon = 22f;
		float ch = pad + icon + 8 + lineCount * lineH + (wrapped.size() - 1) * 5 + 10 + 24 + pad;
		float bottomGap = 18f;
		float cy = y + h - ch - bottomGap;

		g.setColor(new Color(0, 0, 0, 50));
		g.fill(new RoundRectangle2D.Float(cx, cy + 2, cw, ch, 14, 14));
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(cx, cy, cw, ch, 14, 14));

		// Cabeçalho: o ícone do app pequeno e "Dica".
		appIcon(g, appId, c1, c2, cx + pad, cy + pad, icon);
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10f));
		Ui.text(g, fit(g, title(), cw - 2 * pad - icon - 8), cx + pad + icon + 8, cy + pad + icon / 2f + 3.6f);

		float ty = cy + pad + icon + 8;
		g.setFont(Ui.font(Font.PLAIN, 8.6f));
		for (List<String> lines : wrapped) {
			g.setColor(accent);
			g.fill(new Ellipse2D.Float(cx + pad + 2, ty + 4.2f, 4.4f, 4.4f));
			g.setColor(INK);
			for (String line : lines) {
				Ui.text(g, line, textX, ty + 8.6f);
				ty += lineH;
			}
			ty += 5;
		}
		float by = cy + ch - pad - 24;
		button(g, "tip:ok", Lang.t("handyphone.tip.ok"), cx + pad, by, cw - 2 * pad, 24, accent, () -> {
			os.closeModal();
			confirm();
			os.afterModal();
		});
	}

	/** O ícone de um app (fundo em degradê e o símbolo), como na tela inicial do tema Moderno. */
	static void appIcon(Graphics2D g, String appId, Color c1, Color c2, float x, float y, float size) {
		RoundRectangle2D body = new RoundRectangle2D.Float(x, y, size, size, size * 0.46f, size * 0.46f);
		g.setPaint(new GradientPaint(x, y, c1, x, y + size, c2));
		g.fill(body);
		g.setPaint(new GradientPaint(x, y, new Color(255, 255, 255, 60), x, y + size * 0.55f, new Color(255, 255, 255, 0)));
		g.fill(body);
		AffineTransform t = g.getTransform();
		g.translate(x, y);
		g.scale(size / 34f, size / 34f);
		if (appId.equals("camera")) {
			Ui.glyph(g, appId, new Color(0x2B2B30), new Color(0xE8E8EE));
		} else {
			Ui.glyph(g, appId, Color.WHITE, c2);
		}
		g.setTransform(t);
	}
}
