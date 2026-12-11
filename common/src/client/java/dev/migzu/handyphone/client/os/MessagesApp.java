package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.client.os.PhoneData.Conversation;
import dev.migzu.handyphone.client.os.PhoneData.Message;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** App Mensagens: lista de conversas, nova conversa, novo grupo e a conversa em si. */
final class MessagesApp extends AppContent {
	private enum View { LIST, NEW, GROUP, CHAT, PHOTO, INFO, ADD, CLIP }

	private static final float MARGIN = 8f, ROW_H = 34f;

	private View view = View.LIST;
	private long chatId = -1;
	private float listScroll, chatScroll, pickScroll;
	private float listMaxScroll, chatMaxScroll, pickMaxScroll;
	private final Field newNumber = new Field(9, true);
	private final Field groupTitle = new Field(24, false);
	private final Field input = new Field(256, false);
	private final Set<String> groupPick = new LinkedHashSet<>();
	/** Grupos (1.5): nome novo (Informações do grupo) e número digitado para convidar. */
	private final Field renameField = new Field(24, false);
	private final Field addNumber = new Field(9, true);
	/** Altura de um convite no topo da lista. */
	private static final float INVITE_H = 50f;
	private final PhotoViewer viewer = new PhotoViewer(this);
	private final ClipViewer clipViewer = new ClipViewer(this);
	/** O menu do botão de localização (minha localização / ponto no mapa) está aberto. */
	private boolean locationMenu;
	private static final float LOC_H = 40f;
	/** Altura de uma mensagem de sistema ("Fulano saiu do grupo"). */
	private static final float SYS_H = 14f;
	/** Altura do balão de voz (1.7). */
	private static final float VOICE_H = 30f;
	/** Gravação de voz: 0 = nenhuma, 1 = segurando o botão, 2 = travada (toque rápido; trava também no modo "na mão"). */
	private int micMode;
	private double micDownAt;
	private float micDownX;
	/** O celular do último desenho (o toque de "segurar" chega antes do próximo). */
	private PhoneOS lastOs;
	/** O menu do cabeçalho da conversa (bloquear número, sair do grupo) está aberto. */
	private boolean chatMenu;

	// ------------------------------------------------------------------ navegação

	@Override
	void opened(PhoneOS os) {
		show(View.LIST);
	}

	private void show(View next) {
		view = next;
		focus = switch (next) {
			case NEW -> newNumber;
			case GROUP -> groupTitle;
			case CHAT -> input;
			case LIST, PHOTO, INFO, ADD, CLIP -> null;
		};
	}

	/** Mostra a conversa (o histórico chega depois, pelo servidor). */
	void showChat(long id) {
		if (chatId != id) {
			input.set("");
		}
		chatId = id;
		chatScroll = 0;
		locationMenu = false;
		chatMenu = false;
		show(View.CHAT);
	}

	/** O texto digitado na conversa aberta (para o "digitando"). */
	String inputText() {
		return input.text.toString();
	}

	/** A conversa aberta na tela, ou −1. */
	long openChat() {
		return view == View.CHAT ? chatId : -1;
	}

	/** Verdadeiro se o jogador está com essa conversa aberta na tela. */
	boolean isShowing(long id) {
		return view == View.CHAT && chatId == id;
	}

	@Override
	void resumed(PhoneOS os) {
		markRead(os);
	}

	/** Avisa o servidor que a conversa aberta foi lida. */
	void markRead(PhoneOS os) {
		Conversation c = view == View.CHAT ? os.data.conversation(chatId) : null;
		if (c != null && c.unread > 0) {
			c.unread = 0;
			os.backend.markRead(c.id, c.lastSeq);
		}
	}

	@Override
	boolean back(PhoneOS os) {
		if (chatMenu) {
			chatMenu = false;
			return true;
		}
		if (locationMenu) {
			locationMenu = false;
			return true;
		}
		if (view == View.LIST) {
			return false;
		}
		if (view == View.CLIP) {
			os.closeClip();
		}
		show(switch (view) {
			case PHOTO, INFO, CLIP -> View.CHAT;
			case ADD -> View.INFO;
			default -> View.LIST;
		});
		return true;
	}

	@Override
	void pointerMoved(PhoneOS os, float x, float y) {
		if (view == View.PHOTO) {
			viewer.drag(x, y);
		}
		// Segurando para gravar: arrastar para a esquerda cancela.
		if (micMode == 1 && x < micDownX - 45) {
			os.voiceCancel();
			os.playSound(PhoneSound.KEY_DELETE);
			micMode = 0;
		}
	}

	@Override
	void pressStarted(String key, float x, float y) {
		PhoneOS os = lastOs;
		if ("mic".equals(key) && os != null && micMode == 0 && view == View.CHAT && os.voiceStart(chatId)) {
			micMode = 1;
			micDownAt = os.time;
			micDownX = x;
		}
	}

	@Override
	void pointerReleased() {
		viewer.release();
		PhoneOS os = lastOs;
		if (micMode == 1 && os != null) {
			if (!os.voiceRecording()) {
				micMode = 0;
			} else if (os.time - micDownAt < 0.4) {
				// Toque rápido: a gravação fica travada (lixeira e enviar aparecem).
				micMode = 2;
			} else {
				os.voiceSend();
				micMode = 0;
			}
		}
	}

	@Override
	void scroll(PhoneOS os, float amount) {
		switch (view) {
			case LIST -> {
				float next = Math.max(0, Math.min(listScroll - amount * SCROLL_STEP, listMaxScroll));
				if (Math.abs(next - listScroll) > 0.01f) {
					listScroll = next;
					os.playScrollTick();
				}
			}
			case CHAT -> {
				float next = Math.max(0, Math.min(chatScroll + amount * SCROLL_STEP, chatMaxScroll));
				if (Math.abs(next - chatScroll) > 0.01f) {
					chatScroll = next;
					os.playScrollTick();
				}
			}
			case PHOTO -> {
				if (!os.focusMode()) {
					viewer.scroll(os, amount);
				}
			}
			default -> {
				float next = Math.max(0, Math.min(pickScroll - amount * SCROLL_STEP, pickMaxScroll));
				if (Math.abs(next - pickScroll) > 0.01f) {
					pickScroll = next;
					os.playScrollTick();
				}
			}
		}
	}

	@Override
	void key(PhoneOS os, PhoneOS.Key key) {
		super.key(os, key);
		if (key == PhoneOS.Key.ENTER) {
			switch (view) {
				case CHAT -> send(os);
				case NEW -> openNew(os);
				case GROUP -> createGroup(os);
				case INFO -> {
					if (focus == renameField) {
						rename(os);
					}
				}
				case ADD -> addTyped(os);
				default -> { }
			}
		}
	}

	private void send(PhoneOS os) {
		String text = input.value();
		if (!text.isEmpty() && os.data.conversation(chatId) != null) {
			os.backend.send(chatId, text);
			input.set("");
			chatScroll = 0;
			os.playSound(PhoneSound.MESSAGE_SENT);
		}
	}

	private void openNew(PhoneOS os) {
		if (!newNumber.value().isEmpty()) {
			os.backend.openDirect(newNumber.value());
		}
	}

	private void createGroup(PhoneOS os) {
		if (groupTitle.value().isEmpty()) {
			os.notify(Lang.t("handyphone.app.messages"), Lang.t("handyphone.messages.group_name_missing"), -1);
		} else if (groupPick.isEmpty()) {
			os.notify(Lang.t("handyphone.app.messages"), Lang.t("handyphone.messages.group_contacts_missing"), -1);
		} else {
			os.backend.createGroup(groupTitle.value(), new ArrayList<>(groupPick));
			os.playSound(PhoneSound.GROUP_CREATED);
		}
	}

	// ------------------------------------------------------------------ grupos (1.5)

	/** Abre Informações do grupo (pede ao servidor os membros e convidados). */
	private void openInfo(PhoneOS os, Conversation c) {
		renameField.set(c.title);
		pickScroll = 0;
		os.backend.groupInfo(c.id);
		show(View.INFO);
	}

	private void rename(PhoneOS os) {
		Conversation c = os.data.conversation(chatId);
		String title = renameField.value();
		if (c == null || title.isEmpty() || title.equals(c.title)) {
			return;
		}
		os.backend.groupRename(c.id, title);
		focus = null;
		os.playSound(PhoneSound.BUTTON);
	}

	private void addTyped(PhoneOS os) {
		String number = addNumber.value();
		if (!number.isEmpty()) {
			groupPick.add(number);
			addNumber.set("");
		}
	}

	private void sendInvites(PhoneOS os) {
		addTyped(os);
		if (groupPick.isEmpty()) {
			os.notify(Lang.t("handyphone.app.messages"), Lang.t("handyphone.messages.group_contacts_missing"), -1);
			return;
		}
		os.backend.groupInvite(chatId, new ArrayList<>(groupPick));
		os.backend.groupInfo(chatId);
		groupPick.clear();
		os.notify(Lang.t("handyphone.app.messages"), Lang.t("handyphone.messages.add.sent"), -1);
		show(View.INFO);
	}

	/** Um convite no topo da lista: o grupo, quem convidou e os botões Recusar e Aceitar. */
	private void drawInvite(Graphics2D g, PhoneOS os, PhoneData.Invite inv, float rx, float ry, float rw, float clipTop, Color accent) {
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(rx, ry, rw, INVITE_H - 3, 8, 8));
		g.setStroke(new BasicStroke(1f));
		g.setColor(Ui.alpha(accent, 140));
		g.draw(new RoundRectangle2D.Float(rx, ry, rw, INVITE_H - 3, 8, 8));
		avatar(g, "g" + inv.conversation(), "#", rx + 15, ry + 15, 9.5f);
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 9f));
		Ui.text(g, fit(g, inv.title(), rw - 36), rx + 30, ry + 12.5f);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		Ui.text(g, fit(g, Lang.t("handyphone.messages.invite.from", os.data.displayName(inv.inviter())), rw - 36), rx + 30, ry + 22.5f);
		float bw = (rw - 36 - 4) / 2f, by = ry + 28, bh = 15;
		if (by >= clipTop - 2) {
			long id = inv.conversation();
			button(g, "invite:decline:" + id, Lang.t("handyphone.messages.invite.decline"), rx + 30, by, bw, bh, new Color(0x9096A3), () -> {
				os.backend.groupAnswer(id, false);
				os.data.invites.removeIf(i -> i.conversation() == id);
			});
			button(g, "invite:accept:" + id, Lang.t("handyphone.messages.invite.accept"), rx + 30 + bw + 4, by, bw, bh, accent, () -> {
				os.backend.groupAnswer(id, true);
				os.data.invites.removeIf(i -> i.conversation() == id);
				os.playSound(PhoneSound.GROUP_CREATED);
			});
		}
	}

	private void drawInfo(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		Conversation c = os.data.conversation(chatId);
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		if (c == null) {
			show(View.LIST);
			return;
		}
		PhoneData.GroupInfo info = os.data.groupInfo != null && os.data.groupInfo.conversation() == c.id ? os.data.groupInfo : null;
		float top = y, viewH = h;
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(x, top, w, viewH));
		float cy = top + 6 - pickScroll;
		if (info != null && info.manage() && os.avatarsAvailable()) {
			hit("group_avatar", x + w / 2f - 18, cy, 36, 36, PhoneSound.BUTTON, () -> os.startAvatarPick(dev.migzu.handyphone.net.PhonePayloads.AVATAR_GROUP, c.id));
		}
		avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_GROUP, String.valueOf(c.id), "g" + c.id, "#", x + w / 2f, cy + 18, 16);
		if (info != null && info.manage() && os.avatarsAvailable()) {
			g.setColor(Color.WHITE);
			g.fill(new Ellipse2D.Float(x + w / 2f + 8, cy + 26, 10, 10));
			g.setColor(accent);
			g.fill(new RoundRectangle2D.Float(x + w / 2f + 10, cy + 28.6f, 6, 4.6f, 1.2f, 1.2f));
		}
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 11f));
		Ui.centered(g, fit(g, c.title, rw), x + w / 2f, cy + 50);
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7.4f));
		Ui.centered(g, Lang.t("handyphone.messages.info.title"), x + w / 2f, cy + 61);
		cy += 70;
		if (info == null) {
			Ui.centered(g, Lang.t("handyphone.messages.info.loading"), x + w / 2f, cy + 14);
			g.setClip(oldClip);
			return;
		}
		if (info.manage()) {
			float sw = 52;
			field(g, os, "rename", renameField, Lang.t("handyphone.messages.group.name_hint"), rx, cy, rw - sw - 4, 20, accent);
			button(g, "rename:save", Lang.t("handyphone.messages.info.rename"), rx + rw - sw, cy, sw, 20, accent, () -> rename(os));
			cy += 26;
			button(g, "info:add", Lang.t("handyphone.messages.info.add"), rx, cy, rw, 22, Ui.shade(accent, 0.85f), () -> {
				groupPick.clear();
				addNumber.set("");
				pickScroll = 0;
				show(View.ADD);
			});
			cy += 30;
		}
		cy = infoSection(g, os, Lang.t("handyphone.messages.info.members", String.valueOf(info.members().size())), info.members(), info.owner(), false,
			rx, cy, rw, accent);
		if (!info.pending().isEmpty()) {
			cy = infoSection(g, os, Lang.t("handyphone.messages.info.pending", String.valueOf(info.pending().size())), info.pending(), "", true,
				rx, cy + 6, rw, accent);
		}
		pickMaxScroll = Math.max(0, cy + pickScroll - top - viewH + 8);
		g.setClip(oldClip);
	}

	private float infoSection(Graphics2D g, PhoneOS os, String label, List<String> numbers, String owner, boolean pending, float rx, float cy, float rw,
		Color accent) {
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.BOLD, 7.2f));
		Ui.text(g, label, rx + 2, cy + 8);
		cy += 12;
		float rowH = 24;
		for (String n : numbers) {
			g.setColor(Color.WHITE);
			g.fill(new RoundRectangle2D.Float(rx, cy, rw, rowH - 2, 8, 8));
			boolean me = n.equals(os.data.number);
			String name = me ? Lang.t("handyphone.messages.info.you") : os.data.displayName(n);
			avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, n, n, name, rx + 12, cy + rowH / 2f - 1, 7.5f);
			g.setColor(pending ? MUTED : INK);
			g.setFont(Ui.font(Font.BOLD, 8.4f));
			float tagW = 0;
			if (n.equals(owner)) {
				String tag = Lang.t("handyphone.messages.info.owner");
				g.setFont(Ui.font(Font.BOLD, 6.6f));
				tagW = Ui.textWidth(g, tag) + 8;
				g.setColor(Ui.alpha(accent, 40));
				g.fill(new RoundRectangle2D.Float(rx + rw - 6 - tagW, cy + 5, tagW, 12, 12, 12));
				g.setColor(accent);
				Ui.centered(g, tag, rx + rw - 6 - tagW / 2f, cy + 13.4f);
				g.setFont(Ui.font(Font.BOLD, 8.4f));
				g.setColor(INK);
			}
			Ui.text(g, fit(g, name, rw - 40 - tagW), rx + 24, cy + (pending ? 11 : 14.5f));
			if (pending) {
				g.setColor(MUTED);
				g.setFont(Ui.font(Font.PLAIN, 6.6f));
				Ui.text(g, Lang.t("handyphone.messages.info.waiting"), rx + 24, cy + 19);
			}
			cy += rowH;
		}
		return cy;
	}

	private void drawAdd(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.text(g, Lang.t("handyphone.messages.add.title"), rx + 2, y + 18);
		float bw = 24;
		field(g, os, "add:number", addNumber, Lang.t("handyphone.messages.new.number_hint"), rx, y + 26, rw - bw - 4, 20, accent);
		button(g, "add:plus", "+", rx + rw - bw, y + 26, bw, 20, accent, () -> addTyped(os));
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.BOLD, 7.2f));
		Ui.text(g, Lang.t("handyphone.messages.group.members", Integer.toString(groupPick.size())), rx + 2, y + 62);
		Set<String> hide = new java.util.HashSet<>();
		PhoneData.GroupInfo info = os.data.groupInfo;
		if (info != null && info.conversation() == chatId) {
			hide.addAll(info.members());
			hide.addAll(info.pending());
		}
		drawContactPicker(g, os, x, y + 68, w, h - 68 - 30, accent, true, hide);
		button(g, "add:invite", Lang.t("handyphone.messages.add.invite", Integer.toString(groupPick.size())), rx, y + h - 26, rw, 22, accent,
			() -> sendInvites(os));
	}

	// ------------------------------------------------------------------ desenho

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		lastOs = os;
		if (view == View.CHAT && os.data.conversation(chatId) == null) {
			show(View.LIST);
		}
		switch (view) {
			case LIST -> drawList(g, os, x, y, w, h, accent);
			case NEW -> drawNew(g, os, x, y, w, h, accent);
			case GROUP -> drawGroup(g, os, x, y, w, h, accent);
			case INFO -> drawInfo(g, os, x, y, w, h, accent);
			case ADD -> drawAdd(g, os, x, y, w, h, accent);
			case CHAT -> drawChat(g, os, x, y, w, h, accent);
			case PHOTO -> viewer.draw(g, os, x, y, w, h, accent, () -> os.forwardPhoto(viewer.photoId()), () -> show(View.CHAT));
			case CLIP -> clipViewer.draw(g, os, x, y, w, h, accent, () -> show(View.CHAT));
		}
	}

	private void drawList(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN, half = (rw - 4) / 2f;
		button(g, "new", Lang.t("handyphone.messages.new_chat"), rx, y + 8, half, 20, accent, () -> {
			newNumber.set("");
			pickScroll = 0;
			show(View.NEW);
		});
		button(g, "group", Lang.t("handyphone.messages.new_group"), rx + half + 4, y + 8, half, 20, Ui.shade(accent, 0.85f), () -> {
			groupTitle.set("");
			groupPick.clear();
			pickScroll = 0;
			show(View.GROUP);
		});

		float top = y + 34, viewH = h - 34;
		List<Conversation> list = os.data.conversations;
		List<PhoneData.Invite> invites = os.data.invites;
		float invH = invites.size() * INVITE_H;
		listMaxScroll = Math.max(0, invH + list.size() * ROW_H - viewH);
		listScroll = Math.max(0, Math.min(listScroll, listMaxScroll));
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(x, top, w, viewH));
		// Convites (1.5) no topo: o grupo só aparece depois de aceitar.
		for (int k = 0; k < invites.size(); k++) {
			float ry = top + k * INVITE_H - listScroll;
			if (ry + INVITE_H < top || ry > top + viewH) {
				continue;
			}
			drawInvite(g, os, invites.get(k), rx, ry, rw, top, accent);
		}
		top += invH;
		if (list.isEmpty() && invites.isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8.6f));
			if (os.data.number.isEmpty()) {
				Ui.centered(g, Lang.t("handyphone.no_signal.line1"), x + w / 2f, top + 26);
				Ui.centered(g, Lang.t("handyphone.no_signal.line2"), x + w / 2f, top + 38);
			} else {
				Ui.centered(g, Lang.t("handyphone.messages.empty"), x + w / 2f, top + 26);
				Ui.centered(g, Lang.t("handyphone.messages.your_number", os.shownNumber()), x + w / 2f, top + 38);
			}
		}
		for (int i = 0; i < list.size(); i++) {
			Conversation c = list.get(i);
			float ry = top + i * ROW_H - listScroll;
			float clipTop = top - invH;
			if (ry + ROW_H < clipTop || ry > clipTop + viewH) {
				continue;
			}
			boolean down = hit("conv:" + c.id, rx, Math.max(ry, clipTop), rw, ROW_H - 2, () -> {
				showChat(c.id);
				os.openConversation(c.id);
				c.unread = 0;
			});
			g.setColor(down ? PRESSED : Color.WHITE);
			g.fill(new RoundRectangle2D.Float(rx, ry, rw, ROW_H - 2, 8, 8));
			String title = os.data.titleOf(c);
			avatar(g, os, c.group ? dev.migzu.handyphone.net.PhonePayloads.AVATAR_GROUP : dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, c.group ? String.valueOf(c.id) : String.valueOf(os.data.peerOf(c)), c.group ? "g" + c.id : String.valueOf(os.data.peerOf(c)), c.group ? "#" : title, rx + 15, ry + ROW_H / 2f - 1, 10.5f);

			g.setFont(Ui.font(Font.PLAIN, 6.6f));
			String when = c.lastTime > 0 ? shortTime(c.lastTime) : "";
			float whenW = Ui.textWidth(g, when);
			g.setColor(c.unread > 0 ? accent : MUTED);
			Ui.text(g, when, rx + rw - 6 - whenW, ry + 12);

			g.setColor(INK);
			g.setFont(Ui.font(Font.BOLD, 9.2f));
			Ui.text(g, fit(g, title, rw - 42 - whenW), rx + 31, ry + 13f);
			String typingNow = os.data.typingText(c, c.group);
			g.setFont(Ui.font(typingNow != null ? Font.ITALIC : c.unread > 0 ? Font.BOLD : Font.PLAIN, 7.6f));
			g.setColor(typingNow != null ? accent : c.unread > 0 ? INK : MUTED);
			Ui.text(g, fit(g, typingNow != null ? typingNow : os.data.lastPreview(c), rw - 54), rx + 31, ry + 24.5f);

			if (c.unread > 0) {
				String count = c.unread > 99 ? "99+" : Integer.toString(c.unread);
				g.setFont(Ui.font(Font.BOLD, 6.6f));
				float bw = Math.max(11, Ui.textWidth(g, count) + 6);
				g.setColor(accent);
				g.fill(new RoundRectangle2D.Float(rx + rw - 6 - bw, ry + 16, bw, 11, 11, 11));
				g.setColor(Color.WHITE);
				Ui.centered(g, count, rx + rw - 6 - bw / 2f, ry + 24);
			}
		}
		g.setClip(oldClip);
	}

	private void drawNew(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.text(g, Lang.t("handyphone.messages.new.title"), rx + 2, y + 18);
		field(g, os, "number", newNumber, Lang.t("handyphone.messages.new.number_hint"), rx, y + 26, rw, 20, accent);
		button(g, "open", Lang.t("handyphone.messages.new.open"), rx, y + 52, rw, 22, accent, () -> openNew(os));

		g.setColor(MUTED);
		g.setFont(Ui.font(Font.BOLD, 7.2f));
		Ui.text(g, Lang.t("handyphone.messages.new.pick_contact"), rx + 2, y + 92);
		drawContactPicker(g, os, x, y + 98, w, h - 98, accent, false);
	}

	private void drawGroup(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.text(g, Lang.t("handyphone.messages.group.title"), rx + 2, y + 18);
		field(g, os, "title", groupTitle, Lang.t("handyphone.messages.group.name_hint"), rx, y + 26, rw, 20, accent);

		g.setColor(MUTED);
		g.setFont(Ui.font(Font.BOLD, 7.2f));
		Ui.text(g, Lang.t("handyphone.messages.group.members", Integer.toString(groupPick.size())), rx + 2, y + 62);
		drawContactPicker(g, os, x, y + 68, w, h - 68 - 30, accent, true);
		button(g, "create", Lang.t("handyphone.messages.group.create"), rx, y + h - 26, rw, 22, accent, () -> createGroup(os));
	}

	/** Lista de contatos para tocar: abre a conversa, ou marca/desmarca para um grupo. */
	private void drawContactPicker(Graphics2D g, PhoneOS os, float x, float top, float w, float viewH, Color accent, boolean multi) {
		drawContactPicker(g, os, x, top, w, viewH, accent, multi, Set.of());
	}

	/** Igual, sem os números de {@code hide} (Adicionar pessoas: quem já está no grupo ou já foi convidado). */
	private void drawContactPicker(Graphics2D g, PhoneOS os, float x, float top, float w, float viewH, Color accent, boolean multi, Set<String> hide) {
		float rx = x + MARGIN, rw = w - 2 * MARGIN, rowH = 24;
		Map<String, String> contacts = new java.util.LinkedHashMap<>(os.data.contacts);
		contacts.keySet().removeAll(hide);
		pickMaxScroll = Math.max(0, contacts.size() * rowH - viewH);
		pickScroll = Math.max(0, Math.min(pickScroll, pickMaxScroll));
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(x, top, w, viewH));
		if (contacts.isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8.2f));
			Ui.centered(g, Lang.t("handyphone.messages.contacts_empty"), x + w / 2f, top + 18);
		}
		int i = 0;
		for (Map.Entry<String, String> contact : contacts.entrySet()) {
			float ry = top + i++ * rowH - pickScroll;
			if (ry + rowH < top || ry > top + viewH) {
				continue;
			}
			String num = contact.getKey();
			boolean picked = groupPick.contains(num);
			boolean down = hit("pick:" + num, rx, Math.max(ry, top), rw, rowH - 2, multi ? PhoneSound.SELECT : PhoneSound.LIST_ITEM, () -> {
				if (!multi) {
					os.backend.openDirect(num);
				} else if (!groupPick.remove(num)) {
					groupPick.add(num);
				}
			});
			g.setColor(down ? PRESSED : Color.WHITE);
			g.fill(new RoundRectangle2D.Float(rx, ry, rw, rowH - 2, 8, 8));
			avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, num, num, contact.getValue(), rx + 12, ry + rowH / 2f - 1, 7.5f);
			g.setColor(INK);
			g.setFont(Ui.font(Font.BOLD, 8.6f));
			Ui.text(g, fit(g, contact.getValue(), rw - 50), rx + 24, ry + 14.5f);
			if (multi) {
				float cx = rx + rw - 13, cy = ry + rowH / 2f - 1;
				g.setStroke(new BasicStroke(1.1f));
				g.setColor(picked ? accent : new Color(0xA9ABB5));
				if (picked) {
					g.fill(new Ellipse2D.Float(cx - 5.5f, cy - 5.5f, 11, 11));
					g.setColor(Color.WHITE);
					g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
					Path2D check = new Path2D.Float();
					check.moveTo(cx - 2.6f, cy + 0.2f);
					check.lineTo(cx - 0.8f, cy + 2.2f);
					check.lineTo(cx + 2.8f, cy - 2f);
					g.draw(check);
				} else {
					g.draw(new Ellipse2D.Float(cx - 5.5f, cy - 5.5f, 11, 11));
				}
			}
		}
		g.setClip(oldClip);
	}

	/** A mensagem abre uma sequência (a anterior é de outra pessoa, do sistema, ou não existe)? Só ela leva nome e foto no grupo. */
	private static boolean firstOfRun(Conversation c, int i) {
		return i == 0 || !joined(c, i - 1);
	}

	/** Mensagens seguidas da mesma pessoa com menos de 10 min entre elas formam um bloco: coladas, e a hora só na última. */
	private static final long JOIN_MS = 10 * 60_000L;

	/** A mensagem {@code i} se junta à seguinte (mesmo remetente, nenhuma do sistema, menos de 10 min)? */
	private static boolean joined(Conversation c, int i) {
		if (i + 1 >= c.messages.size()) {
			return false;
		}
		Message m = c.messages.get(i), next = c.messages.get(i + 1);
		return !m.system() && !next.system() && m.sender().equals(next.sender()) && next.time() - m.time() < JOIN_MS;
	}

	/** O espaço abaixo da bolha: a linha da hora (9) no fim do bloco, um respiro (2,5) dentro dele. */
	private static float gapBelow(Conversation c, int i) {
		return joined(c, i) ? 2.5f : 9;
	}

	private void drawChat(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		Conversation c = os.data.conversation(chatId);
		float headH = 20, inputH = 26;

		// Mensagens, ancoradas embaixo e roláveis para cima.
		float top = y + headH, viewH = h - headH - inputH, bottom = top + viewH;
		float maxBubble = w * 0.72f, pad = 5.5f, lineH = 10.2f;
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(x, top, w, viewH));

		// Mede tudo de baixo para cima para saber a altura total (e limitar a rolagem).
		Font textFont = Ui.font(Font.PLAIN, 8.4f);
		g.setFont(textFont);
		List<List<String>> wrapped = new ArrayList<>();
		float total = 6, photoW = Math.min(maxBubble - 5, 96f);
		// Grupo: a foto de quem mandou fica à esquerda da bolha, só na primeira de uma sequência da mesma pessoa (o nome também).
		float avR = 6.5f, gutter = c.group ? 2 * avR + 3 : 0;
		for (int mi = 0; mi < c.messages.size(); mi++) {
			Message m = c.messages.get(mi);
			boolean named = c.group && !m.sender().equals(os.data.number) && firstOfRun(c, mi);
			if (m.system()) {
				wrapped.add(List.of());
				total += SYS_H;
				continue;
			}
			if (m.loc() != null) {
				wrapped.add(List.of());
				total += LOC_H + gapBelow(c, mi) + (named ? 8 : 0);
				continue;
			}
			if (os.data.voice(m.photo()) != null) {
				wrapped.add(List.of());
				total += VOICE_H + gapBelow(c, mi) + (named ? 8 : 0);
				continue;
			}
			if (m.photo() != 0) {
				wrapped.add(List.of());
				total += photoHeight(os, m.photo(), photoW) + 5 + gapBelow(c, mi) + (named ? 8 : 0);
				continue;
			}
			boolean other = c.group && !m.sender().equals(os.data.number);
			List<String> lines = wrap(g, m.text(), maxBubble - (other ? gutter : 0) - 2 * pad);
			wrapped.add(lines);
			total += lines.size() * lineH + 2 * pad - 2 + gapBelow(c, mi) + (named ? 8 : 0);
		}
		// "Digitando" (1.7): um balão no fim da conversa, como uma mensagem chegando, com três pontinhos (gravando: o microfone também).
		Map.Entry<String, PhoneData.Typing> typer = os.data.typingFirst(c);
		float typingH = typer != null ? 22 : 0;
		total += typingH;
		chatMaxScroll = Math.max(0, total - viewH);
		chatScroll = Math.max(0, Math.min(chatScroll, chatMaxScroll));

		float cursor = bottom - 4 + chatScroll;
		if (typer != null) {
			float th = 16, tw = typer.getValue().state() == 2 ? 44 : 34;
			float tx = x + MARGIN + (c.group ? gutter : 0), ty = cursor - th - 2;
			if (ty < bottom) {
				g.setColor(Color.WHITE);
				g.fill(new RoundRectangle2D.Float(tx, ty, tw, th, 10, 10));
				g.setStroke(new BasicStroke(0.6f));
				g.setColor(LINE);
				g.draw(new RoundRectangle2D.Float(tx, ty, tw, th, 10, 10));
				float dx = tx + 9;
				if (typer.getValue().state() == 2) {
					micIcon(g, tx + 9, ty + th / 2f, 0.75f, accent);
					dx += 10;
				}
				for (int d = 0; d < 3; d++) {
					// Cada pontinho sobe e clareia em sequência.
					double phase = (os.time * 2.4 - d * 0.18) % 1.0;
					float lift = phase < 0.4 ? (float) Math.sin(phase / 0.4 * Math.PI) : 0;
					g.setColor(new Color(Math.round(0xB8 + (0x6B - 0xB8) * lift), Math.round(0xBC + (0x6B - 0xBC) * lift), Math.round(0xC6 + (0x76 - 0xC6) * lift)));
					g.fill(new Ellipse2D.Float(dx + d * 6.4f - 2, ty + th / 2f - 2 - lift * 2f, 4, 4));
				}
				if (c.group) {
					avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, typer.getKey(), typer.getKey(), os.data.displayName(typer.getKey()),
						x + MARGIN + avR, ty + th - avR, avR);
				}
			}
			cursor = ty - 2;
		}
		for (int i = c.messages.size() - 1; i >= 0 && cursor > top; i--) {
			Message m = c.messages.get(i);
			if (m.system()) {
				float sy = cursor - SYS_H;
				if (sy < bottom) {
					g.setColor(MUTED);
					g.setFont(Ui.font(Font.PLAIN, 7f));
					Ui.centered(g, fit(g, os.data.systemText(m.text()), w - 2 * MARGIN), x + w / 2f, sy + 9.5f);
				}
				cursor = sy;
				continue;
			}
			List<String> lines = wrapped.get(i);
			boolean mine = m.sender().equals(os.data.number), other = c.group && !mine, named = other && firstOfRun(c, i);
			PhoneData.VoiceNote voice = os.data.voice(m.photo());
			boolean photo = m.photo() != 0 && voice == null, loc = m.loc() != null;
			float bh, bw, widest = 0, ph = photo ? photoHeight(os, m.photo(), photoW) : 0;
			g.setFont(textFont);
			if (voice != null) {
				bh = VOICE_H;
				bw = Math.min(maxBubble - (other ? gutter : 0), 136f);
			} else if (loc) {
				bh = LOC_H;
				bw = Math.min(maxBubble - (other ? gutter : 0), 118f);
			} else if (photo) {
				bh = ph + 5;
				bw = photoW + 5;
			} else {
				bh = lines.size() * lineH + 2 * pad - 2;
				for (String line : lines) {
					widest = Math.max(widest, Ui.textWidth(g, line));
				}
				bw = widest + 2 * pad;
			}
			float bx = mine ? x + w - MARGIN - bw : x + MARGIN + (other ? gutter : 0);
			boolean showTime = !joined(c, i);
			float by = cursor - gapBelow(c, i) - bh;
			if (by < bottom) {
				g.setColor(mine ? accent : Color.WHITE);
				g.fill(new RoundRectangle2D.Float(bx, by, bw, bh, 10, 10));
				if (!mine) {
					g.setStroke(new BasicStroke(0.6f));
					g.setColor(LINE);
					g.draw(new RoundRectangle2D.Float(bx, by, bw, bh, 10, 10));
				}
				if (loc) {
					drawLocationBubble(g, os, m, mine, bx, by, bw, bh, Math.max(by, top), Math.min(by + bh, bottom), accent);
				}
				if (voice != null) {
					drawVoiceBubble(g, os, c, m, voice, mine, bx, by, bw, bh, Math.max(by, top), Math.min(by + bh, bottom), accent);
				}
				if (photo) {
					drawPhotoBubble(g, os, m, bx + 2.5f, by + 2.5f, photoW, ph, Math.max(by, top), Math.min(by + bh, bottom));
				}
				g.setColor(mine ? Color.WHITE : INK);
				g.setFont(textFont);
				for (int l = 0; l < lines.size(); l++) {
					Ui.text(g, lines.get(l), bx + pad, by + pad + 6.6f + l * lineH);
				}
				g.setColor(MUTED);
				g.setFont(Ui.font(Font.PLAIN, 5.8f));
				if (showTime) {
					String when = shortTime(m.time());
					Ui.text(g, when, mine ? x + w - MARGIN - Ui.textWidth(g, when) - 1 : bx + 1, by + bh + 6.6f);
				}
				if (named) {
					String name = os.data.displayName(m.sender());
					g.setFont(Ui.font(Font.BOLD, 6.4f));
					g.setColor(nameColor(m.sender()));
					Ui.text(g, name, bx + 2, by - 2.4f);
					avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, m.sender(), m.sender(), name, x + MARGIN + avR, by + avR, avR);
				}
			}
			cursor = by - (named ? 8 : 0);
		}
		if (c.messages.isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 8.4f));
			Ui.centered(g, Lang.t("handyphone.messages.say_hi"), x + w / 2f, top + viewH / 2f);
		}
		g.setClip(oldClip);

		// Cabeçalho da conversa.
		g.setColor(new Color(0xE6E8EE));
		g.fill(new Rectangle2D.Float(x, y, w, headH));
		g.setColor(LINE);
		g.fill(new Rectangle2D.Float(x, y + headH - 0.6f, w, 0.6f));
		String title = os.data.titleOf(c), peer = os.data.peerOf(c);
		boolean unknown = peer != null && !os.data.contacts.containsKey(peer);
		boolean blockedPeer = peer != null && os.data.isBlocked(peer);
		// O botão do menu (três pontos) fica na ponta direita; o resto do cabeçalho se ajusta à esquerda dele.
		float menuX = x + w - MARGIN - 14, right = menuX - 4;
		// Conversa direta, com ligações disponíveis e sem bloqueio: o botão de ligar fica ao lado do menu.
		boolean canCall = (peer != null || c.group) && os.data.callsAvailable && !blockedPeer;
		if (canCall) {
			callButton(g, "call", right - 8, y + headH / 2f, 15, () -> {
				if (c.group) {
					os.callGroup(c.id);
				} else {
					os.callFromChat(peer);
				}
			});
			right -= 20;
		}
		// A foto de perfil (ou a inicial) ao lado do nome: do grupo ou da outra pessoa.
		float titleX = x + MARGIN;
		if (c.group || peer != null) {
			float ar = Math.min(7.5f, headH / 2f - 2.5f);
			if (c.group) {
				avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_GROUP, String.valueOf(c.id), "g" + c.id, "#", titleX + ar, y + headH / 2f, ar);
			} else {
				avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, peer, peer, title, titleX + ar, y + headH / 2f, ar);
			}
			titleX += 2 * ar + 5;
		}
		// "Digitando…" embaixo do nome (no grupo, com o nome de quem digita).
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 9.2f));
		Ui.text(g, fit(g, title, right - titleX - (unknown || blockedPeer ? 50 : c.group ? 58 : 0)), titleX, y + 13.4f);
		if (c.group) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 6.6f));
			String count = Lang.plural("handyphone.messages.people", c.members.size());
			Ui.text(g, count, right - Ui.textWidth(g, count), y + 13f);
		} else if (blockedPeer) {
			g.setColor(new Color(0xC8463C));
			g.setFont(Ui.font(Font.BOLD, 6.8f));
			String label = Lang.t("handyphone.messages.blocked_tag");
			Ui.text(g, label, right - Ui.textWidth(g, label), y + 12.6f);
		} else if (unknown) {
			boolean down = hit("save", right - 50, y + 3, 50, 14, PhoneSound.BUTTON, () -> os.editContact(null, peer));
			g.setColor(down ? Ui.shade(accent, 0.8f) : accent);
			g.fill(new RoundRectangle2D.Float(right - 50, y + 3, 50, 14, 14, 14));
			g.setColor(Color.WHITE);
			g.setFont(Ui.font(Font.BOLD, 6.8f));
			Ui.centered(g, Lang.t("handyphone.messages.add_contact"), right - 25, y + 12.6f);
		}
		boolean menuDown = hit("menu", menuX - 3, y + 1, 20, headH - 2, PhoneSound.BUTTON, () -> chatMenu = !chatMenu);
		g.setColor(menuDown || chatMenu ? INK : MUTED);
		for (int dot = 0; dot < 3; dot++) {
			g.fill(new Ellipse2D.Float(menuX + 5.2f, y + 5.2f + dot * 3.6f, 2.2f, 2.2f));
		}

		// Campo de digitação e botão de enviar.
		float iy = y + h - inputH;
		g.setColor(new Color(0xE6E8EE));
		g.fill(new Rectangle2D.Float(x, iy, w, inputH));
		if (micMode != 0 && !os.voiceRecording()) {
			micMode = 0;
		}
		if (micMode != 0) {
			drawRecording(g, os, x, iy, w, inputH, accent);
		} else {
			drawAttach(g, os, x + MARGIN - 4, iy + inputH / 2f, accent);
			// O botão de localização só existe se o servidor deixa mandar localização.
			float shift = os.data.map.messagesEnabled ? 20 : 0;
			if (os.data.map.messagesEnabled) {
				drawLocationButton(g, os, x + MARGIN + 16, iy + inputH / 2f, accent);
			}
			field(g, os, "input", input, Lang.t("handyphone.messages.input_hint"), x + MARGIN + 14 + shift, iy + 3, w - 2 * MARGIN - 36 - shift, inputH - 6, accent);
			float sx = x + w - MARGIN - 9, sy = iy + inputH / 2f;
			if (input.value().isEmpty() && os.data.voiceEnabled) {
				// Campo vazio: o botão vira o microfone (segurar grava, soltar manda; um toque rápido trava a gravação).
				boolean down = hit("mic", sx - 11, iy + 2, 22, inputH - 4, null, () -> { });
				boolean off = os.voiceBlocked() != null;
				g.setColor(off ? new Color(0xB8BCC6) : down ? Ui.shade(accent, 0.8f) : accent);
				g.fill(new Ellipse2D.Float(sx - 9, sy - 9, 18, 18));
				micIcon(g, sx, sy, 1f, Color.WHITE);
			} else {
				boolean down = hit("send", sx - 11, iy + 2, 22, inputH - 4, PhoneSound.BUTTON, () -> send(os));
				g.setColor(down ? Ui.shade(accent, 0.8f) : accent);
				g.fill(new Ellipse2D.Float(sx - 9, sy - 9, 18, 18));
				sendIcon(g, sx, sy);
			}
		}
		if (locationMenu) {
			drawLocationMenu(g, os, x, y + headH, w, h - headH - inputH, accent);
		}
		if (chatMenu) {
			drawChatMenu(g, os, c, x, y, w, h, headH);
		}
	}

	private static void sendIcon(Graphics2D g, float sx, float sy) {
		Path2D plane = new Path2D.Float();
		plane.moveTo(sx - 3.6f, sy - 4.4f);
		plane.lineTo(sx + 4.8f, sy);
		plane.lineTo(sx - 3.6f, sy + 4.4f);
		plane.lineTo(sx - 1.8f, sy);
		plane.closePath();
		g.setColor(Color.WHITE);
		g.fill(plane);
	}

	/** O microfone: cápsula, arco e pé, centrado em (cx, cy). */
	static void micIcon(Graphics2D g, float cx, float cy, float s, Color color) {
		g.setColor(color);
		g.fill(new RoundRectangle2D.Float(cx - 2.2f * s, cy - 5.4f * s, 4.4f * s, 7.4f * s, 4.4f * s, 4.4f * s));
		g.setStroke(new BasicStroke(1.1f * s, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(new java.awt.geom.Arc2D.Float(cx - 3.8f * s, cy - 3.6f * s, 7.6f * s, 7.2f * s, 180, 180, java.awt.geom.Arc2D.OPEN));
		g.draw(new java.awt.geom.Line2D.Float(cx, cy + 3.6f * s, cx, cy + 5.2f * s));
		g.draw(new java.awt.geom.Line2D.Float(cx - 2f * s, cy + 5.2f * s, cx + 2f * s, cy + 5.2f * s));
	}

	/** 75000 ms vira "1:15". */
	static String voiceTime(long ms) {
		long sec = Math.max(0, ms) / 1000;
		return sec / 60 + ":" + (sec % 60 < 10 ? "0" : "") + sec % 60;
	}

	/** A barra de baixo enquanto grava: segurando (deslize para cancelar) ou travada (lixeira, onda ao vivo e enviar). */
	private void drawRecording(Graphics2D g, PhoneOS os, float x, float iy, float w, float inputH, Color accent) {
		float cy = iy + inputH / 2f, sx = x + w - MARGIN - 9;
		double secs = os.voiceRecordSeconds();
		boolean silent = secs > 1.2 && !VoiceMic.anyAudio();
		float left = x + MARGIN;
		if (micMode == 2) {
			boolean down = hit("voice:cancel", left - 4, iy + 2, 22, inputH - 4, PhoneSound.KEY_DELETE, () -> {
				os.voiceCancel();
				micMode = 0;
			});
			trashIcon(g, left + 5, cy, down ? INK : MUTED);
			left += 20;
		}
		// Ponto vermelho piscando e o tempo.
		boolean on = (long) (secs * 2) % 2 == 0;
		g.setColor(new Color(0xE5484D, false));
		if (on) {
			g.fill(new Ellipse2D.Float(left, cy - 2.8f, 5.6f, 5.6f));
		}
		g.setColor(INK);
		g.setFont(Ui.font(Font.PLAIN, 8f));
		String t = voiceTime((long) (secs * 1000));
		Ui.text(g, t, left + 9, cy + 2.9f);
		float from = left + 11 + Ui.textWidth(g, t) + 6, to = sx - 15;
		if (silent) {
			g.setColor(new Color(0xC8463C));
			g.setFont(Ui.font(Font.PLAIN, 6.6f));
			Ui.text(g, fit(g, Lang.t(os.voiceSilentKey()), to - from), from, cy + 2.4f);
		} else if (micMode == 2) {
			int n = Math.max(4, (int) ((to - from) / 3f));
			float[] levels = VoiceMic.recentLevels(n);
			g.setColor(accent);
			for (int i = 0; i < n; i++) {
				float bh = 1.6f + levels[i] * 13f;
				g.fill(new RoundRectangle2D.Float(from + i * 3f, cy - bh / 2f, 1.8f, bh, 1.8f, 1.8f));
			}
		} else {
			float drag = Math.max(0, Math.min(40, micDownX - pointerX));
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.4f));
			String hint = Lang.t("handyphone.voice.slide_cancel");
			float hw = Ui.textWidth(g, hint);
			Ui.text(g, fit(g, hint, to - from), Math.max(from, (from + to - hw) / 2f - drag), cy + 2.6f);
		}
		if (micMode == 2) {
			boolean down = hit("voice:send", sx - 11, iy + 2, 22, inputH - 4, null, () -> {
				os.voiceSend();
				micMode = 0;
			});
			g.setColor(down ? Ui.shade(accent, 0.8f) : accent);
			g.fill(new Ellipse2D.Float(sx - 9, cy - 9, 18, 18));
			sendIcon(g, sx, cy);
		} else {
			// Segurando: o microfone cresce embaixo do dedo.
			hit("mic", sx - 11, iy + 2, 22, inputH - 4, null, () -> { });
			g.setColor(accent);
			g.fill(new Ellipse2D.Float(sx - 11.5f, cy - 11.5f, 23, 23));
			micIcon(g, sx, cy, 1.15f, Color.WHITE);
		}
	}

	private static void trashIcon(Graphics2D g, float cx, float cy, Color color) {
		g.setColor(color);
		g.setStroke(new BasicStroke(1.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(new java.awt.geom.Line2D.Float(cx - 4.4f, cy - 3.6f, cx + 4.4f, cy - 3.6f));
		g.draw(new java.awt.geom.Line2D.Float(cx - 1.4f, cy - 5f, cx + 1.4f, cy - 5f));
		Path2D can = new Path2D.Float();
		can.moveTo(cx - 3.4f, cy - 3.6f);
		can.lineTo(cx - 2.8f, cy + 5f);
		can.lineTo(cx + 2.8f, cy + 5f);
		can.lineTo(cx + 3.4f, cy - 3.6f);
		g.draw(can);
		g.draw(new java.awt.geom.Line2D.Float(cx - 0.9f, cy - 1.6f, cx - 0.7f, cy + 3f));
		g.draw(new java.awt.geom.Line2D.Float(cx + 0.9f, cy - 1.6f, cx + 0.7f, cy + 3f));
	}

	/**
	 * Balão de voz: tocar/pausar, onda com o que já tocou, tempo, e à direita a velocidade (na que está aberta) ou o microfone (cor de
	 * destaque = ainda não ouvida). Expirada: só o aviso.
	 */
	private void drawVoiceBubble(Graphics2D g, PhoneOS os, Conversation c, Message m, PhoneData.VoiceNote note, boolean mine, float x, float y, float w,
		float h, float hitTop, float hitBottom, Color accent) {
		Color strong = mine ? Color.WHITE : accent;
		Color faint = mine ? new Color(255, 255, 255, 115) : new Color(0xC4C8D2);
		Color text = mine ? new Color(255, 255, 255, 215) : MUTED;
		float cx = x + 14, cy = y + h / 2f;
		if (note.expired()) {
			micIcon(g, cx, cy, 0.9f, faint);
			g.setColor(text);
			g.setFont(Ui.font(Font.ITALIC, 7.2f));
			Ui.text(g, fit(g, Lang.t("handyphone.voice.expired"), w - 30), x + 26, cy + 2.6f);
			return;
		}
		PhoneOS.VoicePlay p = os.voicePlaying();
		boolean active = p != null && p.id == m.photo();
		boolean playing = active && p.state == PhoneOS.VoicePlay.State.PLAYING;
		boolean loading = active && p.state == PhoneOS.VoicePlay.State.LOADING;
		boolean failed = active && p.state == PhoneOS.VoicePlay.State.ERROR;
		long dur = active && p.pcm != null ? p.durationMs() : note.durationMs();
		long pos = active ? p.positionMs : 0;
		float progress = dur > 0 && active ? Math.min(1f, (float) pos / dur) : 0;

		boolean visible = hitBottom - hitTop > 2;
		float rightW = 24;
		if (visible) {
			hit("voice:" + m.seq(), x, hitTop, w - rightW, hitBottom - hitTop, null, () -> os.voiceToggle(m.photo(), c.id, m.seq(), mine));
		}
		// Botão de tocar.
		g.setColor(strong);
		g.fill(new Ellipse2D.Float(cx - 9, cy - 9, 18, 18));
		Color glyph = mine ? accent : Color.WHITE;
		g.setColor(glyph);
		if (loading) {
			g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.draw(new java.awt.geom.Arc2D.Float(cx - 4.5f, cy - 4.5f, 9, 9, (float) (-os.time * 360 % 360), 260, java.awt.geom.Arc2D.OPEN));
		} else if (playing) {
			g.fill(new RoundRectangle2D.Float(cx - 3.6f, cy - 4.2f, 2.6f, 8.4f, 1.2f, 1.2f));
			g.fill(new RoundRectangle2D.Float(cx + 1f, cy - 4.2f, 2.6f, 8.4f, 1.2f, 1.2f));
		} else {
			Path2D tri = new Path2D.Float();
			tri.moveTo(cx - 2.6f, cy - 4.6f);
			tri.lineTo(cx + 4.6f, cy);
			tri.lineTo(cx - 2.6f, cy + 4.6f);
			tri.closePath();
			g.fill(tri);
		}
		// Onda: barras da gravação, as que já tocaram na cor forte.
		float wx = x + 27, ww = w - 27 - rightW - 2, mid = y + 12.5f;
		int n = Math.max(8, (int) (ww / 2.9f));
		byte[] wave = note.wave();
		for (int i = 0; i < n; i++) {
			int v = 20;
			if (wave != null && wave.length > 0) {
				int a = i * wave.length / n, b = Math.max(a + 1, (i + 1) * wave.length / n);
				v = 0;
				for (int k = a; k < b && k < wave.length; k++) {
					v = Math.max(v, wave[k] & 0xFF);
				}
			}
			float bh = 1.8f + v / 255f * 12f;
			g.setColor((i + 0.5f) / n <= progress ? strong : faint);
			g.fill(new RoundRectangle2D.Float(wx + i * 2.9f, mid - bh / 2f, 1.8f, bh, 1.8f, 1.8f));
		}
		if (active && !loading) {
			g.setColor(strong);
			g.fill(new Ellipse2D.Float(wx + progress * (n * 2.9f) - 2.6f, mid - 2.6f, 5.2f, 5.2f));
		}
		g.setColor(failed ? new Color(0xC8463C) : text);
		g.setFont(Ui.font(Font.PLAIN, 5.8f));
		Ui.text(g, failed ? Lang.t("handyphone.voice.error") : voiceTime(active && pos > 0 ? pos : dur), wx, y + h - 3.4f);
		// À direita: a velocidade enquanto esta toca; senão o microfone (destaque = não ouvida).
		float rx = x + w - rightW / 2f - 2;
		if (active && !failed) {
			String label = speedLabel(os.voiceSpeed());
			g.setFont(Ui.font(Font.BOLD, 6.4f));
			float lw = Math.max(16, Ui.textWidth(g, label) + 6);
			boolean down = visible && hit("voicespeed:" + m.seq(), rx - 11, hitTop, 22, hitBottom - hitTop, PhoneSound.BUTTON, os::voiceCycleSpeed);
			g.setColor(mine ? new Color(255, 255, 255, down ? 90 : 60) : new Color(down ? 0xC4C8D2 : 0xE2E4EA));
			g.fill(new RoundRectangle2D.Float(rx - lw / 2f, cy - 6, lw, 12, 12, 12));
			g.setColor(mine ? Color.WHITE : INK);
			Ui.centered(g, label, rx, cy + 2.3f);
		} else {
			boolean unheard = !note.heard();
			Color micColor = mine ? (note.heard() ? Color.WHITE : new Color(255, 255, 255, 130)) : unheard ? accent : faint;
			micIcon(g, rx, cy, 0.95f, micColor);
		}
	}

	private static String speedLabel(float speed) {
		return speed == 1f ? "1x" : speed == 2f ? "2x" : Lang.decimal(speed) + "x";
	}

	/** Menu do cabeçalho: bloquear (ou desbloquear) o número, numa conversa individual; sair do grupo, num grupo. */
	private void drawChatMenu(Graphics2D g, PhoneOS os, Conversation c, float x, float y, float w, float h, float headH) {
		hit("menuscrim", x, y, w, h, null, () -> chatMenu = false);
		String peer = os.data.peerOf(c);
		boolean blocked = peer != null && os.data.isBlocked(peer);
		String label = Lang.t(c.group ? "handyphone.messages.menu.leave" : blocked ? "handyphone.block.menu_unblock" : "handyphone.block.menu_block");
		boolean info = c.group && os.data.groupsV2;
		float mw = 120, mh = info ? 49 : 26, mx = x + w - MARGIN - mw, my = y + headH + 2;
		g.setColor(new Color(0, 0, 0, 50));
		g.fill(new RoundRectangle2D.Float(mx, my + 1.5f, mw, mh, 10, 10));
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(mx, my, mw, mh, 10, 10));
		hit("menubg", mx, my, mw, mh, null, () -> { });
		if (info) {
			button(g, "menu:info", Lang.t("handyphone.messages.menu.info"), mx + 4, my + 3, mw - 8, 20, new Color(0x5B6170), () -> {
				chatMenu = false;
				openInfo(os, c);
			});
			my += 23;
		}
		button(g, "menuitem", label, mx + 4, my + 3, mw - 8, 20, c.group || !blocked ? new Color(0xD14336) : Ui.shade(new Color(0x1FAF38), 0.9f), () -> {
			chatMenu = false;
			if (c.group) {
				os.confirm(Lang.t("handyphone.messages.leave.title"), Lang.t("handyphone.messages.leave.text", c.title), Lang.t("handyphone.messages.leave.confirm"), true, () -> {
					os.backend.leaveGroup(c.id);
					show(View.LIST);
				});
			} else if (blocked) {
				os.backend.block(peer, false);
				os.notify(Lang.t("handyphone.banner.blocked"), Lang.t("handyphone.block.unblocked", PhoneData.formatNumber(peer)), -1);
			} else if (peer != null) {
				os.confirm(Lang.t("handyphone.block.confirm_title", os.data.displayName(peer)),
					Lang.t("handyphone.block.confirm_text"), Lang.t("handyphone.block.confirm_button"), true,
					() -> os.backend.block(peer, true));
			}
		});
	}

	/** Botão de localização (alfinete) ao lado do clipe. */
	private void drawLocationButton(Graphics2D g, PhoneOS os, float x, float cy, Color accent) {
		boolean down = hit("locbtn", x - 2, cy - 11, 24, 22, PhoneSound.BUTTON, () -> locationMenu = !locationMenu);
		g.setColor(down || locationMenu ? PRESSED : new Color(0xD3D5DD));
		g.fill(new Ellipse2D.Float(x, cy - 9, 18, 18));
		MapApp.pin(g, x + 9, cy + 6, 0.62f, down ? Ui.shade(accent, 0.8f) : accent);
	}

	/** Duas opções sobre a linha de digitação; tocar fora fecha. */
	private void drawLocationMenu(Graphics2D g, PhoneOS os, float x, float top, float w, float viewH, Color accent) {
		hit("locscrim", x, top, w, viewH, null, () -> locationMenu = false);
		float mw = 124, mh = 54, mx = x + MARGIN, my = top + viewH - mh - 4;
		g.setColor(new Color(0, 0, 0, 50));
		g.fill(new RoundRectangle2D.Float(mx, my + 1.5f, mw, mh, 10, 10));
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(mx, my, mw, mh, 10, 10));
		hit("locmenubg", mx, my, mw, mh, null, () -> { });
		button(g, "sendloc", Lang.t("handyphone.messages.loc.send"), mx + 5, my + 5, mw - 10, 20, accent, () -> {
			locationMenu = false;
			os.backend.sendLocation(chatId);
			os.playSound(PhoneSound.MESSAGE_SENT);
			chatScroll = 0;
		});
		button(g, "pickloc", Lang.t("handyphone.messages.loc.pick"), mx + 5, my + 29, mw - 10, 20, Ui.shade(accent, 0.8f), () -> {
			locationMenu = false;
			os.pickPointFor(chatId);
		});
	}

	/** Cartão da mensagem de localização: ícone, "Localização" ou "Ponto marcado", coordenadas e distância; tocar abre no Mapa. */
	private void drawLocationBubble(Graphics2D g, PhoneOS os, Message m, boolean mine, float x, float y, float w, float h, float hitTop, float hitBottom, Color accent) {
		PhoneData.Loc loc = m.loc();
		g.setColor(mine ? new Color(255, 255, 255, 46) : new Color(0xEEF0F4));
		g.fill(new RoundRectangle2D.Float(x + 2.5f, y + 2.5f, w - 5, h - 5, 8, 8));
		g.setColor(Color.WHITE);
		g.fill(new Ellipse2D.Float(x + 6, y + h / 2f - 9, 18, 18));
		MapApp.pin(g, x + 15, y + h / 2f + 6.5f, 0.7f, loc.stamped() ? new Color(0xE5392E) : new Color(0x1F9E89));
		Color main = mine ? Color.WHITE : INK, sub = mine ? new Color(255, 255, 255, 215) : MUTED;
		g.setColor(main);
		g.setFont(Ui.font(Font.BOLD, 7.8f));
		// O tipo vem sempre do celular e fica separado do nome: um local salvo vira "Local salvo: <nome>", então um nome
		// escolhido por outro jogador nunca se passa por "Localização" (a posição carimbada pelo servidor).
		String title = !loc.label().isEmpty() ? Lang.t("handyphone.preview.place", loc.label()) : Lang.t(loc.stamped() ? "handyphone.preview.location" : "handyphone.preview.pin");
		Ui.text(g, fit(g, title, w - 34), x + 28, y + 13);
		g.setColor(sub);
		g.setFont(Ui.font(Font.PLAIN, 6.6f));
		Ui.text(g, fit(g, Geo.coords(loc.x(), loc.hasY(), loc.y(), loc.z()), w - 34), x + 28, y + 23.5f);
		String distance = Geo.distanceFrom(os.data.self, loc.dimension(), loc.x(), loc.z());
		Ui.text(g, fit(g, distance.isEmpty() ? Lang.t("handyphone.messages.loc.tap_to_open") : distance, w - 34), x + 28, y + 33);
		if (hitBottom - hitTop > 2) {
			String who = os.data.displayName(m.sender());
			hit("loc:" + m.seq(), x, hitTop, w, hitBottom - hitTop, PhoneSound.LIST_ITEM, () -> os.openMapAt(
				(!loc.label().isEmpty() ? Lang.t("handyphone.messages.loc.place_from", loc.label(), who) : Lang.t(loc.stamped() ? "handyphone.messages.loc.stamped_from" : "handyphone.messages.loc.pin_from", who)), loc.dimension(), loc.x(), loc.hasY(), loc.y(), loc.z(), null
			));
		}
	}

	/** Altura da miniatura dentro do balão, pela proporção dela (4:3 enquanto não chegou). */
	private static float photoHeight(PhoneOS os, long photoId, float width) {
		BufferedImage thumb = os.data.photos.thumb(photoId, os.backend, os.time);
		float ratio = thumb != null ? (float) thumb.getHeight() / thumb.getWidth() : 0.75f;
		return width * Math.max(0.6f, Math.min(1.5f, ratio));
	}

	/** Miniatura dentro do balão; tocar nela abre a foto inteira. */
	private void drawPhotoBubble(Graphics2D g, PhoneOS os, Message m, float x, float y, float w, float h, float hitTop, float hitBottom) {
		BufferedImage thumb = os.data.photos.thumb(m.photo(), os.backend, os.time);
		if (thumb != null) {
			drawCover(g, thumb, x, y, w, h, 8);
		} else {
			g.setColor(new Color(0xD3D5DD));
			g.fill(new RoundRectangle2D.Float(x, y, w, h, 8, 8));
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.2f));
			Ui.centered(g, os.data.photos.isGone(m.photo()) ? Lang.t("handyphone.photo.deleted") : Lang.t("handyphone.loading"), x + w / 2f, y + h / 2f + 2.6f);
		}
		PhoneData.GalleryClip clip = os.data.clip(m.photo());
		if (clip != null) {
			// Clipe de vídeo (1.6): o mesmo balão, com o triângulo de tocar no meio e a duração.
			ClipViewer.drawBigPlay(g, x + w / 2f, y + h / 2f);
			GalleryApp.drawClipBadge(g, x, y, Math.min(w, h), clip.durationMs());
		}
		if (hitBottom - hitTop > 2 && !os.data.photos.isGone(m.photo())) {
			hit("photo:" + m.seq(), x, hitTop, w, hitBottom - hitTop, PhoneSound.LIST_ITEM, () -> {
				if (os.data.clip(m.photo()) != null) {
					clipViewer.open(m.photo(), os, false);
					show(View.CLIP);
				} else {
					openPhoto(os, m.photo(), m.sender());
				}
			});
		}
	}

	private void openPhoto(PhoneOS os, long photoId, String sender) {
		viewer.open(photoId, os, sender);
		show(View.PHOTO);
	}

	/** Botão de anexar (clipe): abre a galeria para escolher a foto a enviar nesta conversa. */
	private void drawAttach(Graphics2D g, PhoneOS os, float x, float cy, Color accent) {
		boolean down = hit("attach", x - 2, cy - 11, 24, 22, PhoneSound.BUTTON, () -> os.openGalleryToSend(chatId));
		g.setColor(down ? PRESSED : new Color(0xD3D5DD));
		g.fill(new Ellipse2D.Float(x, cy - 9, 18, 18));
		// Ícone de foto: moldura, sol e montanha.
		g.setColor(down ? Ui.shade(accent, 0.8f) : accent);
		g.setStroke(new BasicStroke(1.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(new RoundRectangle2D.Float(x + 4, cy - 5, 10, 9, 2.5f, 2.5f));
		g.fill(new Ellipse2D.Float(x + 10, cy - 3.6f, 2, 2));
		Path2D hill = new Path2D.Float();
		hill.moveTo(x + 4.6f, cy + 3.4f);
		hill.lineTo(x + 8, cy - 0.4f);
		hill.lineTo(x + 10.4f, cy + 1.8f);
		hill.lineTo(x + 11.6f, cy + 0.6f);
		hill.lineTo(x + 13.4f, cy + 3.4f);
		g.fill(hill);
	}

	private static Color nameColor(String number) {
		return Color.getHSBColor((number.hashCode() & 0xFFFF) / 65535f, 0.6f, 0.62f);
	}

	private record WrapKey(String text, int widthBits, java.awt.Font font) {
	}

	/** As últimas quebras de linha (o chat redesenha as mesmas mensagens a cada quadro; texto sem espaços, como CJK, custa caro de medir). */
	private static final java.util.Map<WrapKey, List<String>> WRAPS = new java.util.LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<WrapKey, List<String>> eldest) {
			return size() > 512;
		}
	};

	/** Quebra o texto em linhas que cabem na largura; palavras enormes são partidas (por grafema: nunca no meio de um emoji). */
	static List<String> wrap(Graphics2D g, String text, float width) {
		WrapKey key = new WrapKey(text, Float.floatToIntBits(width), g.getFont());
		synchronized (WRAPS) {
			List<String> cached = WRAPS.get(key);
			if (cached != null) {
				return cached;
			}
		}
		List<String> lines = List.copyOf(wrapUncached(g, text, width));
		synchronized (WRAPS) {
			WRAPS.put(key, lines);
		}
		return lines;
	}

	private static List<String> wrapUncached(Graphics2D g, String text, float width) {
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			while (Ui.textWidth(g, word) > width) {
				if (!line.isEmpty()) {
					lines.add(line.toString());
					line.setLength(0);
				}
				// O maior começo da palavra que cabe (pelo menos um grafema; nunca no meio de um emoji).
				int end = TextFallback.fitPrefix(g, word, width);
				lines.add(word.substring(0, end));
				word = word.substring(end);
			}
			String candidate = line.isEmpty() ? word : line + " " + word;
			if (Ui.textWidth(g, candidate) > width) {
				lines.add(line.toString());
				line.setLength(0);
				line.append(word);
			} else {
				line.setLength(0);
				line.append(candidate);
			}
		}
		if (!line.isEmpty() || lines.isEmpty()) {
			lines.add(line.toString());
		}
		return lines;
	}

	/** Hora se for de hoje, senão o dia. */
	private static String shortTime(long millis) {
		LocalDateTime when = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault());
		return when.toLocalDate().equals(LocalDate.now()) ? when.format(Lang.format("handyphone.format.time")) : when.format(Lang.format("handyphone.format.day"));
	}
}
