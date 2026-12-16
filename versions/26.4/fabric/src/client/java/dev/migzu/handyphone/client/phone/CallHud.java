package dev.migzu.handyphone.client.phone;

import dev.migzu.handyphone.HandyPhone;
import dev.migzu.handyphone.client.os.PhoneData;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

/**
 * Bolinhas do celular na tela do jogo, fora do aparelho (1.5; antes só o ícone da ligação, no canto de cima): uma fileira ao lado
 * direito da barra de itens, só ícones e números, nunca o texto (privacidade na tela e em transmissão). Na ordem:
 * <ul>
 * <li>ligação: laranja balançando enquanto toca (a tecla do celular puxa direto na tela de atender), verde em andamento, cinza
 * chamando; ponto vermelho no mudo;</li>
 * <li>mensagens não lidas (verde), chamadas perdidas (vermelho), localização ao vivo nova (azul), curtidas e comentários no scroll.in
 * (rosa, para não confundir com a perdida). Cada uma só aparece com algo a mostrar, a mais nova à esquerda; o número aparece a partir de
 * 2 ("9+" acima de 9).</li>
 * </ul>
 * Some com o celular na mão. Desvia da mão secundária (canhoto) e do indicador de ataque na barra. Ajustes > Notificações desliga as
 * de notificação (a da ligação fica).
 */
public final class CallHud implements HudElement {
	private static final int ORANGE = 0xFFF2A100, GREEN = 0xFF2FB75A, GRAY = 0xFF6F7B8E, WHITE = 0xFFFFFFFF, RED = 0xFFE5392E;
	private static final int MSG = 0xFF1FAF38, MISSED = 0xFFE5392E, LIVE = 0xFF1976D2, FEED = 0xFFEC4899, BADGE = 0xFFE5392E;
	private static final int SIZE = 15, STEP = 18;
	/** O fone da ligação, em pontos (X = branco), dentro de um quadrado de 11 x 10. */
	private static final String[] HANDSET = {
		" XXX       ",
		" XXX       ",
		" XXX       ",
		" XXX       ",
		"  XXX      ",
		"  XXXX     ",
		"   XXXXX   ",
		"    XXXXXX ",
		"     XXXXXX",
		"     XXXXXX"
	};
	// Desenhos das notificações, 9 x 8.
	private static final String[] MESSAGE = {" XXXXXXX ", "XXXXXXXXX", "XXXXXXXXX", "XXXXXXXXX", "XXXXXXXXX", " XXXXXXX ", "  XX     ", " X       "};
	private static final String[] MISSED_CALL = {"XX   X   ", "XX    X X", "XX     XX", "XX    XXX", " XX      ", "  XXX    ", "   XXXXXX", "    XXXXX"};
	private static final String[] PIN = {"  XXXXX  ", " XXXXXXX ", " XX   XX ", " XX   XX ", " XXXXXXX ", "  XXXXX  ", "   XXX   ", "    X    "};
	private static final String[] POLAROID = {"XXXXXXXXX", "X       X", "X  XXX  X", "X XXXXX X", "X  XXX  X", "X       X", "XXXXXXXXX", "XXXXXXXXX"};
	/** Algarismos 3 x 5 do selinho, e o "+". */
	private static final String[][] DIGITS = {
		{"XXX", "X X", "X X", "X X", "XXX"}, {" X ", "XX ", " X ", " X ", "XXX"}, {"XXX", "  X", "XXX", "X  ", "XXX"}, {"XXX", "  X", " XX", "  X", "XXX"},
		{"X X", "X X", "XXX", "  X", "  X"}, {"XXX", "X  ", "XXX", "  X", "XXX"}, {"XXX", "X  ", "XXX", "X X", "XXX"}, {"XXX", "  X", "  X", " X ", " X "},
		{"XXX", "X X", "XXX", "X X", "XXX"}, {"XXX", "X X", "XXX", "  X", "XXX"}};
	private static final String[] PLUS = {"   ", " X ", "XXX", " X ", "   "};
	/** Largura de cada linha do disco (15 de altura), para aproximar um círculo com retângulos. */
	private static final int[] DISC = {5, 9, 11, 13, 13, 15, 15, 15, 15, 15, 13, 13, 11, 9, 5};

	private CallHud() {
	}

	public static void register() {
		HudElementRegistry.addLast(HandyPhone.id("call_hud"), new CallHud());
	}

	/** Onde a fileira começa: à direita da barra de itens, depois da mão secundária e do indicador de ataque, se houver. */
	static int rowX(Minecraft mc, Player player, int guiWidth) {
		int x = guiWidth / 2 + 91 + 6;
		HumanoidArm offhandArm = player.getMainArm().getOpposite();
		if (offhandArm == HumanoidArm.RIGHT && !player.getOffhandItem().isEmpty()) {
			x += 29;
		}
		if (offhandArm == HumanoidArm.LEFT && mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR) {
			// O indicador só aparece carregando; a fileira fica sempre depois dele, para não pular.
			x += 22;
		}
		return x;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		DeltaTracker deltaTracker = net.minecraft.client.Minecraft.getInstance().getDeltaTracker();
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || PhoneController.INSTANCE.isShown() || mc.player.isSpectator()) {
			return;
		}
		// Sem a trava do PhoneOS: a thread de desenho do celular a segura durante cada quadro e o HUD não pode esperar.
		PhoneData.CallView view = PhoneController.INSTANCE.os.callView();
		PhoneData.Badges badges = PhoneController.INSTANCE.os.badges();
		int state = view.state();
		boolean call = state != PhoneData.CALL_NONE && state != PhoneData.CALL_ENDED;
		if (!call && !badges.any()) {
			return;
		}
		int x = rowX(mc, mc.player, graphics.guiWidth()), y = graphics.guiHeight() - 19;
		if (call) {
			int color = state == PhoneData.CALL_INCOMING ? ORANGE : state == PhoneData.CALL_ACTIVE ? GREEN : GRAY;
			int shake = state == PhoneData.CALL_INCOMING ? (int) Math.round(Math.sin(System.currentTimeMillis() / 70.0) * 1.5) : 0;
			disc(graphics, x + shake, y, color);
			pixels(graphics, HANDSET, x + shake + 2, y + 2, WHITE);
			if (view.muted() && state == PhoneData.CALL_ACTIVE) {
				// Um ponto vermelho no canto: o jogador está no mudo.
				graphics.fill(x + SIZE - 5, y + SIZE - 5, x + SIZE - 1, y + SIZE - 1, RED);
			}
			x += STEP;
		}
		// A mais nova à esquerda (PhoneOS.publishBadges): cada uma que chega empurra as outras para a direita.
		for (int type : badges.order()) {
			x = switch (type) {
				case PhoneData.Badges.MESSAGES -> badge(graphics, x, y, MSG, MESSAGE, badges.messages());
				case PhoneData.Badges.MISSED -> badge(graphics, x, y, MISSED, MISSED_CALL, badges.missed());
				case PhoneData.Badges.LIVE -> badge(graphics, x, y, LIVE, PIN, badges.live());
				default -> badge(graphics, x, y, FEED, POLAROID, badges.feed());
			};
		}
	}

	/** Uma bolinha com o desenho e o selinho do número (a partir de 2); nada se {@code count} = 0. Devolve onde vai a próxima. */
	private static int badge(GuiGraphicsExtractor graphics, int x, int y, int color, String[] glyph, int count) {
		if (count <= 0) {
			return x;
		}
		disc(graphics, x, y, color);
		pixels(graphics, glyph, x + 3, y + 4, WHITE);
		if (count > 1) {
			String text = count > 9 ? "9+" : Integer.toString(count);
			int w = 4 * text.length() + 3, bx = x + SIZE - w + 2, by = y - 2;
			graphics.fill(bx, by, bx + w, by + 7, BADGE);
			graphics.fill(bx + 1, by - 1, bx + w - 1, by + 8, BADGE);
			for (int i = 0; i < text.length(); i++) {
				char c = text.charAt(i);
				pixels(graphics, c == '+' ? PLUS : DIGITS[c - '0'], bx + 2 + i * 4, by + 1, WHITE);
			}
		}
		return x + STEP;
	}

	private static void disc(GuiGraphicsExtractor graphics, int x, int y, int color) {
		for (int row = 0; row < SIZE; row++) {
			int width = DISC[row];
			int left = x + (SIZE - width) / 2;
			graphics.fill(left, y + row, left + width, y + row + 1, color);
		}
	}

	private static void pixels(GuiGraphicsExtractor graphics, String[] rows, int x, int y, int color) {
		for (int row = 0; row < rows.length; row++) {
			String line = rows[row];
			for (int col = 0; col < line.length(); col++) {
				if (line.charAt(col) == 'X') {
					graphics.fill(x + col, y + row, x + col + 1, y + row + 1, color);
				}
			}
		}
	}
}
