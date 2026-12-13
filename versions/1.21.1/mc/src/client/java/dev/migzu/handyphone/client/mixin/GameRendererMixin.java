package dev.migzu.handyphone.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.migzu.handyphone.client.phone.PhoneCameraSource;
import dev.migzu.handyphone.client.phone.PhoneController;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * As molas do celular avançam uma vez por quadro; o FOV com que a mão é desenhada fica guardado para o clique; e, logo antes da mão, a câmera do
 * celular captura o mundo (Minecraft 1.21.1).
 */
// O Iris redireciona a chamada das mãos em renderItemInHand (para pulá-la com shader); o @WrapOperation do MixinExtras envolve o
// redirecionamento (prioridade acima da dele = aplicado depois), então a nossa escolha de chamar direto ou seguir adiante vale com ou sem Iris.
@Mixin(value = GameRenderer.class, priority = 1500)
public abstract class GameRendererMixin {
	@Shadow
	private double getFov(Camera camera, float partialTicks, boolean useFovSetting) {
		throw new AssertionError();
	}

	/** Uma vez por quadro, mesmo quando a mão não é desenhada (terceira pessoa, dormindo, F1). */
	@Inject(method = "render", at = @At("HEAD"))
	private void handyphone$advancePhone(final DeltaTracker deltaTracker, final boolean renderLevel, final CallbackInfo ci) {
		PhoneController.INSTANCE.advance();
		PhoneCameraSource.INSTANCE.beginFrame();
		// O boneco da videochamada (1.8) é desenhado aqui, antes do mundo e fora do pipeline do Iris.
		dev.migzu.handyphone.client.clip.VideoCallCapture.INSTANCE.beginFrame();
	}

	/** O FOV da mão muda debaixo d'água, na lava e ao morrer; o desenho do celular compensa (ver PhoneHandRenderer). */
	@Inject(method = "renderItemInHand", at = @At("HEAD"))
	private void handyphone$handFov(final Camera camera, final float partialTicks, final Matrix4f frustum, final CallbackInfo ci) {
		PhoneController.handFov = (float) getFov(camera, partialTicks, false);
		// Ponto de captura da câmera do celular: o mundo já está no alvo principal, a mão e a interface ainda não.
		PhoneCameraSource.INSTANCE.onWorldRendered(Minecraft.getInstance().getMainRenderTarget());
	}

	/**
	 * Depois da captura, o jogo desenha as mãos pelo caminho de sempre. Com shader o Iris pula esta chamada (ele já as desenhou dentro do mundo);
	 * quando a câmera as adiou, ou na selfie (o Iris não desenha a mão com a câmera solta), esta chamada as desenha de verdade, direto, sem passar
	 * pelo redirecionamento do Iris. Sem shader, ou sem adiamento, tudo segue como era.
	 */
	@WrapOperation(
		method = "renderItemInHand",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/player/LocalPlayer;I)V")
	)
	private void handyphone$drawDeferredHands(
		final ItemInHandRenderer hands, final float partialTicks, final PoseStack poseStack, final MultiBufferSource.BufferSource buffers,
		final LocalPlayer player, final int light, final Operation<Void> original
	) {
		PhoneCameraSource camera = PhoneCameraSource.INSTANCE;
		if (camera.takeDeferredHands() || camera.selfieHandsWithShader()) {
			camera.deferredHandsPass(true);
			try {
				// O Iris termina com glDepthMask(false) chamado direto no OpenGL, sem passar pelo GlStateManager, que continua achando a escrita
				// de profundidade ligada e por isso não a liga de novo: o braço (uma caixa) saía de dentro para fora, as faces de trás por cima, e
				// o glClear da profundidade antes da mão também não limpava nada. Alterna a máscara para o cache e o OpenGL voltarem a combinar.
				RenderSystem.depthMask(false);
				RenderSystem.depthMask(true);
				RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
				hands.renderHandsWithItems(partialTicks, poseStack, buffers, player, light);
				buffers.endBatch();
			} finally {
				camera.deferredHandsPass(false);
			}
		} else {
			original.call(hands, partialTicks, poseStack, buffers, player, light);
		}
	}
}
