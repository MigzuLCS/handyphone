package dev.migzu.handyphone.client.mixin;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A neblina do jogo, para o boneco da videochamada (desenhado no meio do mundo) sair sem ela. */
@Mixin(GameRenderer.class)
public interface GameRendererFogAccessor {
	@Accessor("fogRenderer")
	FogRenderer handyphone$fogRenderer();
}
