package dev.migzu.handyphone.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.migzu.handyphone.client.phone.PhoneController;
import dev.migzu.handyphone.client.phone.PhoneHandRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Com o celular fora, ele ocupa a mão principal: o item que estiver nela não aparece (Minecraft 1.21.1). */
// Prioridade baixa = nossos injetores rodam antes dos do Iris. O Iris cancela renderArmWithItem fora das passadas dele quando o item não combina
// com a passada (iris$skipTranslucentHands); sem rodar antes, ele cancelaria o desenho tardio do celular (mãos adiadas) e o celular sumiria.
@Mixin(value = ItemInHandRenderer.class, priority = 500)
public abstract class FirstPersonHandsMixin {
	@Shadow
	private void renderPlayerArm(PoseStack poseStack, MultiBufferSource buffers, int light, float equippedProgress, float swingProgress, HumanoidArm arm) {
		throw new AssertionError();
	}

	/**
	 * Com shader, enquanto a câmera precisa de um quadro limpo, o Iris não desenha as mãos: elas voltam depois da captura (ver
	 * PhoneCameraSource.shouldDeferHands e GameRendererMixin).
	 */
	@Inject(method = "renderHandsWithItems", at = @At("HEAD"), cancellable = true)
	private void handyphone$deferForCamera(final CallbackInfo ci) {
		if (dev.migzu.handyphone.client.phone.PhoneCameraSource.INSTANCE.shouldDeferHands()) {
			ci.cancel();
		}
	}

	@Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
	private void handyphone$renderPhone(
		final AbstractClientPlayer player,
		final float partialTicks,
		final float pitch,
		final InteractionHand hand,
		final float swingProgress,
		final ItemStack stack,
		final float equippedProgress,
		final PoseStack poseStack,
		final MultiBufferSource buffers,
		final int light,
		final CallbackInfo ci
	) {
		PhoneController ctrl = PhoneController.INSTANCE;
		// Câmera em outra entidade (espectador assistindo alguém): a mão desenhada não é a do jogador; o celular dele não vai nela.
		Minecraft mc = Minecraft.getInstance();
		if (hand != InteractionHand.MAIN_HAND || !ctrl.isShown() || player.isScoping() || mc.getCameraEntity() != mc.player) {
			return;
		}
		HumanoidArm arm = player.getMainArm();
		// Selfie (frente 3): do outro lado da tela o celular fica sem braço.
		boolean mirrored = PhoneHandRenderer.mirrorProgress() >= 0.5f;
		poseStack.pushPose();
		long probe = dev.migzu.handyphone.client.os.OpenProbe.begin();
		PhoneHandRenderer.render(
			poseStack,
			buffers,
			light,
			arm,
			// Sobe de baixo da tela ao puxar e desce ao guardar, como uma troca de item; o valor do jogo (que cai quando o item da mão muda ou
			// ao atacar) não serve, senão o celular mergulharia.
			1f - ctrl.raise.f(),
			!player.isInvisible() && !mirrored,
			partialTicks,
			(armStack, armHeight) -> this.renderPlayerArm(armStack, buffers, light, armHeight, 0.0F, arm)
		);
		poseStack.popPose();
		dev.migzu.handyphone.client.os.OpenProbe.end("hand", probe);
		ci.cancel();
	}
}
