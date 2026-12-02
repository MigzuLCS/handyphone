package dev.migzu.handyphone.client.mixin;

import dev.migzu.handyphone.client.phone.PhoneWorldModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pose do braço que segura o celular (usando ou tirando foto), por cima da pose que o jogo calculou (Minecraft 1.21.1). */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelMixin {
	@Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
	private void handyphone$phoneArm(final LivingEntity entity, final float limbSwing, final float limbSwingAmount, final float ageInTicks,
		final float netHeadYaw, final float headPitch, final CallbackInfo ci) {
		PhoneWorldModel.poseArm((HumanoidModel<?>) (Object) this, entity);
	}
}
