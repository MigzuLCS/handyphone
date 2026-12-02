package dev.migzu.handyphone.client.phone;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.migzu.handyphone.client.os.PhoneData;
import dev.migzu.handyphone.client.os.PhoneOS;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.world.phys.Vec3;

/**
 * O feixe de luz no mundo, sobre o destino da rota ("Ir até aqui"), como o de um waypoint: uma coluna azul clara
 * de ponta a ponta da altura do mundo, desenhada com a mesma rotina do feixe do sinalizador (beacon). Só a rota
 * ativa ganha feixe, nunca os locais salvos.
 *
 * <p>Como qualquer coisa do mundo, o feixe só aparece dentro da distância de renderização do jogo; mais longe,
 * vale o indicador de seta e distância do {@link RouteHud}. Lê o estado sem a trava do PhoneOS (ela fica presa
 * durante o desenho do celular).
 */
public final class RouteBeam {
	/** Azul claro, igual ao do mapa do celular. */
	/** Azul claro (0x8CD7FF); o 1.20.1 recebe a cor do feixe em r, g, b de 0 a 1. */
	private static final float[] COLOR = {0x8C / 255f, 0xD7 / 255f, 0xFF / 255f};

	private RouteBeam() {
	}

	/**
	 * O carregador chama isto depois de desenhar as partes translúcidas do mundo, com a pilha de poses do mundo (coordenadas relativas à
	 * câmera) e o buffer em que desenhar (no NeoForge, o {@code RenderLevelStageEvent}).
	 */
	public static void render(PoseStack pose, MultiBufferSource buffers, Vec3 camera, float partialTicks) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return;
		}
		PhoneOS os = PhoneController.INSTANCE.os;
		PhoneData.HudView hud = os.hud();
		PhoneData.Fix fix = os.self().fix;
		if (!hud.hasRoute() || !hud.routeKnown() || fix == null || !hud.routeDimension().equals(fix.dimension())) {
			return;
		}
		pose.pushPose();
		// As coordenadas do desenho são relativas à câmera; o feixe começa no fundo do mundo e vai até o topo.
		pose.translate(hud.routeX() - camera.x, -camera.y, hud.routeZ() - camera.z);
		BeaconRenderer.renderBeaconBeam(
			pose, buffers, BeaconRenderer.BEAM_LOCATION, partialTicks, 1.0F, mc.level.getGameTime(), mc.level.getMinBuildHeight(), mc.level.getHeight(), COLOR,
			0.32F, 0.45F
		);
		pose.popPose();
	}
}
