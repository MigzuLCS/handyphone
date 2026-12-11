package dev.migzu.handyphone.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.migzu.handyphone.client.clip.ClipAudioOut;
import dev.migzu.handyphone.client.clip.ClipSounds;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Clipes de vídeo (1.6 B), versão do Minecraft 1.21.1 (MEDIÇÃO 1.21.11: igual no 1.21.11): em {@code SoundEngine.play}, logo antes de o jogo mandar configurar o canal (o
 * primeiro {@code ChannelHandle.execute}), entra na fila do mesmo canal, na frente, o registro do som no {@link ClipSounds} (e o canal do som
 * de um clipe tocando, {@link ClipAudioOut}). O tom, o volume e a posição que o jogo calcula chegam logo depois, pelos ganchos do
 * {@link ClipChannelMixin}. No 26.3 o gancho é o lambda que configura o canal; aqui o lambda não leva o {@code SoundInstance} e o nome dele
 * muda com os patches do carregador, por isso o ponto é a chamada, e o único valor local lido é o canal (único do tipo).
 */
@Mixin(SoundEngine.class)
public abstract class ClipSoundEngineMixin {
	@Inject(method = "play", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/sounds/ChannelAccess$ChannelHandle;execute(Ljava/util/function/Consumer;)V", ordinal = 0))
	private void handyphone$recordPlay(SoundInstance instance, CallbackInfoReturnable<SoundEngine.PlayResult> ci, @Local ChannelAccess.ChannelHandle handle) {
		handle.execute(channel -> {
			ClipAudioOut.onChannel(instance, channel);
			dev.migzu.handyphone.client.clip.MusicAudioOut.onChannel(instance, channel);
			ClipSounds.onPlay(instance, channel);
		});
	}
}
