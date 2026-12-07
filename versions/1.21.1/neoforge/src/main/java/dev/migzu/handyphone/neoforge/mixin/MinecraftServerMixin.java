package dev.migzu.handyphone.neoforge.mixin;

import dev.migzu.handyphone.server.PhoneService;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Depois do autosave e do {@code /save-all}: o mesmo ponto do {@code AFTER_SAVE} do Fabric (o fim de {@code saveEverything}), com o
 * {@code flush} que o {@code LevelEvent.Save} do NeoForge não informa.
 */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	@Inject(method = "saveEverything", at = @At("RETURN"))
	private void handyphone$afterSave(boolean suppressLog, boolean flush, boolean force, CallbackInfoReturnable<Boolean> cir) {
		PhoneService.onAfterSave(flush);
	}
}
