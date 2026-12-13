package dev.migzu.handyphone.client.phone;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.migzu.handyphone.client.ClientNet;
import dev.migzu.handyphone.client.os.PhoneOS;
import dev.migzu.handyphone.net.PhonePayloads;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix3f;

/**
 * O celular visto de fora (1.3): na mão do próprio jogador em terceira pessoa (F5) e na dos outros jogadores. Só o aparelho, com a tela parada do
 * tema (PhoneOS.renderStill), nada do que está nela. O braço que segura muda de pose (usando ou tirando foto).
 *
 * <p>Versão do Minecraft 1.21.1: não há "estado de render" do jogador como no 26.3, então a pose é calculada da própria entidade (o jogador local,
 * ou o que o servidor contou dos outros), no {@code setupAnim} do modelo e na camada do item na mão.
 */
public final class PhoneWorldModel {
	/** Poses: sem celular, usando (braço dobrado à frente), câmera (braço esticado na altura dos olhos), selfie. */
	public static final int NONE = 0, USE = 1, CAMERA = 2, SELFIE = 3;
	/** Distância máxima (blocos) em que o celular de alguém é desenhado. */
	public static final double MAX_DISTANCE = 30;
	/** Tema "sem aparelho": a pose do braço vale, mas o celular não é desenhado (a própria selfie). */
	static final int HIDDEN_PHONE = -1;
	/** O boneco da videochamada (1.8) está sendo desenhado: o próprio jogador sai com o braço de selfie e sem o aparelho. */
	public static boolean dollPass;
	/**
	 * Altura do aparelho no mundo, em blocos. Maior que um celular de verdade na mão de um jogador (de propósito: de longe precisa dar para
	 * ver); só vale aqui, na vista de fora. A primeira pessoa tem o próprio tamanho.
	 */
	static final float HEIGHT = 0.34f;

	/**
	 * Celular dos outros jogadores, como o servidor contou: UUID -> {pose, tema}. Só a thread do jogo mexe (os pacotes chegam nela);
	 * esvaziado ao entrar e sair do mundo.
	 */
	public static final Map<UUID, int[]> REMOTE = new HashMap<>();

	/** O que a tela dos outros mostra (1.7, {@code PhonePayloads.ACTIVITY_*}), como o servidor contou; só de quem escolheu "O que faço".
	 * Mesma thread e mesma vida do {@link #REMOTE}. */
	public static final Map<UUID, Integer> ACTIVITY = new HashMap<>();

	private PhoneWorldModel() {
	}

	/** {pose, tema} do celular deste jogador agora, ou null se não está com o celular (ou longe, invisível, espectador). */
	public static int[] phoneOf(LivingEntity entity) {
		if (!(entity instanceof Player player)) {
			return null;
		}
		Minecraft mc = Minecraft.getInstance();
		int pose;
		int theme;
		if (player == mc.player) {
			// O próprio jogador (F5) sempre se vê com o celular; a opção de privacidade vale só para os outros.
			pose = localPose();
			theme = screenCode(Math.max(0, localTheme()), localActivity);
			if (dollPass) {
				pose = SELFIE;
				theme = HIDDEN_PHONE;
			} else if (pose == SELFIE && PhoneLens.selfie()) {
				// Na própria selfie o celular está onde fica a câmera: só o braço esticado aparece (como numa selfie de verdade).
				theme = HIDDEN_PHONE;
			}
		} else {
			int[] remote = REMOTE.get(player.getUUID());
			if (remote == null) {
				return null;
			}
			pose = remote[0];
			theme = screenCode(remote[1], ACTIVITY.getOrDefault(player.getUUID(), 0));
		}
		if (pose == NONE || player.isInvisible() || player.isSpectator()) {
			return null;
		}
		var camera = mc.gameRenderer.getMainCamera();
		if (camera.isInitialized() && player.distanceToSqr(camera.getPosition()) > MAX_DISTANCE * MAX_DISTANCE) {
			return null;
		}
		return new int[] {pose, theme};
	}

	/** A pose do próprio celular agora (sem olhar a opção de privacidade). */
	static int localPose() {
		PhoneController ctrl = PhoneController.INSTANCE;
		if (!ctrl.isShown() || ctrl.raise.f() <= 0.4f) {
			return NONE;
		}
		PhoneOS os = ctrl.os;
		synchronized (os) {
			if (os.callVideoSending()) {
				// Videochamada (1.8): selfie real = braço esticado; de trás = celular apontado (câmera); o boneco (padrão da frente) = usando,
				// porque a vista do jogo não muda.
				return os.callSelfie() ? SELFIE : os.callCamera() == PhoneOS.CALL_CAMERA_BACK ? CAMERA : USE;
			}
		}
		if (!"camera".equals(ctrl.os.openAppId())) {
			return USE;
		}
		return ctrl.os.cameraSelfie() ? SELFIE : CAMERA;
	}

	static int localTheme() {
		return PhoneOS.THEME_IDS.indexOf(PhoneController.INSTANCE.os.themeId());
	}

	// ------------------------------------------------------------------ rede

	/** O que o servidor já sabe da nossa pose (código pose * 16 + tema); -1 = nada ainda nesta conexão. */
	private static int sentCode = -1;
	/**
	 * Ticks desde o último envio da pose. Uma pose pode se perder (o servidor descarta pacotes quando o orçamento acaba): com o celular na mão a
	 * pose é repetida a cada {@link #RESEND_TICKS}; o "guardado" é repetido uma vez, logo depois.
	 */
	private static int sinceSent;
	private static boolean noneRepeated;
	private static final int RESEND_TICKS = 100;

	/** Quem trata as poses dos outros; uma vez, na inicialização. */
	public static void register() {
		ClientNet.receive(PhonePayloads.PhonePoses.TYPE, packet -> {
			for (PhonePayloads.PoseEntry e : packet.entries()) {
				UUID id = new UUID(e.uuidHigh(), e.uuidLow());
				int pose = e.pose();
				if (pose <= NONE || pose > PhonePayloads.MAX_POSE) {
					REMOTE.remove(id);
					ACTIVITY.remove(id);
				} else {
					REMOTE.put(id, new int[] {pose, e.theme()});
				}
			}
		});
		ClientNet.receive(PhonePayloads.PhoneActivities.TYPE, packet -> {
			for (PhonePayloads.ActivityEntry e : packet.entries()) {
				UUID id = new UUID(e.uuidHigh(), e.uuidLow());
				int act = e.activity() < 0 || e.activity() > PhonePayloads.MAX_ACTIVITY ? 0 : e.activity();
				if (act == 0) {
					ACTIVITY.remove(id);
				} else {
					ACTIVITY.put(id, act);
				}
			}
		});
	}

	/** Entrou ou saiu de um mundo: começa do zero. */
	public static void reset() {
		sentCode = -1;
		sinceSent = 0;
		noneRepeated = false;
		REMOTE.clear();
		ACTIVITY.clear();
		sentActivity = -1;
		localActivity = 0;
	}

	/**
	 * A cada tick: avisa o servidor quando a pose do celular muda. Com "Mostrar o celular aos outros" desligado, manda sempre "guardado" (o
	 * servidor nem tem o que repassar). Servidor sem o canal (antigo, ou sem o mod): não manda nada.
	 */
	public static void tick(Minecraft mc) {
		if (mc.getConnection() == null || mc.player == null) {
			return;
		}
		sendActivity();
		int pose = PhoneController.INSTANCE.os.settings().othersView() != dev.migzu.handyphone.client.os.PhoneSettings.VIEW_HIDDEN ? localPose() : NONE;
		int theme = pose == NONE ? 0 : Math.max(0, localTheme());
		int code = pose * 16 + theme;
		sinceSent++;
		boolean resend = code == sentCode && sentCode > 0 && sinceSent >= RESEND_TICKS
			|| code == sentCode && sentCode == 0 && !noneRepeated && sinceSent >= RESEND_TICKS / 2;
		if ((code == sentCode && !resend) || (sentCode == -1 && pose == NONE)) {
			if (sentCode == -1 && pose == NONE) {
				sentCode = 0;
				noneRepeated = true;
			}
			return;
		}
		if (!ClientNet.canSend(PhonePayloads.PhonePose.TYPE)) {
			return;
		}
		ClientNet.send(new PhonePayloads.PhonePose(pose, theme));
		noneRepeated = code == sentCode && code == 0;
		sentCode = code;
		sinceSent = 0;
	}

	// ------------------------------------------------------------------ desenho

	/** O que a nossa tela mostra para os outros (só com "O que faço"; senão a tela inicial) e o que o servidor já sabe (-1 = nada). */
	private static int localActivity, sentActivity = -1;

	/** Tema (8 bits de baixo) e atividade juntos: o código que {@link PhoneDisplay#stillTexture} recebe. */
	static int screenCode(int theme, int activity) {
		return theme | activity << 8;
	}

	/**
	 * 1.7: a atividade da tela (Ajustes > Privacidade > "O que faço"), mandada só quando muda. Servidor sem o canal (antigo, ou sem o mod):
	 * nada é mandado, e o F5 mostra a mesma coisa que os outros veriam.
	 */
	private static void sendActivity() {
		PhoneOS os = PhoneController.INSTANCE.os;
		int act = PhonePayloads.ACTIVITY_HOME;
		if (os.settings().othersView() == dev.migzu.handyphone.client.os.PhoneSettings.VIEW_ACTIVITY && localPose() != NONE) {
			synchronized (os) {
				act = os.activity();
			}
		}
		localActivity = act;
		if (act == sentActivity || !ClientNet.canSend(PhonePayloads.PhoneActivity.TYPE)) {
			return;
		}
		ClientNet.send(new PhonePayloads.PhoneActivity(act));
		sentActivity = act;
	}

	/** Pose do braço da mão principal, por cima da que o jogo calculou (chamado no fim de {@code HumanoidModel.setupAnim}). */
	public static void poseArm(HumanoidModel<?> model, LivingEntity entity) {
		int[] phone = phoneOf(entity);
		if (phone == null) {
			return;
		}
		int pose = phone[0];
		boolean right = entity.getMainArm() == HumanoidArm.RIGHT;
		ModelPart arm = right ? model.rightArm : model.leftArm;
		float inward = right ? -1f : 1f;
		float headX = model.head.xRot, headY = model.head.yRot;
		float crouch = model.crouching ? 0.3f : 0f;
		if (pose == USE) {
			// Olhando para o celular: a cabeça baixa para a tela (um pouco do olhar de verdade ainda aparece) e o braço dobrado à frente,
			// com o aparelho na altura do peito, perto do rosto e puxado para o meio do corpo.
			float look = Mth.clamp(headX, -0.8f, 0.8f);
			model.head.xRot = HEAD_DOWN + look * 0.2f;
			// No 1.21.1 o chapéu (segunda camada da skin) copia a cabeça no fim do setupAnim, antes de nós: copia de novo.
			model.hat.copyFrom(model.head);
			arm.xRot = ARM_UP + look * 0.15f + crouch;
			arm.yRot = inward * 0.5f + headY * 0.3f;
			arm.zRot = 0f;
		} else if (pose == SELFIE) {
			// Selfie: braço para a frente e para baixo, na direção da lente, puxado para o meio do corpo. Na própria selfie (celular escondido)
			// o braço desce e sai do quadro; para quem olha de fora, vai reto para a frente na altura do ombro.
			boolean ownShot = phone[1] == HIDDEN_PHONE;
			float down = ownShot ? SELFIE_ARM_DOWN : SELFIE_ARM_LEVEL;
			arm.xRot = headX * 0.5f - Mth.HALF_PI + down + crouch;
			arm.yRot = headY + inward * SELFIE_ARM_IN;
			arm.zRot = 0f;
		} else {
			// Câmera: braço esticado na direção do olhar, um pouco para o meio, como quem enquadra.
			arm.xRot = headX - Mth.HALF_PI + crouch;
			arm.yRot = headY + inward * 0.12f;
			arm.zRot = 0f;
		}
	}

	/** Selfie: quanto o braço fica abaixo da horizontal e quanto vem para o meio do corpo (radianos). */
	private static final float SELFIE_ARM_DOWN = 0.55f, SELFIE_ARM_LEVEL = 0.08f, SELFIE_ARM_IN = 0.2f;

	/** Cabeça baixa (radianos) e braço levantado (radianos, negativo = para a frente) da pose "usando". */
	private static final float HEAD_DOWN = 0.55f, ARM_UP = -1.15f;

	/** Desenha o celular na mão principal (no lugar do item). {@code phone} = {@link #phoneOf}. */
	public static void render(ArmedModel model, int[] phone, HumanoidArm arm, PoseStack poseStack, MultiBufferSource buffers, int lightCoords) {
		if (phone[1] == HIDDEN_PHONE) {
			return;
		}
		PhoneController.INSTANCE.display.ensureTextures();
		ResourceLocation screen = PhoneDisplay.stillTexture(phone[1]);
		float side = arm == HumanoidArm.LEFT ? -1f : 1f;

		poseStack.pushPose();
		model.translateToHand(arm, poseStack);
		// Mesmo ponto de partida do item na mão (ItemInHandLayer): na palma, apontando para a frente.
		poseStack.mulPose(Axis.XP.rotationDegrees(-90f));
		poseStack.mulPose(Axis.YP.rotationDegrees(180f));
		poseStack.translate(side / 16f, 0.125f, -0.625f);
		// Usando, câmera e selfie: em pé, de frente para o rosto de quem segura (escolhido pelo Migzu).
		poseStack.mulPose(Axis.XP.rotationDegrees(-5f));
		poseStack.scale(HEIGHT, HEIGHT, HEIGHT);
		poseStack.translate(0f, 0.42f, PhoneMesh.THICKNESS / 2f);
		PhoneHandRenderer.submitModel(poseStack, buffers, new Matrix3f(), lightCoords, screen);
		poseStack.popPose();
	}
}
