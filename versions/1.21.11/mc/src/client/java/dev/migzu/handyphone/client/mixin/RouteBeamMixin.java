package dev.migzu.handyphone.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.migzu.handyphone.client.phone.RouteBeam;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.state.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * O feixe da rota junto com as entidades de bloco (o sinalizador do jogo), na mesma fila de desenho. Medição NeoForge 1.21.11: o
 * {@code RenderLevelStageEvent} do NeoForge 21.11 não entrega o {@code SubmitNodeCollector} (o {@code AfterEntities} vem depois de a fila ser
 * desenhada), então o gancho fica no jogo puro, sem carregador (serviria também ao Fabric no lugar do {@code WorldRenderEvents.AFTER_ENTITIES}).
 */
@Mixin(LevelRenderer.class)
abstract class RouteBeamMixin {
	@Inject(method = "submitBlockEntities", at = @At("TAIL"))
	private void handyphone$routeBeam(PoseStack pose, LevelRenderState state, SubmitNodeStorage storage, CallbackInfo ci) {
		RouteBeam.collect(pose, storage, state.cameraRenderState.pos);
	}
}
