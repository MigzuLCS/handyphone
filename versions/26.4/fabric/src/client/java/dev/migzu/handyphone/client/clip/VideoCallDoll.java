package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import dev.migzu.handyphone.client.mixin.GameRendererBobAccessor;
import dev.migzu.handyphone.client.mixin.PictureInPictureAccessor;
import dev.migzu.handyphone.client.phone.PhoneHolder;
import dev.migzu.handyphone.client.phone.PhoneWorldModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * O boneco da câmera da frente da videochamada (1.8, padrão da frente; decisão do Migzu em 2026-12-12): o modelo do próprio jogador
 * (skin, armadura, a cabeça seguindo um pouco o olhar) desenhado fora da tela pelo mesmo "retrato" do inventário, num renderizador
 * próprio (nada aparece na tela nem disputa o retrato de outro mod), numa textura do tamanho do quadro da chamada. O braço do celular fica
 * como numa selfie (desce e sai do quadro) e o aparelho não aparece: a câmera é o celular. Só na thread de render.
 */
public final class VideoCallDoll {
	/** Enquadramento: busto (padrão; o outro lado corta as laterais para a tela em pé) ou rosto (comparação). */
	public static final int BUST = 0, FACE = 1;
	public static volatile int framing = BUST;

	private GuiEntityRenderer renderer;
	private final GuiRenderState scratch = new GuiRenderState();

	/** Desenha o boneco numa textura {@code w}x{@code h} (fundo transparente) e a devolve, ou null sem jogador. */
	GpuTexture render(int w, int h, float partialTick) {
		Minecraft mc = Minecraft.getInstance();
		LivingEntity player = mc.player;
		if (player == null) {
			return null;
		}
		if (renderer == null) {
			renderer = new GuiEntityRenderer(mc.getEntityRenderDispatcher());
		}
		EntityRenderState state = mc.getEntityRenderDispatcher().getRenderer(player).createRenderState(player, partialTick);
		state.shadowPieces.clear();
		state.outlineColor = 0;
		if (state instanceof PhoneHolder holder) {
			// Braço de selfie sem o aparelho (o celular é a câmera).
			holder.handyphone$setPhone(PhoneWorldModel.SELFIE, PhoneWorldModel.hiddenPhone());
		}
		if (state instanceof LivingEntityRenderState living) {
			// De frente para a câmera; a cabeça segue um pouco o olhar para cima e para baixo.
			living.bodyRot = 180f;
			living.yRot = 0f;
			living.xRot = Math.max(-25f, Math.min(25f, player.getXRot() * 0.4f));
			living.boundingBoxWidth /= living.scale;
			living.boundingBoxHeight /= living.scale;
			living.scale = 1f;
		}
		boolean face = framing == FACE;
		float scale = (face ? 187f : 125f) * h / 135f;
		float yOffset = face ? 0.62f : 0.73f;
		Vector3f translation = new Vector3f(0f, state.boundingBoxHeight / 2f + yOffset, 0f);
		Quaternionf rotation = new Quaternionf().rotateZ((float) Math.PI);
		Quaternionf camera = new Quaternionf();
		GuiEntityRenderState pip = new GuiEntityRenderState(state, translation, rotation, camera, 0, 0, w, h, scale, null);
		scratch.reset();
		// Desenhado no meio do mundo: sem zerar a neblina, o boneco sairia todo na cor dela (o retrato da interface roda sem neblina).
		GpuBufferSlice fog = RenderSystem.getShaderFog();
		RenderSystem.setShaderFog(((GameRendererBobAccessor) mc.gameRenderer).handyphone$fogRenderer().getBuffer(FogRenderer.FogMode.NONE));
		try {
			renderer.prepare(pip, scratch, mc.gameRenderer.featureRenderDispatcher(), 1);
		} finally {
			RenderSystem.setShaderFog(fog);
		}
		return ((PictureInPictureAccessor) renderer).handyphone$texture();
	}

	void close() {
		if (renderer != null) {
			renderer.close();
			renderer = null;
		}
	}
}
