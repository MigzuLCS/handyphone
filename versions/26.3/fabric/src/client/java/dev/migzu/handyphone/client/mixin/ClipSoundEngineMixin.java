package dev.migzu.handyphone.client.mixin;

import com.mojang.blaze3d.audio.Channel;
import dev.migzu.handyphone.client.clip.ClipSounds;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Clipes de vídeo (1.6 B): o trecho de {@code SoundEngine.play} que configura o canal (na thread de som) recebe o tom e o volume já
 * calculados, o alcance, se repete e a posição: é ali que o som entra no registro do {@link ClipSounds}. O método é o lambda gerado pelo
 * compilador ({@code lambda$play$0}); numa versão nova do jogo o nome pode mudar e o mixin falha ao carregar (o teste de clipe avisa).
 */
@Mixin(SoundEngine.class)
public abstract class ClipSoundEngineMixin {
	@Inject(method = "lambda$play$0", at = @At("HEAD"))
	private static void handyphone$recordPlay(float pitch, float volume, SoundInstance instance, float range, boolean looping, boolean manualLoop,
		Vec3 position, Channel channel, CallbackInfo ci) {
		dev.migzu.handyphone.client.clip.ClipAudioOut.onChannel(instance, channel);
		dev.migzu.handyphone.client.clip.MusicAudioOut.onChannel(instance, channel);
		ClipSounds.onPlay(pitch, volume, instance, range, looping, position, channel);
	}
}
