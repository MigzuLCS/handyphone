package dev.migzu.handyphone.client.mixin;

import dev.migzu.handyphone.client.phone.PhoneController;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Com o celular expandido no centro da tela, a mira do jogo some: ela ficaria por cima do aparelho. */
@Mixin(Gui.class)
public abstract class HudMixin {
	@Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
	private void handyphone$hideCrosshair(final GuiGraphics graphics, final DeltaTracker deltaTracker, final CallbackInfo ci) {
		// Também na selfie (a vista virada para o rosto, inclusive com o celular na mão): a mira não aponta para nada (1.8).
		if (PhoneController.INSTANCE.isExpanded() || dev.migzu.handyphone.client.phone.PhoneLens.selfie()) {
			ci.cancel();
		}
	}
}
