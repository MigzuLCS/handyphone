package dev.migzu.handyphone.client.os;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * A tela da ligação: chamando, chamada recebida, em ligação e encerrada, desenhada sobre a tela inteira do aparelho (e a
 * barra verde, quando ela foi minimizada). Igual nos quatro temas no que importa (os botões ficam no mesmo lugar); o tema só
 * troca o visual do fundo. Não decide nada: o estado da ligação vem do servidor ({@link PhoneData.Call}).
 */
final class CallScreen extends AppContent {
	private static final Color GREEN = new Color(0x2FB75A), RED = new Color(0xE5392E);
	private static final float BAR_H = 14f;

	/** Cores do fundo por tema: {topo, base}. */
	private static Color[] palette(String themeId) {
		return switch (themeId) {
			case "aero" -> new Color[] {new Color(0x1B93BA), new Color(0x0B4D6E)};
			case "flat" -> new Color[] {new Color(0x263040), new Color(0x161B25)};
			case "modern" -> new Color[] {new Color(0x211B3A), new Color(0x0C0A14)};
			default -> new Color[] {new Color(0x1E4F86), new Color(0x0A2342)};
		};
	}

	/**
	 * Centro de um botão redondo da tela, em coordenadas da face: {@code slot} -1 = esquerda (Recusar, Mudo), 0 = centro
	 * (Cancelar), 1 = direita (Atender, Desligar). Os testes tocam por aqui.
	 */
	static float[] buttonCenter(float[] screen, int slot) {
		float cx = screen[0] + screen[2] / 2f, top = screen[1] + screen[3] - 82;
		return new float[] {cx + slot * 38, top + 17};
	}

	/** Retângulo da barra minimizada (em coordenadas da face). */
	static float[] barRect(float[] screen) {
		return new float[] {screen[0], screen[1], screen[2], BAR_H};
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		if (!os.callScreenVisible()) {
			drawBar(g, os, new float[] {x, y, w, h});
			return;
		}
		PhoneData.Call call = os.data.call;
		boolean modern = "modern".equals(os.themeId()), aero = "aero".equals(os.themeId()), retro = "retro".equals(os.themeId());
		Color[] colors = palette(os.themeId());
		g.setPaint(new GradientPaint(x, y, colors[0], x, y + h, colors[1]));
		g.fill(new Rectangle2D.Float(x, y, w, h));
		if (aero) {
			// Brilho de vidro na metade de cima.
			g.setPaint(new GradientPaint(x, y, new Color(255, 255, 255, 70), x, y + h * 0.5f, new Color(255, 255, 255, 0)));
			g.fill(new Rectangle2D.Float(x, y, w, h * 0.5f));
		}
		g.setStroke(new BasicStroke(1f));
		if (os.callVideoMode() && !os.isStill()) {
			// Videochamada (1.8). A vista de fora nunca leva vídeo: só a tela genérica.
			drawVideoCall(g, os, call, x, y, w, h);
			return;
		}

		boolean group = call.conversation != 0;
		PhoneData.Conversation groupConversation = group ? os.data.conversation(call.conversation) : null;
		String peer = call.firstNumber();
		String name = group ? (groupConversation != null ? groupConversation.title : Lang.t("handyphone.call.group_default")) : peer.isEmpty() ? "" : os.data.displayName(peer);
		boolean known = !group && !peer.isEmpty() && os.data.contacts.containsKey(peer);
		if (os.isStill()) {
			// Vista de fora (1.7): só "Em ligação", sem nome, número nem tempo.
			name = Lang.t("handyphone.still.in_call");
		}
		float cx = x + w / 2f;

		// Situação.
		String status = switch (call.state) {
			case PhoneData.CALL_OUTGOING -> Lang.t("handyphone.call.calling") + ".".repeat(1 + (int) (os.time * 2.5) % 3);
			case PhoneData.CALL_INCOMING -> Lang.t("handyphone.call.incoming");
			case PhoneData.CALL_ACTIVE -> os.isStill() ? "" : duration((PhoneClock.millis() - call.answeredLocalMs) / 1000);
			default -> endedText(call);
		};
		g.setColor(new Color(255, 255, 255, 190));
		g.setFont(Ui.font(retro ? Font.BOLD : Font.PLAIN, 8.6f));
		Ui.centered(g, status, cx, y + 54);

		// Quem é.
		float avatarY = y + 96;
		pulse(g, os, cx, avatarY, call.state == PhoneData.CALL_INCOMING || call.state == PhoneData.CALL_OUTGOING);
		if (known) {
			avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, peer, peer, name, cx, avatarY, 27);
		} else {
			// Número que não é contato: um boneco no lugar da inicial (que seria só o primeiro dígito).
			g.setColor(new Color(255, 255, 255, 60));
			g.fill(new Ellipse2D.Float(cx - 27, avatarY - 27, 54, 54));
			AffineTransform t = g.getTransform();
			g.translate(cx - 17 * 1.1f, avatarY - 17 * 1.1f);
			g.scale(1.1f, 1.1f);
			Ui.glyph(g, "contacts", new Color(255, 255, 255, 215), new Color(0, 0, 0, 0));
			g.setTransform(t);
			g.setStroke(new BasicStroke(1f));
		}
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 13f));
		Ui.centered(g, fit(g, name.isEmpty() ? Lang.t("handyphone.call.default_name") : name, w - 24), cx, y + 148);
		String sub = "";
		if (known) {
			sub = PhoneData.formatNumber(peer);
		} else if (group) {
			int joined = 1;
			for (PhoneData.CallPart part : call.parts) {
				if (part.joined()) {
					joined++;
				}
			}
			sub = switch (call.state) {
				case PhoneData.CALL_INCOMING -> Lang.t("handyphone.call.called_you", os.data.displayName(peer));
				case PhoneData.CALL_OUTGOING -> Lang.t("handyphone.call.calling_group");
				case PhoneData.CALL_ACTIVE -> Lang.plural("handyphone.call.in_call", joined);
				default -> "";
			};
		}
		if (!sub.isEmpty()) {
			g.setColor(new Color(255, 255, 255, 150));
			g.setFont(Ui.font(Font.PLAIN, 8f));
			Ui.centered(g, fit(g, sub, w - 20), cx, y + 161);
		}

		float by = y + h - 82;
		// Em grupo, quem está na chamada e quem ainda toca; os avisos de voz de cada um ficam na linha dele.
		if (group && (call.state == PhoneData.CALL_ACTIVE || call.state == PhoneData.CALL_OUTGOING)) {
			// Se o aviso "você está sem voz" aparece (até duas linhas), a lista começa abaixo dele.
			float listTop = y + 172 + (call.voice ? 0 : 26);
			drawParts(g, os, call, x, listTop, w, by - 8 - listTop);
		}
		// Avisos de voz.
		if (call.state == PhoneData.CALL_ACTIVE) {
			drawVoiceWarning(g, os, call, cx, group ? y + 168 : y + 176, w);
		}

		switch (call.state) {
			case PhoneData.CALL_INCOMING -> {
				roundButton(g, "decline", Lang.t("handyphone.call.decline"), cx - 38, by, RED, true, () -> os.declineCall());
				roundButton(g, "answer", Lang.t("handyphone.call.answer"), cx + 38, by, GREEN, false, () -> os.answerCall());
			}
			case PhoneData.CALL_OUTGOING -> roundButton(g, "hangup", Lang.t("handyphone.cancel"), cx, by, RED, true, () -> os.declineCall());
			case PhoneData.CALL_ACTIVE -> {
				micButton(g, os, cx - 38, by, call.muted);
				if (os.data.videoAvailable && !os.isStill()) {
					cameraButton(g, os, cx, by + 2, 15);
				}
				roundButton(g, "hangup", Lang.t("handyphone.call.hangup"), cx + 38, by, RED, true, () -> os.declineCall());
			}
			default -> {
				// Encerrada: some sozinha; tocar na tela também a fecha.
				hit("close", x, y, w, h, null, () -> os.dismissCall());
			}
		}
		if (modern) {
			// Linha fina embaixo, como a barra de gestos do tema.
			g.setColor(new Color(255, 255, 255, 60));
			g.fill(new RoundRectangle2D.Float(cx - 20, y + h - 8, 40, 2.4f, 2, 2));
		}
	}

	/** As pessoas da chamada em grupo, uma por linha: bolinha verde = na chamada, cinza = ainda tocando; e as marcas de mudo e sem voz. */
	private void drawParts(Graphics2D g, PhoneOS os, PhoneData.Call call, float x, float top, float w, float room) {
		int rows = Math.max(0, (int) (room / 10.5f));
		if (rows == 0) {
			return;
		}
		java.util.List<PhoneData.CallPart> parts = call.parts;
		int shown = parts.size() <= rows ? parts.size() : Math.max(0, rows - 1);
		g.setFont(Ui.font(Font.PLAIN, 7.6f));
		for (int i = 0; i < shown; i++) {
			PhoneData.CallPart part = parts.get(i);
			float ry = top + i * 10.5f;
			g.setColor(part.joined() ? GREEN : new Color(255, 255, 255, 90));
			g.fill(new Ellipse2D.Float(x + 14, ry + 2, 5, 5));
			g.setColor(part.joined() ? Color.WHITE : new Color(255, 255, 255, 140));
			Ui.text(g, fit(g, os.data.displayName(part.number()), w - 90), x + 24, ry + 7.6f);
			String mark = !part.joined() ? Lang.t("handyphone.call.mark.calling") : part.muted() ? Lang.t("handyphone.call.mark.muted") : !part.voice() ? Lang.t("handyphone.call.mark.no_voice") : "";
			if (!mark.isEmpty()) {
				g.setColor(part.joined() && !part.muted() ? new Color(0xFFD27A) : new Color(255, 255, 255, 120));
				Ui.text(g, mark, x + w - 14 - Ui.textWidth(g, mark), ry + 7.6f);
			}
		}
		if (shown < parts.size()) {
			g.setColor(new Color(255, 255, 255, 120));
			Ui.text(g, Lang.plural("handyphone.call.more", parts.size() - shown), x + 24, top + shown * 10.5f + 7.6f);
		}
	}

	private static String endedText(PhoneData.Call call) {
		return switch (call.reason) {
			case PhoneData.END_NO_ANSWER -> Lang.t("handyphone.call.ended.no_answer");
			case PhoneData.END_DECLINED -> Lang.t("handyphone.call.ended.declined");
			case PhoneData.END_BUSY -> Lang.t("handyphone.call.ended.busy");
			case PhoneData.END_FAILED -> Lang.t("handyphone.call.ended.failed");
			default -> call.endedSeconds > 0 ? Lang.t("handyphone.call.ended.duration", duration(call.endedSeconds)) : Lang.t("handyphone.call.ended.plain");
		};
	}

	static String duration(long seconds) {
		seconds = Math.max(0, seconds);
		long h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
		return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%02d:%02d", m, s);
	}

	/** Ondas que se abrem em volta da foto enquanto toca. */
	private static void pulse(Graphics2D g, PhoneOS os, float cx, float cy, boolean ringing) {
		if (!ringing) {
			return;
		}
		Composite old = g.getComposite();
		for (int i = 0; i < 2; i++) {
			float phase = (float) ((os.time * 0.9 + i * 0.5) % 1.0);
			float r = 27 + phase * 16;
			g.setComposite(AlphaComposite.SrcOver.derive(0.28f * (1 - phase)));
			g.setColor(Color.WHITE);
			g.setStroke(new BasicStroke(1.4f));
			g.draw(new Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2));
		}
		g.setComposite(old);
		g.setStroke(new BasicStroke(1f));
	}

	private void drawVoiceWarning(Graphics2D g, PhoneOS os, PhoneData.Call call, float cx, float y, float w) {
		String text = null;
		if (!call.voice) {
			text = Lang.t("handyphone.call.no_voice_self");
		} else {
			for (PhoneData.CallPart part : call.parts) {
				if (call.conversation == 0 && part.joined() && !part.voice()) {
					text = Lang.t("handyphone.call.no_voice_peer", os.data.displayName(part.number()));
					break;
				}
			}
		}
		if (text == null) {
			if (call.muted) {
				g.setColor(new Color(255, 255, 255, 150));
				g.setFont(Ui.font(Font.PLAIN, 7.4f));
				Ui.centered(g, Lang.t("handyphone.call.you_muted"), cx, y + 4);
			}
			return;
		}
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		java.util.List<String> lines = wrapLines(g, text, w - 26);
		float boxH = lines.size() * 9.4f + 9;
		g.setColor(new Color(0, 0, 0, 90));
		g.fill(new RoundRectangle2D.Float(cx - (w - 18) / 2f, y - 6, w - 18, boxH, 8, 8));
		g.setColor(new Color(0xFFD27A));
		for (int i = 0; i < lines.size(); i++) {
			Ui.centered(g, lines.get(i), cx, y + 5 + i * 9.4f);
		}
	}

	private static java.util.List<String> wrapLines(Graphics2D g, String text, float width) {
		java.util.List<String> lines = new java.util.ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String next = line.isEmpty() ? word : line + " " + word;
			if (Ui.textWidth(g, next) > width && !line.isEmpty()) {
				lines.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(next);
			}
		}
		if (!line.isEmpty()) {
			lines.add(line.toString());
		}
		return lines;
	}

	/** Botão redondo com o fone (desligar vira o fone deitado) e o rótulo embaixo. */
	private void roundButton(Graphics2D g, String key, String label, float cx, float top, Color color, boolean hangUp, Runnable action) {
		float r = 17;
		boolean down = hit(key, cx - r - 4, top - 4, r * 2 + 8, r * 2 + 22, PhoneSound.BUTTON, action);
		g.setColor(down ? Ui.shade(color, 0.8f) : color);
		g.fill(new Ellipse2D.Float(cx - r, top, r * 2, r * 2));
		AffineTransform t = g.getTransform();
		g.translate(cx, top + r);
		if (hangUp) {
			g.rotate(Math.toRadians(135));
		}
		g.scale(18 / 34f, 18 / 34f);
		g.translate(-17, -17);
		Ui.glyph(g, "phone", Color.WHITE, color);
		g.setTransform(t);
		g.setStroke(new BasicStroke(1f));
		g.setColor(new Color(255, 255, 255, 200));
		g.setFont(Ui.font(Font.PLAIN, 7.4f));
		Ui.centered(g, label, cx, top + r * 2 + 11);
	}

	private void micButton(Graphics2D g, PhoneOS os, float cx, float top, boolean muted) {
		float r = 17;
		boolean down = hit("mute", cx - r - 4, top - 4, r * 2 + 8, r * 2 + 22, PhoneSound.BUTTON, () -> os.toggleCallMute());
		g.setColor(muted ? Color.WHITE : (down ? new Color(255, 255, 255, 70) : new Color(255, 255, 255, 40)));
		g.fill(new Ellipse2D.Float(cx - r, top, r * 2, r * 2));
		Color ink = muted ? new Color(0x23252C) : Color.WHITE;
		float my = top + r;
		g.setColor(ink);
		g.fill(new RoundRectangle2D.Float(cx - 3.2f, my - 8, 6.4f, 10.5f, 6.4f, 6.4f));
		g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(new Arc2D.Float(cx - 6, my - 7, 12, 12.5f, 200, 140, Arc2D.OPEN));
		g.draw(new Line2D.Float(cx, my + 5.4f, cx, my + 8.5f));
		if (muted) {
			g.setStroke(new BasicStroke(1.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(RED);
			g.draw(new Line2D.Float(cx - 8, my - 8, cx + 8, my + 8));
		}
		g.setStroke(new BasicStroke(1f));
		g.setColor(new Color(255, 255, 255, 200));
		g.setFont(Ui.font(Font.PLAIN, 7.4f));
		Ui.centered(g, Lang.t(muted ? "handyphone.call.unmute" : "handyphone.call.mute"), cx, top + r * 2 + 11);
	}

	// ------------------------------------------------------------------ videochamada (1.8)

	/** Centros dos quatro botões da videochamada (câmera, virar, microfone, desligar), em coordenadas da face. */
	static float[] videoButtonCenter(float[] screen, int index) {
		float cx = screen[0] + screen[2] / 2f, top = screen[1] + screen[3] - 82;
		return new float[] {cx + (index - 1.5f) * 40, top + 15};
	}

	/** A área dos vídeos na tela da chamada: {x, y, w, h} em pontos da face. */
	static float[] videoArea(float x, float y, float w, float h) {
		float top = y + 46, bottom = y + h - 82 - 16;
		return new float[] {x + 6, top, w - 12, bottom - top};
	}

	private void drawVideoCall(Graphics2D g, PhoneOS os, PhoneData.Call call, float x, float y, float w, float h) {
		float cx = x + w / 2f;
		boolean group = call.conversation != 0;
		PhoneData.Conversation groupConversation = group ? os.data.conversation(call.conversation) : null;
		String peer = call.firstNumber();
		String name = group ? (groupConversation != null ? groupConversation.title : Lang.t("handyphone.call.group_default"))
			: peer.isEmpty() ? Lang.t("handyphone.call.default_name") : os.data.displayName(peer);
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 10.5f));
		Ui.centered(g, fit(g, name, w - 24), cx, y + 28);
		g.setColor(new Color(255, 255, 255, 170));
		g.setFont(Ui.font(Font.PLAIN, 7.6f));
		Ui.centered(g, duration((PhoneClock.millis() - call.answeredLocalMs) / 1000), cx, y + 39);

		float[] area = videoArea(x, y, w, h);
		float s = CallVideo.ATLAS_SCALE;
		int aw = Math.round(area[2] * s), ah = Math.round(area[3] * s);
		PhoneData.Video video = os.data.video.call() == call.id ? os.data.video : PhoneData.Video.NONE;
		List<PhoneData.VideoSlot> slots = video.slots();
		boolean mine = os.callCamera != PhoneOS.CALL_CAMERA_OFF;
		boolean mirror = os.callCamera == PhoneOS.CALL_CAMERA_FRONT;
		List<CallVideo.Tile> tiles = new ArrayList<>();
		// Em grupo (2+ outros) o próprio vídeo é mais um quadro da grade; com um só outro, quadrinho no canto.
		boolean selfInGrid = mine && slots.size() >= 2;
		List<int[]> cells = CallVideo.grid(slots.size() + (selfInGrid ? 1 : 0), aw, ah, Math.round(3 * s));
		for (int i = 0; i < slots.size(); i++) {
			int[] c = cells.get(i);
			tiles.add(new CallVideo.Tile(slots.get(i).number(), c[0], c[1], c[2], c[3], false));
		}
		int[] pip = null;
		if (mine) {
			if (selfInGrid) {
				pip = cells.get(slots.size());
			} else if (slots.isEmpty()) {
				// Só eu com a câmera: o próprio vídeo ocupa a área (como o "esperando" de um celular de verdade).
				pip = new int[] {0, 0, aw, ah};
			} else {
				int pw = Math.round(aw * (slots.size() == 1 ? 0.36f : 0.3f)), ph = Math.round(pw * 9 / 16f);
				int margin = Math.round(5 * s);
				pip = new int[] {aw - pw - margin, ah - ph - margin, pw, ph};
			}
			tiles.add(new CallVideo.Tile("", pip[0], pip[1], pip[2], pip[3], mirror));
		}
		os.callVideo.layout(aw, ah, tiles);
		java.awt.image.BufferedImage atlas = os.callVideo.atlas();
		boolean glass = os.videoHole(g, CallVideo.SURFACE_ID, os.callVideo::atlas, aw, ah, area[0], area[1], area[2], area[3], 12);
		if (!glass) {
			Shape oldClip = g.getClip();
			g.clip(new RoundRectangle2D.Float(area[0], area[1], area[2], area[3], 12, 12));
			if (atlas != null && atlas.getWidth() == aw && atlas.getHeight() == ah) {
				AffineTransform t = g.getTransform();
				g.translate(area[0], area[1]);
				g.scale(1 / s, 1 / s);
				g.drawImage(atlas, 0, 0, null);
				g.setTransform(t);
			} else {
				g.setColor(new Color(0x101317));
				g.fill(new Rectangle2D.Float(area[0], area[1], area[2], area[3]));
			}
			g.setClip(oldClip);
		}
		os.callAtlasDrawn = atlas;
		os.callVideoOnGlassUsed = glass;

		// Por cima dos vídeos: nomes, "pausada", a borda do quadrinho.
		for (int i = 0; i < slots.size(); i++) {
			int[] c = cells.get(i);
			float tx = area[0] + c[0] / s, ty = area[1] + c[1] / s, tw = c[2] / s, th = c[3] / s;
			PhoneData.VideoSlot slot = slots.get(i);
			boolean paused = slot.state() != 1 || !os.callVideo.hasFrame(slot.number());
			if (paused) {
				// Sem quadro (pausada, ou o primeiro ainda não chegou): a foto e o aviso no lugar.
				float r = Math.min(16, Math.min(tw, th) * 0.22f);
				avatar(g, os, dev.migzu.handyphone.net.PhonePayloads.AVATAR_PHONE, slot.number(), slot.number(), os.data.displayName(slot.number()),
					tx + tw / 2, ty + th / 2 - 4, r);
				if (slot.state() != 1) {
					g.setColor(new Color(255, 255, 255, 170));
					g.setFont(Ui.font(Font.PLAIN, 6.8f));
					Ui.centered(g, fit(g, Lang.t("handyphone.call.video.paused"), tw - 6), tx + tw / 2, ty + th / 2 + r + 6);
				}
			}
			if (slots.size() >= 2) {
				g.setFont(Ui.font(Font.BOLD, 6.6f));
				String label = fit(g, os.data.displayName(slot.number()), tw - 12);
				float lw = Ui.textWidth(g, label);
				g.setColor(new Color(0, 0, 0, 120));
				g.fill(new RoundRectangle2D.Float(tx + 3, ty + th - 12, lw + 6, 9, 5, 5));
				g.setColor(Color.WHITE);
				Ui.text(g, label, tx + 6, ty + th - 5.3f);
			}
		}
		if (pip != null) {
			float px = area[0] + pip[0] / s, py = area[1] + pip[1] / s, pw = pip[2] / s, ph = pip[3] / s;
			if (slots.size() == 1) {
				g.setColor(new Color(255, 255, 255, 200));
				g.setStroke(new BasicStroke(1f));
				g.draw(new RoundRectangle2D.Float(px, py, pw, ph, 5, 5));
			}
			if (!os.callVideo.hasFrame("")) {
				g.setColor(new Color(255, 255, 255, 170));
				g.setFont(Ui.font(Font.PLAIN, 6.8f));
				Ui.centered(g, fit(g, Lang.t("handyphone.call.video.starting"), pw - 4), px + pw / 2, py + ph / 2 + 2);
			}
		}
		modeLabel(g, os, area[0] + area[2] / 2, area[1] + 8);
		if (call.muted) {
			g.setColor(new Color(255, 255, 255, 150));
			g.setFont(Ui.font(Font.PLAIN, 7f));
			Ui.centered(g, Lang.t("handyphone.call.you_muted"), cx, area[1] + area[3] + 10);
		}

		float by = y + h - 82;
		float[] screen = {x, y, w, h};
		float[] c0 = videoButtonCenter(screen, 0), c1 = videoButtonCenter(screen, 1), c2 = videoButtonCenter(screen, 2), c3 = videoButtonCenter(screen, 3);
		cameraButton(g, os, c0[0], by, 15);
		flipButton(g, os, c1[0], by, 15);
		smallMicButton(g, os, c2[0], by, call.muted);
		smallHangup(g, os, c3[0], by);
	}

	/**
	 * O nome do modo da câmera (traseira, boneco, selfie real) por um instante depois de trocar pelo botão de virar, numa pílula no alto do
	 * vídeo; some aos poucos no fim (1.8, decisão do Migzu em 2026-12-13: o selo "Selfie real" saiu da tela).
	 */
	private void modeLabel(Graphics2D g, PhoneOS os, float cx, float top) {
		double age = os.time - os.callModeShownAt;
		if (age < 0 || age > PhoneOS.CALL_MODE_LABEL_SECONDS || os.callCamera == PhoneOS.CALL_CAMERA_OFF) {
			return;
		}
		float fade = (float) Math.min(1.0, (PhoneOS.CALL_MODE_LABEL_SECONDS - age) / 0.3);
		String label = Lang.t(switch (os.callCameraMode()) {
			case PhoneSettings.CALL_MODE_BACK -> "handyphone.call.mode.back";
			case PhoneSettings.CALL_MODE_REAL -> "handyphone.call.real_selfie";
			default -> "handyphone.call.mode.doll";
		});
		g.setFont(Ui.font(Font.BOLD, 7.4f));
		float w = Ui.textWidth(g, label) + 16, h = 15;
		g.setColor(new Color(0, 0, 0, Math.round(150 * fade)));
		g.fill(new RoundRectangle2D.Float(cx - w / 2, top, w, h, h, h));
		g.setColor(new Color(255, 255, 255, Math.round(255 * fade)));
		Ui.centered(g, label, cx, top + 10.4f);
	}

	/** Liga e desliga a própria câmera. Com a câmera ligada, o botão fica branco (como o mudo). */
	private void cameraButton(Graphics2D g, PhoneOS os, float cx, float top, float r) {
		boolean on = os.callCamera != PhoneOS.CALL_CAMERA_OFF;
		boolean full = !on && os.data.video.call() == os.data.call.id && !os.data.video.slotFree();
		boolean down = hit("video", cx - r - 4, top - 4, r * 2 + 8, r * 2 + 22, PhoneSound.BUTTON, () -> os.toggleCallCamera());
		g.setColor(on ? Color.WHITE : (down ? new Color(255, 255, 255, 70) : new Color(255, 255, 255, full ? 18 : 40)));
		g.fill(new Ellipse2D.Float(cx - r, top, r * 2, r * 2));
		Color ink = on ? new Color(0x23252C) : new Color(255, 255, 255, full ? 110 : 255);
		float my = top + r;
		g.setColor(ink);
		// Câmera de vídeo: corpo e a lente em triângulo do lado.
		g.fill(new RoundRectangle2D.Float(cx - 7.5f, my - 4.5f, 10.5f, 9f, 3f, 3f));
		java.awt.geom.Path2D.Float lens = new java.awt.geom.Path2D.Float();
		lens.moveTo(cx + 3.6f, my - 1.4f);
		lens.lineTo(cx + 7.8f, my - 4.2f);
		lens.lineTo(cx + 7.8f, my + 4.2f);
		lens.lineTo(cx + 3.6f, my + 1.4f);
		lens.closePath();
		g.fill(lens);
		g.setStroke(new BasicStroke(1f));
		g.setColor(new Color(255, 255, 255, 200));
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		Ui.centered(g, Lang.t("handyphone.call.camera"), cx, top + r * 2 + 11);
	}

	/** Vira a câmera (frente e trás); apagado com a câmera desligada. */
	private void flipButton(Graphics2D g, PhoneOS os, float cx, float top, float r) {
		boolean on = os.callCamera != PhoneOS.CALL_CAMERA_OFF;
		boolean down = on && hit("video_flip", cx - r - 4, top - 4, r * 2 + 8, r * 2 + 22, PhoneSound.BUTTON, () -> os.flipCallCamera());
		g.setColor(down ? new Color(255, 255, 255, 70) : new Color(255, 255, 255, on ? 40 : 18));
		g.fill(new Ellipse2D.Float(cx - r, top, r * 2, r * 2));
		float my = top + r;
		g.setColor(new Color(255, 255, 255, on ? 255 : 110));
		g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		// Duas setas curvas iguais, uma girada meia volta em relação à outra, girando no sentido do relógio.
		curvedArrow(g, cx, my, 6f, 165, 25);
		curvedArrow(g, cx, my, 6f, 345, 205);
		g.setStroke(new BasicStroke(1f));
		g.setColor(new Color(255, 255, 255, on ? 200 : 110));
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		Ui.centered(g, Lang.t("handyphone.call.flip"), cx, top + r * 2 + 11);
	}

	/**
	 * Um arco de círculo com ponta de seta cheia no fim, no sentido do relógio na tela: de {@code fromDeg} a {@code toDeg} (graus, anti-horário
	 * a partir da direita, como no {@link Arc2D}; {@code fromDeg > toDeg}). A ponta segue a curva (base no raio), o traço termina dentro dela; usa o traço atual.
	 */
	private static void curvedArrow(Graphics2D g, float cx, float cy, float r, float fromDeg, float toDeg) {
		float headLen = 3.4f, headHalf = 2.4f;
		float headDeg = (float) Math.toDegrees(headLen / r);
		float arcEnd = toDeg + headDeg * 0.55f;
		java.awt.geom.Area shape = new java.awt.geom.Area(g.getStroke().createStrokedShape(
				new Arc2D.Float(cx - r, cy - r, r * 2, r * 2, arcEnd, fromDeg - arcEnd, Arc2D.OPEN)));
		double tip = Math.toRadians(toDeg), base = Math.toRadians(toDeg + headDeg);
		float tx = cx + (float) Math.cos(tip) * r, ty = cy - (float) Math.sin(tip) * r;
		float bx = (float) Math.cos(base), by = -(float) Math.sin(base);
		java.awt.geom.Path2D.Float head = new java.awt.geom.Path2D.Float();
		head.moveTo(tx, ty);
		head.lineTo(cx + bx * (r + headHalf), cy + by * (r + headHalf));
		head.lineTo(cx + bx * (r - headHalf), cy + by * (r - headHalf));
		head.closePath();
		// Cantos levemente arredondados (meio traço fino em volta), tudo num só preenchimento: sem sobreposição mais forte com cor translúcida.
		shape.add(new java.awt.geom.Area(head));
		shape.add(new java.awt.geom.Area(new BasicStroke(0.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND).createStrokedShape(head)));
		g.fill(shape);
	}

	private void smallMicButton(Graphics2D g, PhoneOS os, float cx, float top, boolean muted) {
		AffineTransform t = g.getTransform();
		// O botão de mudo de sempre, um pouco menor (raio 15 em vez de 17), no mesmo centro.
		float k = 15f / 17f;
		g.translate(cx, top);
		g.scale(k, k);
		g.translate(-cx, -top);
		micButton(g, os, cx, top, muted);
		g.setTransform(t);
	}

	private void smallHangup(Graphics2D g, PhoneOS os, float cx, float top) {
		AffineTransform t = g.getTransform();
		float k = 15f / 17f;
		g.translate(cx, top);
		g.scale(k, k);
		g.translate(-cx, -top);
		roundButton(g, "hangup", Lang.t("handyphone.call.hangup"), cx, top, RED, true, () -> os.declineCall());
		g.setTransform(t);
	}

	/** A barra verde no topo da tela quando a ligação segue com a tela minimizada; tocar nela reabre a tela da ligação. */
	void drawBar(Graphics2D g, PhoneOS os, float[] screen) {
		PhoneData.Call call = os.data.call;
		float[] r = barRect(screen);
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(screen[0], screen[1], screen[2], screen[3]));
		boolean down = hit("bar", r[0], r[1], r[2], r[3], PhoneSound.BUTTON, () -> os.expandCall());
		g.setColor(down ? Ui.shade(GREEN, 0.85f) : GREEN);
		g.fill(new Rectangle2D.Float(r[0], r[1], r[2], r[3]));
		AffineTransform t = g.getTransform();
		g.translate(r[0] + 5, r[1] + 2);
		g.scale(10 / 34f, 10 / 34f);
		Ui.glyph(g, "phone", Color.WHITE, GREEN);
		g.setTransform(t);
		g.setStroke(new BasicStroke(1f));
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 7.4f));
		String text = call.state == PhoneData.CALL_ACTIVE ? Lang.t("handyphone.call.bar.active", duration((PhoneClock.millis() - call.answeredLocalMs) / 1000)) : Lang.t("handyphone.call.bar.calling");
		Ui.text(g, text, r[0] + 18, r[1] + 9.8f);
		g.setClip(oldClip);
	}
}
