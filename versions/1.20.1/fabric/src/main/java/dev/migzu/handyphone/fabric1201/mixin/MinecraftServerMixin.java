package dev.migzu.handyphone.fabric1201.mixin;

import dev.migzu.handyphone.server.PhoneService;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Depois do autosave e do {@code /save-all}: o mesmo ponto do {@code AFTER_SAVE} da Fabric API mais nova (o fim de
 * {@code saveEverything}, com o {@code flush}), que a Fabric API do 1.20.1 ainda não tem. Igual ao do Forge.
 */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	@Inject(method = "saveEverything", at = @At("RETURN"))
	private void handyphone$afterSave(boolean suppressLog, boolean flush, boolean force, CallbackInfoReturnable<Boolean> cir) {
		PhoneService.onAfterSave(flush);
	}
}
