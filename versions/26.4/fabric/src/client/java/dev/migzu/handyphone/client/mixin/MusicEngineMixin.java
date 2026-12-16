package dev.migzu.handyphone.client.mixin;

import dev.migzu.handyphone.client.clip.MusicAudioOut;
import java.util.Map;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Música do celular (1.7): depois de {@code SoundEngine.play}, o {@link MusicAudioOut} guarda o acesso do jogo ao canal do som dele
 * ({@code ChannelHandle}). Pausar, despausar e perguntar ao canal passam por ele, que os põe na fila da thread de som: o OpenAL não se
 * toca da thread do jogo (o canal pode ser destruído e a fonte reaproveitada no meio).
 */
@Mixin(SoundEngine.class)
public abstract class MusicEngineMixin {
	@Shadow
	private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;

	@Inject(method = "play", at = @At("RETURN"))
	private void handyphone$musicHandle(SoundInstance instance, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
		MusicAudioOut.onPlayed(instance, instanceToChannel);
	}
}
