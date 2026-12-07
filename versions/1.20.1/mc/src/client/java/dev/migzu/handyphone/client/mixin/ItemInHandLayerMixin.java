package dev.migzu.handyphone.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.migzu.handyphone.client.phone.PhoneWorldModel;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Na mão principal de quem está com o celular, o celular no lugar do item (terceira pessoa e os outros jogadores). No 1.21.1 a camada nem chama o
 * desenho de cada mão quando as duas estão vazias, então o celular entra aqui, no começo da camada, e a mão secundária segue o caminho do jogo.
 */
@Mixin(ItemInHandLayer.class)
public abstract class ItemInHandLayerMixin {
	@Shadow
	protected abstract void renderArmWithItem(LivingEntity entity, ItemStack stack, ItemDisplayContext context, HumanoidArm arm, PoseStack poseStack,
		MultiBufferSource buffers, int light);

	@Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/LivingEntity;FFFFFF)V",
		at = @At("HEAD"), cancellable = true)
	private void handyphone$phone(final PoseStack poseStack, final MultiBufferSource buffers, final int light, final LivingEntity entity,
		final float limbSwing, final float limbSwingAmount, final float partialTicks, final float ageInTicks, final float netHeadYaw, final float headPitch,
		final CallbackInfo ci) {
		int[] phone = PhoneWorldModel.phoneOf(entity);
		if (phone == null) {
			return;
		}
		ArmedModel model = (ArmedModel) ((RenderLayer<?, ?>) (Object) this).getParentModel();
		HumanoidArm main = entity.getMainArm();
		poseStack.pushPose();
		PhoneWorldModel.render(model, phone, main, poseStack, buffers, light);
		HumanoidArm off = main.getOpposite();
		renderArmWithItem(entity, entity.getOffhandItem(), off == HumanoidArm.RIGHT ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
			: ItemDisplayContext.THIRD_PERSON_LEFT_HAND, off, poseStack, buffers, light);
		poseStack.popPose();
		ci.cancel();
	}
}
