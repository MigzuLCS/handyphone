package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.Map;

/** App Contatos: o próprio número, a agenda e o formulário para adicionar ou editar. */
final class ContactsApp extends AppContent {
	private static final float MARGIN = 8f, ROW_H = 30f;

	private boolean editing;
	/** A tela dos números bloqueados está aberta. */
	private boolean showingBlocked;
	private float blockedScroll;
	/** Número do contato sendo editado, ou null ao adicionar um novo. */
	private String editingNumber;
	private final Field name = new Field(24, false);
	private final Field number = new Field(9, true);
	private float scroll;
	private float maxScroll;
	/** A lista de toques do contato em edição está aberta (1.7), e a rolagem dela. */
	private boolean pickingTone;
	private float toneScroll, toneMaxScroll;

	@Override
	void opened(PhoneOS os) {
		showList();
	}

	private void showList() {
		editing = false;
		pickingTone = false;
		showingBlocked = false;
		focus = null;
	}

	/** Abre o formulário; com {@code existing} preenchido, edita esse contato. */
	void edit(PhoneOS os, String existing, String prefillNumber) {
		editing = true;
		editingNumber = existing;
		name.set(existing != null ? os.data.contacts.getOrDefault(existing, "") : "");
		number.set(existing != null ? existing : prefillNumber);
		focus = name;
	}

	@Override
	boolean back(PhoneOS os) {
		if (pickingTone) {
			os.stopTone();
			pickingTone = false;
			return true;
		}
		if (editing || showingBlocked) {
			showList();
			return true;
		}
		return false;
	}

	@Override
	void scroll(PhoneOS os, float amount) {
		if (pickingTone) {
			float next = Math.max(0, Math.min(toneScroll - amount * SCROLL_STEP, toneMaxScroll));
			if (Math.abs(next - toneScroll) > 0.01f) {
				toneScroll = next;
				os.playScrollTick();
			}
		} else if (showingBlocked) {
			blockedScroll = Math.max(0, blockedScroll - amount * SCROLL_STEP);
			os.playScrollTick();
		} else if (!editing) {
			float next = Math.max(0, Math.min(scroll - amount * SCROLL_STEP, maxScroll));
			if (Math.abs(next - scroll) > 0.01f) {
				scroll = next;
				os.playScrollTick();
			}
		}
	}

	@Override
	void key(PhoneOS os, PhoneOS.Key key) {
		super.key(os, key);
		if (!editing) {
			return;
		}
		if (key == PhoneOS.Key.TAB) {
			Field next = focus == name && editingNumber == null ? number : name;
			if (next != focus) {
				focus = next;
				os.playSound(PhoneSound.FIELD_FOCUS);
			}
		} else if (key == PhoneOS.Key.ENTER) {
			save(os);
		}
	}

	private void save(PhoneOS os) {
		if (name.value().isEmpty() || number.value().isEmpty()) {
			os.notify(Lang.t("handyphone.app.contacts"), Lang.t("handyphone.contacts.fill"), -1);
			return;
		}
		os.backend.setContact(number.value(), name.value());
		os.playSound(PhoneSound.CONTACT_SAVED);
		showList();
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		if (editing && pickingTone && editingNumber != null) {
			drawTonePicker(g, os, x, y, w, h, accent);
		} else if (editing) {
			drawForm(g, os, x, y, w, accent);
		} else if (showingBlocked) {
			drawBlocked(g, os, x, y, w, h, accent);
		} else {
			drawList(g, os, x, y, w, h, accent);
		}
	}

	private void drawList(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;

		// Cartão com o próprio número.
		RoundRectangle2D card = new RoundRectangle2D.Float(rx, y + 8, rw, 36, 8, 8);
		g.setColor(accent);
		g.fill(card);
		// Foto de perfil (1.5): tocar escolhe outra na Galeria (só com servidor que tem fotos de perfil).
		float tx = rx + 8;
		if (os.avatarsAvailable() && !os.data.number.isEmpty()) {
			float ar = 12f, acx = rx + 6 + ar, acy = y + 26;
			boolean down = hit("my_avatar", acx - ar - 2, acy - ar - 2, 2 * ar + 4, 2 * ar + 4, PhoneSound.BUTTON,
				() -> os.startAvatarPick(dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, 0));
			g.setColor(new Color(255, 255, 255, 90));
			g.fill(new java.awt.geom.Ellipse2D.Float(acx - ar - 1.2f, acy - ar - 1.2f, 2 * ar + 2.4f, 2 * ar + 2.4f));
			avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, os.data.number, os.data.number, Lang.t("handyphone.messages.info.you"), acx, acy, ar);
			// Selinho de câmera no canto.
			g.setColor(down ? Ui.shade(accent, 0.7f) : Color.WHITE);
			g.fill(new java.awt.geom.Ellipse2D.Float(acx + ar - 8, acy + ar - 8, 9, 9));
			g.setColor(accent);
			g.fill(new RoundRectangle2D.Float(acx + ar - 6.3f, acy + ar - 5.6f, 5.6f, 4.2f, 1.2f, 1.2f));
			tx = acx + ar + 7;
		}
		g.setColor(new Color(255, 255, 255, 200));
		g.setFont(Ui.font(Font.BOLD, 7.2f));
		Ui.text(g, Lang.t("handyphone.contacts.my_number"), tx, y + 21);
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 15f));
		Ui.text(g, os.data.number.isEmpty() ? Lang.t("handyphone.contacts.no_signal") : os.shownNumber(), tx, y + 38);
		if (!os.data.number.isEmpty()) {
			copyButton(g, os, rx + rw - 30, y + 13, 24);
			eyeButton(g, os, rx + rw - 58, y + 13, 24);
		}

		button(g, "add", Lang.t("handyphone.contacts.add"), rx, y + 50, rw, 20, Ui.shade(accent, 0.85f), () -> edit(os, null, ""));
		button(g, "blocked", Lang.t("handyphone.contacts.blocked_button", Integer.toString(os.data.blocked.size())), rx, y + 74, rw, 18, new Color(0x8E8E98), () -> {
			showingBlocked = true;
			blockedScroll = 0;
		});

		float top = y + 98, viewH = h - 98;
		float total = os.data.contacts.size() * ROW_H;
		maxScroll = Math.max(0, total - viewH);
		scroll = Math.max(0, Math.min(scroll, maxScroll));
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(x, top, w, viewH));
		if (os.data.contacts.isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8.6f));
			Ui.centered(g, Lang.t("handyphone.messages.contacts_empty"), x + w / 2f, top + 26);
			Ui.centered(g, Lang.t("handyphone.contacts.empty.line2"), x + w / 2f, top + 38);
		}
		int i = 0;
		for (Map.Entry<String, String> contact : os.data.contacts.entrySet()) {
			float ry = top + i++ * ROW_H - scroll;
			if (ry + ROW_H < top || ry > top + viewH) {
				continue;
			}
			String num = contact.getKey();
			boolean down = hit("chat:" + num, rx, Math.max(ry, top), rw - 34 - 24, ROW_H - 2, () -> os.openChatWith(num));
			boolean editDown = hit("edit:" + num, rx + rw - 34, Math.max(ry, top), 34, ROW_H - 2, PhoneSound.BUTTON, () -> edit(os, num, num));
			g.setColor(down ? PRESSED : Color.WHITE);
			g.fill(new RoundRectangle2D.Float(rx, ry, rw, ROW_H - 2, 8, 8));
			avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, num, num, contact.getValue(), rx + 14, ry + ROW_H / 2f - 1, 9);
			g.setColor(INK);
			g.setFont(Ui.font(Font.BOLD, 9.2f));
			Ui.text(g, fit(g, contact.getValue(), rw - 90), rx + 28, ry + 12.5f);
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.4f));
			Ui.text(g, PhoneData.formatNumber(num), rx + 28, ry + 22.5f);
			if (os.data.callsAvailable) {
				callButton(g, "call:" + num, rx + rw - 34 - 12, ry + ROW_H / 2f - 1, 17, () -> os.startCall(num));
			}
			g.setColor(editDown ? accent : MUTED);
			g.setFont(Ui.font(Font.BOLD, 7f));
			Ui.centered(g, Lang.t("handyphone.contacts.edit_tag"), rx + rw - 17, ry + ROW_H / 2f + 1.5f);
		}
		g.setClip(oldClip);
	}

	/** Botão de copiar o próprio número (dois cartões sobrepostos), no canto direito do cartão. */
	private void copyButton(Graphics2D g, PhoneOS os, float x, float y, float size) {
		String formatted = PhoneData.formatNumber(os.data.number);
		boolean down = hit("copy_number", x, y, size, size, PhoneSound.BUTTON, () -> {
			os.copyText(formatted);
			// Escondido, o aviso também não mostra o número (quem faz live copia sem expor).
			os.notify(Lang.t("handyphone.app.contacts"), os.settings().showNumber() ? Lang.t("handyphone.contacts.number_copied", formatted)
				: Lang.t("handyphone.contacts.number_copied_hidden"), -1);
		});
		g.setColor(new Color(255, 255, 255, down ? 90 : 45));
		g.fill(new RoundRectangle2D.Float(x, y, size, size, 8, 8));
		java.awt.Stroke oldStroke = g.getStroke();
		g.setStroke(new java.awt.BasicStroke(1.3f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
		g.setColor(Color.WHITE);
		float s = size * 0.36f, cx = x + size / 2f, cy = y + size / 2f;
		// Cartão de trás (só a parte que aparece) e o da frente.
		g.draw(new java.awt.geom.Path2D.Float() {
			{
				moveTo(cx - s / 2f - 2.2f, cy + s / 2f - 2.2f);
				lineTo(cx - s / 2f - 2.2f, cy - s / 2f - 2.2f + 1.6f);
				quadTo(cx - s / 2f - 2.2f, cy - s / 2f - 2.2f, cx - s / 2f - 2.2f + 1.6f, cy - s / 2f - 2.2f);
				lineTo(cx + s / 2f - 2.2f, cy - s / 2f - 2.2f);
			}
		});
		g.draw(new RoundRectangle2D.Float(cx - s / 2f + 1.1f, cy - s / 2f + 1.1f, s, s, 3, 3));
		g.setStroke(oldStroke);
	}

	/** Olho de mostrar/esconder o próprio número (1.7); riscado = escondido. */
	private void eyeButton(Graphics2D g, PhoneOS os, float x, float y, float size) {
		boolean shown = os.settings().showNumber();
		boolean down = hit("show_number", x, y, size, size, PhoneSound.BUTTON, () -> os.changeSettings(s -> s.setShowNumber(!shown)));
		g.setColor(new Color(255, 255, 255, down ? 90 : 45));
		g.fill(new RoundRectangle2D.Float(x, y, size, size, 8, 8));
		java.awt.Stroke oldStroke = g.getStroke();
		g.setStroke(new java.awt.BasicStroke(1.3f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
		g.setColor(Color.WHITE);
		float cx = x + size / 2f, cy = y + size / 2f, ew = size * 0.3f, eh = size * 0.19f;
		java.awt.geom.Path2D.Float eye = new java.awt.geom.Path2D.Float();
		eye.moveTo(cx - ew, cy);
		eye.quadTo(cx, cy - eh * 2f, cx + ew, cy);
		eye.quadTo(cx, cy + eh * 2f, cx - ew, cy);
		eye.closePath();
		g.draw(eye);
		float pr = size * 0.085f;
		g.fill(new java.awt.geom.Ellipse2D.Float(cx - pr, cy - pr, 2 * pr, 2 * pr));
		if (!shown) {
			g.draw(new java.awt.geom.Line2D.Float(cx - ew * 0.95f, cy + ew * 0.8f, cx + ew * 0.95f, cy - ew * 0.8f));
		}
		g.setStroke(oldStroke);
	}

	/** Os números bloqueados, cada um com o botão de desbloquear. */
	private void drawBlocked(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.text(g, Lang.t("handyphone.contacts.blocked.title"), rx + 2, y + 18);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7f));
		Ui.text(g, Lang.t("handyphone.contacts.blocked.subtitle"), rx + 2, y + 29);

		float top = y + 36, viewH = h - 36;
		java.util.List<String> numbers = os.data.blocked;
		float maxScroll = Math.max(0, numbers.size() * ROW_H - viewH);
		blockedScroll = Math.max(0, Math.min(blockedScroll, maxScroll));
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(x, top, w, viewH));
		if (numbers.isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8.6f));
			Ui.centered(g, Lang.t("handyphone.contacts.blocked.none"), x + w / 2f, top + 26);
		}
		for (int i = 0; i < numbers.size(); i++) {
			float ry = top + i * ROW_H - blockedScroll;
			if (ry + ROW_H < top || ry > top + viewH) {
				continue;
			}
			String num = numbers.get(i);
			g.setColor(Color.WHITE);
			g.fill(new RoundRectangle2D.Float(rx, ry, rw, ROW_H - 2, 8, 8));
			avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, num, num, os.data.displayName(num), rx + 14, ry + ROW_H / 2f - 1, 9);
			g.setColor(INK);
			g.setFont(Ui.font(Font.BOLD, 9.2f));
			Ui.text(g, fit(g, os.data.displayName(num), rw - 92), rx + 28, ry + 12.5f);
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.4f));
			Ui.text(g, PhoneData.formatNumber(num), rx + 28, ry + 22.5f);
			boolean down = hit("unblock:" + num, rx + rw - 60, Math.max(ry + 5, top), 56, 18, PhoneSound.BUTTON, () -> {
				os.backend.block(num, false);
				os.notify(Lang.t("handyphone.banner.blocked"), Lang.t("handyphone.block.unblocked", PhoneData.formatNumber(num)), -1);
			});
			g.setColor(down ? Ui.shade(accent, 0.8f) : accent);
			g.fill(new RoundRectangle2D.Float(rx + rw - 60, ry + 5, 56, 18, 9, 9));
			g.setColor(Color.WHITE);
			g.setFont(Ui.font(Font.BOLD, 6.8f));
			Ui.centered(g, Lang.t("handyphone.contacts.unblock"), rx + rw - 32, ry + 16.2f);
		}
		g.setClip(oldClip);
	}

	private void drawForm(Graphics2D g, PhoneOS os, float x, float y, float w, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.text(g, Lang.t(editingNumber != null ? "handyphone.contacts.edit.title" : "handyphone.contacts.new.title"), rx + 2, y + 18);

		g.setColor(MUTED);
		g.setFont(Ui.font(Font.BOLD, 7.2f));
		Ui.text(g, Lang.t("handyphone.contacts.name_label"), rx + 2, y + 34);
		field(g, os, "name", name, Lang.t("handyphone.contacts.name_hint"), rx, y + 38, rw, 20, accent);

		g.setColor(MUTED);
		g.setFont(Ui.font(Font.BOLD, 7.2f));
		Ui.text(g, Lang.t("handyphone.contacts.number_label"), rx + 2, y + 72);
		if (editingNumber != null) {
			// O número de um contato existente não muda; para trocar, remova e adicione de novo.
			g.setColor(INK);
			g.setFont(Ui.font(Font.PLAIN, 10f));
			Ui.text(g, PhoneData.formatNumber(editingNumber), rx + 2, y + 90);
		} else {
			field(g, os, "number", number, Lang.t("handyphone.contacts.number_hint"), rx, y + 76, rw, 20, accent);
		}

		float by = y + 108;
		if (editingNumber != null) {
			// Toque deste contato (1.7): guardado só neste computador.
			String tone = os.contactTone(editingNumber);
			boolean down = hit("contact_tone", rx, by, rw, 22, PhoneSound.LIST_ITEM, () -> {
				os.rescanTones();
				pickingTone = true;
				toneScroll = 0;
				focus = null;
			});
			RoundRectangle2D row = new RoundRectangle2D.Float(rx, by, rw, 22, 8, 8);
			g.setColor(down ? PRESSED : Color.WHITE);
			g.fill(row);
			g.setColor(LINE);
			g.setStroke(new BasicStroke(0.7f));
			g.draw(row);
			g.setColor(INK);
			g.setFont(Ui.font(Font.BOLD, 8.4f));
			Ui.text(g, Lang.t("handyphone.tone.contact"), rx + 8, by + 14.2f);
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.6f));
			String value = fit(g, ToneList.label(os, tone, Lang.t("handyphone.tone.contact_default")), rw * 0.55f);
			Ui.text(g, value, rx + rw - 10 - Ui.textWidth(g, value), by + 14.2f);
			by += 28;
		}
		button(g, "save", Lang.t("handyphone.save"), rx, by, rw, 22, accent, () -> save(os));
		if (editingNumber != null) {
			button(g, "remove", Lang.t("handyphone.contacts.remove"), rx, by + 28, rw, 22, new Color(0xC8463C), () -> {
				os.backend.setContact(editingNumber, "");
				os.playSound(PhoneSound.CONTACT_REMOVED);
				showList();
			});
			boolean blocked = os.data.isBlocked(editingNumber);
			button(g, "block", Lang.t(blocked ? "handyphone.block.menu_unblock" : "handyphone.block.menu_block"), rx, by + 56, rw, 22, blocked ? new Color(0x4A9B5C) : new Color(0x7A2E27), () -> {
				String target = editingNumber;
				if (blocked) {
					os.backend.block(target, false);
					os.notify(Lang.t("handyphone.banner.blocked"), Lang.t("handyphone.block.unblocked", PhoneData.formatNumber(target)), -1);
				} else {
					os.confirm(Lang.t("handyphone.block.confirm_title", os.data.displayName(target)),
						Lang.t("handyphone.block.confirm_text"), Lang.t("handyphone.block.confirm_button"), true,
						() -> os.backend.block(target, true));
				}
			});
		}
		g.setStroke(new BasicStroke(1f));
	}

	/** A lista de toques do contato em edição (1.7): a mesma dos Ajustes, com "Padrão" = o toque das ligações. */
	private void drawTonePicker(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.text(g, fit(g, Lang.t("handyphone.tone.contact_title", os.data.displayName(editingNumber)), rw - 4), rx + 2, y + 18);
		float top = y + 26;
		java.awt.Shape oldClip = g.getClip();
		g.clip(new java.awt.geom.Rectangle2D.Float(x, top, w, h - 26));
		String number = editingNumber;
		String def = Lang.t("handyphone.tone.contact_default");
		float end = ToneList.draw(this, g, os, os.contactTone(number), true, def,
			Lang.t("handyphone.tone.contact_default_subtitle", ToneList.label(os, os.settings().ringtone(), Lang.t("handyphone.tone.auto"))),
			t -> os.setContactTone(number, t), rx, top + 2 - toneScroll, rw, accent);
		g.setClip(oldClip);
		toneMaxScroll = Math.max(0, end + toneScroll + 6 - (y + h));
		toneScroll = Math.min(toneScroll, toneMaxScroll);
	}
}
