package dev.migzu.handyphone.client.mixin;

import dev.migzu.handyphone.client.clip.MusicAudioOut;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Música do celular (1.7): enquanto a música do app Música toca, a música normal do jogo (categoria Música) fica quieta: o que estava
 * tocando é parado uma vez e o jogo não começa outra. O {@link MusicAudioOut} decide; pausou ou parou a nossa, o jogo volta ao normal.
 * Discos de jukebox no mundo não passam por aqui.
 */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {
	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void handyphone$holdTick(CallbackInfo ci) {
		if (MusicAudioOut.holdGameMusic((MusicManager) (Object) this)) {
			ci.cancel();
		}
	}

	@Inject(method = "startPlaying", at = @At("HEAD"), cancellable = true)
	private void handyphone$holdStart(net.minecraft.sounds.Music music, CallbackInfo ci) {
		if (MusicAudioOut.holdGameMusic((MusicManager) (Object) this)) {
			ci.cancel();
		}
	}
}
