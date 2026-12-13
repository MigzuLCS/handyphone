package dev.migzu.handyphone.client.mixin;

import com.mojang.blaze3d.audio.Channel;
import dev.migzu.handyphone.client.clip.ClipSounds;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Clipes de vídeo (1.6 B): começo, fim e mudanças (volume, tom, posição) de cada canal de som, para o {@link ClipSounds} (igual ao do 26.3). */
@Mixin(Channel.class)
public abstract class ClipChannelMixin {
	@Inject(method = "play", at = @At("HEAD"))
	private void handyphone$started(CallbackInfo ci) {
		ClipSounds.onStarted((Channel) (Object) this);
		dev.migzu.handyphone.client.clip.ClipAudioOut.onChannelPlay((Channel) (Object) this);
		dev.migzu.handyphone.client.clip.MusicAudioOut.onChannelPlay((Channel) (Object) this);
	}

	/**
	 * Fechar qualquer tela ({@code setScreen(null)}) faz o jogo despausar todos os canais ({@code SoundManager.resume}); a música que o
	 * jogador pausou no app Música tocava um trecho até o próximo tick pausá-la de novo (achado da Kuvshinka, 1.8). Esse canal fica pausado.
	 */
	@Inject(method = "unpause", at = @At("HEAD"), cancellable = true)
	private void handyphone$unpause(CallbackInfo ci) {
		if (dev.migzu.handyphone.client.clip.MusicAudioOut.keepPaused((Channel) (Object) this)) {
			ci.cancel();
		}
	}

	@Inject(method = {"stop", "destroy"}, at = @At("HEAD"))
	private void handyphone$stopped(CallbackInfo ci) {
		ClipSounds.onStopped((Channel) (Object) this);
	}

	@Inject(method = "setVolume", at = @At("HEAD"))
	private void handyphone$volume(float volume, CallbackInfo ci) {
		ClipSounds.onVolume((Channel) (Object) this, volume);
	}

	@Inject(method = "setPitch", at = @At("HEAD"))
	private void handyphone$pitch(float pitch, CallbackInfo ci) {
		ClipSounds.onPitch((Channel) (Object) this, pitch);
	}

	@Inject(method = "setSelfPosition", at = @At("HEAD"))
	private void handyphone$position(Vec3 position, CallbackInfo ci) {
		ClipSounds.onPosition((Channel) (Object) this, position);
	}
}
