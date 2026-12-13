package dev.migzu.handyphone.client.phone;

import com.mojang.blaze3d.platform.InputConstants;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.os.Lang;
import dev.migzu.handyphone.client.os.PhoneOS;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Tela invisível que só libera o cursor e encaminha cliques/teclas ao celular. O celular em si continua sendo o objeto 3D na mão do
 * jogador. Versão do Minecraft 1.21.1 (GLFW: os caracteres digitados sempre chegam em {@code charTyped}, sem ligar a entrada de texto).
 */
public class PhoneInputScreen extends Screen {
	private final PhoneController ctrl = PhoneController.INSTANCE;

	public PhoneInputScreen() {
		super(Component.literal(HandyPhoneCore.DISPLAY_NAME));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void renderBackground(final GuiGraphics graphics, final int mouseX, final int mouseY, final float a) {
		// Sem escurecer nem desfocar: o mundo continua visível.
	}

	@Override
	public void render(final GuiGraphics graphics, final int mouseX, final int mouseY, final float a) {
		if (!ctrl.os.settings().controlsHint()) {
			return;
		}
		Component hint = Component.translatable("handyphone.hint.use", HandyPhoneMc.EXPAND_KEY.getTranslatedKeyMessage());
		graphics.drawCenteredString(this.font, hint, this.width / 2, 6, 0xB0FFFFFF);
	}

	private float[] pick(double x, double y) {
		return ctrl.pick(x / this.width, y / this.height, (double) this.width / this.height);
	}

	@Override
	public boolean mouseClicked(final double x, final double y, final int button) {
		// Ajustes > Atalho esperando a nova tecla: um botão do mouse (menos esquerdo e direito) vira a tecla do celular.
		if (PhoneShortcut.INSTANCE.capture(InputConstants.Type.MOUSE.getOrCreate(button), false)) {
			return true;
		}
		// A tecla do celular pode estar num botão do mouse (lateral): expandido, ela volta o celular para a mão, como o Z. Esquerdo e direito
		// ficam com a tela (tocar e voltar).
		if (button != InputConstants.MOUSE_BUTTON_LEFT && button != InputConstants.MOUSE_BUTTON_RIGHT && HandyPhoneMc.EXPAND_KEY.matchesMouse(button)) {
			ctrl.toggleExpanded();
			return true;
		}
		if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
			// Direito volta (como o Esc); na tela inicial, guarda o celular.
			boolean handled;
			synchronized (ctrl.os) {
				handled = ctrl.os.back();
			}
			if (!handled) {
				this.onClose();
			}
			return true;
		}
		if (button == InputConstants.MOUSE_BUTTON_MIDDLE) {
			// Meio: volta para a mão (câmera livre, roda no destaque).
			ctrl.toggleExpanded();
			return true;
		}
		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			PhoneCursor.setPressed(true);
			float[] p = pick(x, y);
			if (p != null) {
				synchronized (ctrl.os) {
					ctrl.os.pointerDown(p[0], p[1]);
				}
			} else {
				// Fora da tela: as teclas de volume da lateral e o cartão da música (1.7).
				PhoneSide.click(ctrl, x / this.width, y / this.height, (double) this.width / this.height);
			}
			return true;
		}
		return false;
	}

	/** Arrastar com o botão esquerdo (move o mapa). */
	@Override
	public boolean mouseDragged(final double x, final double y, final int button, final double dx, final double dy) {
		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			float[] p = pick(x, y);
			if (p != null) {
				synchronized (ctrl.os) {
					ctrl.os.pointerMove(p[0], p[1]);
				}
			}
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseReleased(final double x, final double y, final int button) {
		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			PhoneCursor.setPressed(false);
			PhoneSide.release();
			float[] p = pick(x, y);
			synchronized (ctrl.os) {
				ctrl.os.pointerUp(p != null ? p[0] : -1000f, p != null ? p[1] : -1000f);
			}
			return true;
		}
		return false;
	}

	@Override
	public boolean keyPressed(final int keyCode, final int scanCode, final int modifiers) {
		boolean escape = keyCode == InputConstants.KEY_ESCAPE;
		if (PhoneShortcut.INSTANCE.capture(InputConstants.getKey(keyCode, scanCode), escape)) {
			return true;
		}
		if (escape) {
			boolean handled;
			synchronized (ctrl.os) {
				handled = ctrl.os.back();
			}
			if (!handled) {
				this.onClose();
			}
			return true;
		}
		// Ctrl+V: com um campo de texto em uso e texto copiado, cola o texto no campo. (Imagem copiada não: o jogo liga o java.awt.headless e o GLFW só cola texto; arrastar o arquivo continua.)
		if (Screen.isPaste(keyCode)) {
			if (!pasteText()) {
				synchronized (ctrl.os) {
					ctrl.os.notify(Lang.t("handyphone.banner.photos"), Lang.t("handyphone.hud.no_clipboard_image"), -1);
				}
			}
			return true;
		}
		// Com um campo de texto em uso, o teclado é do celular: nada de andar ou expandir.
		boolean typing;
		synchronized (ctrl.os) {
			typing = ctrl.os.wantsKeyboard();
			if (typing) {
				PhoneOS.Key key = switch (keyCode) {
					case InputConstants.KEY_BACKSPACE -> PhoneOS.Key.BACKSPACE;
					case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> PhoneOS.Key.ENTER;
					case InputConstants.KEY_TAB -> PhoneOS.Key.TAB;
					default -> null;
				};
				if (key != null) {
					ctrl.os.key(key);
				}
			}
		}
		if (typing) {
			return true;
		}
		if (HandyPhoneMc.EXPAND_KEY.matches(keyCode, scanCode)) {
			ctrl.toggleExpanded();
			return true;
		}
		if (isMovementKey(keyCode, scanCode)) {
			KeyMapping.set(InputConstants.getKey(keyCode, scanCode), true);
			return true;
		}
		return false;
	}

	@Override
	public boolean charTyped(final char c, final int modifiers) {
		synchronized (ctrl.os) {
			if (ctrl.os.wantsKeyboard()) {
				ctrl.os.typed(String.valueOf(c));
				return true;
			}
		}
		return false;
	}

	/** Arquivos de imagem arrastados do computador para a janela do jogo entram na galeria. */
	@Override
	public void onFilesDrop(final List<Path> files) {
		synchronized (ctrl.os) {
			ctrl.os.importFiles(files);
		}
	}

	/** Cola o texto da área de transferência no campo em uso (quebras de linha viram espaço; o campo filtra o resto). */
	private boolean pasteText() {
		String text = Minecraft.getInstance().keyboardHandler.getClipboard();
		if (text == null || text.isBlank()) {
			return false;
		}
		synchronized (ctrl.os) {
			if (!ctrl.os.wantsKeyboard()) {
				return false;
			}
			ctrl.os.typed(text.strip().replaceAll("\\s*[\\r\\n]+\\s*", " "));
		}
		return true;
	}

	@Override
	public boolean mouseScrolled(final double x, final double y, final double scrollX, final double scrollY) {
		synchronized (ctrl.os) {
			// O zoom da foto mira no ponto do cursor (1.5).
			ctrl.os.setScrollAnchor(PhoneCursor.current());
			ctrl.os.scroll((float) scrollY);
		}
		return true;
	}

	@Override
	public boolean keyReleased(final int keyCode, final int scanCode, final int modifiers) {
		if (isMovementKey(keyCode, scanCode)) {
			KeyMapping.set(InputConstants.getKey(keyCode, scanCode), false);
			return true;
		}
		return false;
	}

	/** Deixa o jogador continuar andando enquanto mexe no celular. */
	private boolean isMovementKey(final int keyCode, final int scanCode) {
		for (KeyMapping key : movementKeys()) {
			if (key.matches(keyCode, scanCode)) {
				return true;
			}
		}
		return false;
	}

	private KeyMapping[] movementKeys() {
		var o = this.minecraft.options;
		return new KeyMapping[] {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keySprint, o.keyShift};
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

	@Override
	public void tick() {
		// A mão deixa de ser desenhada no espectador e dormindo; o celular guarda sozinho. Trocar de slot não importa.
		var player = this.minecraft.player;
		if (player == null || player.isSpectator() || player.isSleeping()) {
			this.onClose();
		}
	}

	/** Abrir a tela solta todas as teclas; as de andar que continuam apertadas voltam, para o jogador não parar ao puxar o celular. */
	@Override
	protected void init() {
		KeyMapping.setAll();
	}

	@Override
	public void removed() {
		PhoneShortcut.INSTANCE.cancelCapture();
		for (KeyMapping key : movementKeys()) {
			key.setDown(false);
		}
		PhoneCursor.release();
		PhoneSide.release();
		ctrl.onScreenRemoved();
		super.removed();
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreen(null);
	}
}
