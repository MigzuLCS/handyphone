package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import dev.migzu.handyphone.client.mixin.GameRendererFogAccessor;
import dev.migzu.handyphone.client.mixin.PictureInPictureAccessor;
import dev.migzu.handyphone.client.phone.PhoneHolder;
import dev.migzu.handyphone.client.phone.PhoneWorldModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.pip.GuiEntityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * O boneco da câmera da frente da videochamada (1.8, padrão da frente; cópia do 26.3): o modelo do próprio jogador desenhado fora da tela
 * pelo mesmo "retrato" do inventário, num renderizador próprio (nada aparece na tela), numa textura do tamanho do quadro da chamada. No
 * 1.21.11 o retrato desenha pelo lote principal do jogo ({@code renderBuffers().bufferSource()}, o mesmo que a interface usa) e o esvazia
 * no alvo do retrato; chamado depois do mundo e antes da mão, o lote já está vazio. Braço de selfie sem o aparelho. Só na thread de render.
 */
public final class VideoCallDoll {
	/** Enquadramento: busto (padrão) ou rosto (comparação). */
	public static final int BUST = 0, FACE = 1;
	public static volatile int framing = BUST;

	private GuiEntityRenderer renderer;
	private final GuiRenderState scratch = new GuiRenderState();

	/** Desenha o boneco numa textura {@code w}x{@code h} (fundo transparente) e devolve a vista dela, ou null sem jogador. */
	GpuTextureView render(int w, int h, float partialTick) {
		Minecraft mc = Minecraft.getInstance();
		LivingEntity player = mc.player;
		if (player == null) {
			return null;
		}
		if (renderer == null) {
			renderer = new GuiEntityRenderer(mc.renderBuffers().bufferSource(), mc.getEntityRenderDispatcher());
		}
		EntityRenderState state = mc.getEntityRenderDispatcher().getRenderer(player).createRenderState(player, partialTick);
		state.shadowPieces.clear();
		state.outlineColor = 0;
		if (state instanceof PhoneHolder holder) {
			holder.handyphone$setPhone(PhoneWorldModel.SELFIE, PhoneWorldModel.hiddenPhone());
		}
		if (state instanceof LivingEntityRenderState living) {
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
		GuiEntityRenderState pip = new GuiEntityRenderState(state, translation, rotation, new Quaternionf(), 0, 0, w, h, scale, null);
		scratch.reset();
		// Desenhado no meio do mundo: sem zerar a neblina, o boneco sairia todo na cor dela.
		// O retrato também troca a projeção e a luz, que a mão (desenhada logo depois) usa: voltam como estavam.
		GpuBufferSlice fog = RenderSystem.getShaderFog();
		GpuBufferSlice projection = RenderSystem.getProjectionMatrixBuffer();
		ProjectionType projectionType = RenderSystem.getProjectionType();
		RenderSystem.setShaderFog(((GameRendererFogAccessor) mc.gameRenderer).handyphone$fogRenderer().getBuffer(FogRenderer.FogMode.NONE));
		try {
			renderer.prepare(pip, scratch, 1);
		} finally {
			RenderSystem.setShaderFog(fog);
			RenderSystem.setProjectionMatrix(projection, projectionType);
			mc.gameRenderer.getLighting().setupFor(Lighting.Entry.LEVEL);
		}
		return ((PictureInPictureAccessor) renderer).handyphone$textureView();
	}

	void close() {
		if (renderer != null) {
			renderer.close();
			renderer = null;
		}
	}
}
