package dev.migzu.handyphone.client.os;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.function.Consumer;

/**
 * A lista de toques (1.7), igual em Ajustes (toque das ligações, som de mensagem) e no contato: o padrão, os sons dos quatro temas e os
 * arquivos da pasta de toques deste computador. Tocar numa linha escolhe e toca uma amostra.
 */
final class ToneList {
	private static final float ROW_H = 24f, GAP = 3.5f;

	private ToneList() {
	}

	/** O nome de um toque como gravado nos ajustes ({@code defaultLabel} para o vazio). */
	static String label(PhoneOS os, String tone, String defaultLabel) {
		if (tone == null || tone.isEmpty()) {
			return defaultLabel;
		}
		if (tone.startsWith(LocalTones.PREFIX)) {
			return LocalTones.label(tone.substring(LocalTones.PREFIX.length()));
		}
		for (Theme t : os.themes) {
			if (t.id().equals(tone)) {
				return t.name();
			}
		}
		return defaultLabel;
	}

	/**
	 * Desenha a lista e devolve o y de baixo. {@code forCalls} escolhe a amostra (toque de ligação ou som de mensagem); {@code defaultTitle}
	 * e {@code defaultSubtitle} descrevem a primeira linha (o vazio).
	 */
	static float draw(AppContent app, Graphics2D g, PhoneOS os, String chosen, boolean forCalls, String defaultTitle, String defaultSubtitle,
		Consumer<String> choose, float rx, float y, float rw, Color accent) {
		float ry = y;
		ry = row(app, g, os, "", defaultTitle, defaultSubtitle, chosen, forCalls, choose, rx, ry, rw, accent);
		ry = SettingsApp.label(g, Lang.t("handyphone.tone.themes"), rx, ry + 4f);
		for (Theme t : os.themes) {
			ry = row(app, g, os, t.id(), t.name(), null, chosen, forCalls, choose, rx, ry, rw, accent);
		}
		ry = SettingsApp.label(g, Lang.t("handyphone.tone.computer"), rx, ry + 4f);
		java.util.List<String> files = os.toneFiles();
		for (String file : files) {
			ry = row(app, g, os, LocalTones.PREFIX + file, LocalTones.label(file), null, chosen, forCalls, choose, rx, ry, rw, accent);
		}
		if (files.isEmpty()) {
			ry = SettingsApp.hint(g, Lang.t("handyphone.tone.none"), rx, ry, rw);
		}
		ry = SettingsApp.hint(g, Lang.t("handyphone.tone.folder_hint"), rx, ry, rw);
		ry = SettingsApp.hint(g, Lang.t("handyphone.tone.local_only"), rx, ry, rw) + GAP;
		app.button(g, "tone:folder", Lang.t("handyphone.tone.open_folder"), rx, ry, rw, 22f, new Color(0x5B6170), () -> {
			os.openToneFolder();
			os.rescanTones();
		});
		return ry + 22f + GAP;
	}

	private static float row(AppContent app, Graphics2D g, PhoneOS os, String tone, String title, String subtitle, String chosen,
		boolean forCalls, Consumer<String> choose, float rx, float ry, float rw, Color accent) {
		boolean selected = tone.equals(chosen);
		boolean down = app.hit("tone:" + (tone.isEmpty() ? "default" : tone), rx, ry, rw, ROW_H, null, () -> {
			choose.accept(tone);
			os.previewTone(tone, forCalls);
		});
		SettingsApp.card(g, rx, ry, rw, ROW_H, down, selected ? accent : null);
		g.setColor(AppContent.INK);
		g.setFont(Ui.font(Font.BOLD, 9f));
		Ui.text(g, AppContent.fit(g, title, rw - 34), rx + 8, subtitle != null ? ry + 10.5f : ry + 15f);
		if (subtitle != null) {
			g.setColor(AppContent.MUTED);
			g.setFont(Ui.font(Font.PLAIN, 6.8f));
			Ui.text(g, AppContent.fit(g, subtitle, rw - 34), rx + 8, ry + 19.5f);
		}
		SettingsApp.radio(g, rx + rw - 14, ry + ROW_H / 2f, selected, accent);
		return ry + ROW_H + GAP;
	}
}
