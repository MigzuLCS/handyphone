package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.migzu.handyphone.client.phone.PhoneWorldModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.FogRenderer;
import org.joml.Matrix4f;
import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Quaternionf;

/**
 * O boneco da câmera da frente da videochamada (1.8; padrão da frente) no Minecraft 1.20.1 (cópia do 1.21.1; o retrato do 1.20.1 se
 * posiciona pelos pés, em inteiros): o modelo do próprio jogador desenhado pelo mesmo
 * caminho do inventário ({@code InventoryScreen.renderEntityInInventory}) num alvo próprio do tamanho do quadro da chamada, com projeção
 * própria; nada aparece na tela. Chamado no começo do quadro (fora do pipeline do Iris). Braço de selfie sem o aparelho
 * ({@link PhoneWorldModel#dollPass}). Só na thread de render; quem chama devolve o alvo principal.
 */
final class VideoCallDoll {
	/** Enquadramento: busto (padrão) ou rosto (comparação). */
	static final int BUST = 0, FACE = 1;
	static volatile int framing = BUST;

	private TextureTarget target;

	/** Desenha o boneco (fundo transparente) e devolve o alvo, ou null sem jogador. */
	TextureTarget render(int w, int h) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		if (player == null) {
			return null;
		}
		if (target == null || target.width != w || target.height != h) {
			close();
			target = new TextureTarget(w, h, true, Minecraft.ON_OSX);
			target.setClearColor(0f, 0f, 0f, 0f);
		}
		// O Iris deixa a máscara de profundidade desligada fora do GlStateManager: alternar força o estado de verdade antes de limpar.
		RenderSystem.depthMask(false);
		RenderSystem.depthMask(true);
		target.clear(Minecraft.ON_OSX);
		target.bindWrite(true);

		Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
		VertexSorting sorting = RenderSystem.getVertexSorting();
		RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0f, w, h, 0f, 1000f, 21000f), VertexSorting.ORTHOGRAPHIC_Z);
		PoseStack modelView = RenderSystem.getModelViewStack();
		modelView.pushPose();
		modelView.setIdentity();
		modelView.translate(0f, 0f, -11000f);
		RenderSystem.applyModelViewMatrix();
		float fogStart = RenderSystem.getShaderFogStart(), fogEnd = RenderSystem.getShaderFogEnd();

		// De frente para a câmera; a cabeça segue um pouco o olhar para cima e para baixo.
		float bodyRot = player.yBodyRot, bodyRotO = player.yBodyRotO, yRot = player.getYRot(), yRotO = player.yRotO, xRot = player.getXRot(),
			xRotO = player.xRotO, headRot = player.yHeadRot, headRotO = player.yHeadRotO;
		float pitch = Math.max(-25f, Math.min(25f, xRot * 0.4f));
		PhoneWorldModel.dollPass = true;
		try {
			FogRenderer.setupNoFog();
			player.yBodyRot = player.yBodyRotO = 180f;
			player.setYRot(180f);
			player.yRotO = 180f;
			player.yHeadRot = player.yHeadRotO = 180f;
			player.setXRot(pitch);
			player.xRotO = pitch;
			boolean face = framing == FACE;
			int scale = Math.round((face ? 187f : 125f) * h / 135f);
			float yOffset = face ? 0.62f : 0.73f;
			float height = player.getBbHeight() / Math.max(0.01f, player.getScale());
			// Os pés ficam abaixo do centro na mesma medida em que o 1.21.1 desloca o corpo a partir do centro.
			int feet = Math.round(h / 2f + (height / 2f + yOffset) * scale);
			GuiGraphics graphics = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
			InventoryScreen.renderEntityInInventory(graphics, w / 2, feet, scale, new Quaternionf().rotateZ((float) Math.PI), new Quaternionf(), player);
		} finally {
			PhoneWorldModel.dollPass = false;
			player.yBodyRot = bodyRot;
			player.yBodyRotO = bodyRotO;
			player.setYRot(yRot);
			player.yRotO = yRotO;
			player.setXRot(xRot);
			player.xRotO = xRotO;
			player.yHeadRot = headRot;
			player.yHeadRotO = headRotO;
			RenderSystem.setShaderFogStart(fogStart);
			RenderSystem.setShaderFogEnd(fogEnd);
			modelView.popPose();
			RenderSystem.applyModelViewMatrix();
			RenderSystem.setProjectionMatrix(projection, sorting);
		}
		return target;
	}

	void close() {
		if (target != null) {
			target.destroyBuffers();
			target = null;
		}
	}
}
