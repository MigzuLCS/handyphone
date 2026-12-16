package dev.migzu.handyphone.client.phone;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.migzu.handyphone.client.os.PhoneClock;
import dev.migzu.handyphone.client.os.PhoneOS;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;

/**
 * O que fica fora da tela do aparelho, no mundo da mão (1.7): as teclas de volume da lateral direita ("+" em cima, "−" embaixo), o
 * indicador de volume que aparece ao lado delas por um instante, e o cartão "tocando agora" que flutua à direita, no alto, quando há
 * música tocando ou pausada. Tudo no espaço local do aparelho (face em z = 0, altura 1), paralelo à face: o clique é a mesma conta do
 * raio da tela ({@link PhoneController#pickPlane}). Só respondem ao clique com o celular expandido (a {@link PhoneInputScreen} é quem
 * chama {@link #click}); na mão as teclas nem aparecem (entram no corpo) e o cartão só aparece. O cartão é uma imagem do PhoneOS ({@link PhoneDisplay#CARD_TEXTURE}), refeita só quando muda.
 */
public final class PhoneSide {
	private static final float UNIT = 1f / PhoneOS.FACE_H;
	/** A lateral direita do corpo. */
	private static final float EDGE = PhoneHandRenderer.ASPECT / 2f + PhoneMesh.RIM;

	// Teclas de volume: quanto saem da lateral (solta e apertada), onde ficam na altura e na espessura.
	private static final float KEY_OUT = 0.021f, KEY_PRESSED_OUT = 0.008f;
	private static final float PLUS_Y0 = 0.215f, PLUS_Y1 = 0.315f, MINUS_Y0 = 0.095f, MINUS_Y1 = 0.195f;
	private static final float KEY_Z0 = -PhoneMesh.THICKNESS * 0.80f, KEY_Z1 = -PhoneMesh.THICKNESS * 0.20f;
	private static final float MARK_ARM = 0.0062f, MARK_THICK = 0.0015f;
	/** Folga do clique além da tecla, para fora (a tecla é fina vista de frente). */
	private static final float KEY_REACH = 0.022f;
	/** A tecla fica afundada ao menos isto (um clique rápido também se vê). */
	private static final long PRESS_MIN_NANOS = 140_000_000L;

	// Indicador de volume: 10 degraus empilhados ao lado das teclas.
	private static final float VOL_X0 = EDGE + KEY_OUT + 0.016f, VOL_W = 0.016f, VOL_GAP = 0.0042f, VOL_PAD = 0.0065f;
	private static final long VOL_HOLD_MS = 1500, VOL_IN_MS = 90, VOL_OUT_MS = 320;

	// Cartão: à direita do aparelho, no alto (um pouco abaixo do topo, para não sair da janela com o celular expandido). Expandido, fica
	// depois do indicador de volume e um ponto dele vale mais que um ponto da tela (lê-se melhor solto no mundo); na mão, com o aparelho
	// perto da borda direita da janela, fica mais perto e do tamanho da tela, para caber.
	private static final float CARD_GAP_HAND = 0.04f, CARD_GAP = 0.072f, CARD_Z = 0.012f, CARD_EXPANDED_SCALE = 1.2f;
	private static final float CARD_W = PhoneOS.SIDE_CARD_W * UNIT, CARD_H = PhoneOS.SIDE_CARD_H * UNIT, CARD_MARGIN = PhoneOS.SIDE_CARD_MARGIN * UNIT;
	private static final float CARD_TOP = 0.445f;
	/** Do outro lado (ver {@link #fit}) não há indicador de volume: o cartão fica mais perto do aparelho. */
	private static final float CARD_LEFT_X1 = -EDGE - 0.045f;
	/** Perto da borda da janela o cartão encolhe até isto para caber; abaixo de {@code CARD_FLIP} do tamanho, passa para o outro lado. */
	private static final float CARD_MIN_SCALE = 0.55f, CARD_FLIP = 0.7f, CARD_UNFLIP = 0.82f;

	/** Tecla apertada agora: +1, -1 ou 0. */
	private static int pressedKey;
	private static long pressedSince;
	/** Quanto cada tecla está afundada (0 a 1): {+, −}. */
	private static final float[] sink = new float[2];
	private static long lastNanos;
	private static long volumeShownAt = Long.MIN_VALUE / 2;
	private static int volumeLevel;
	private static float cardAlpha;
	private static float cardScale = 1f;
	/** O cartão está à esquerda do aparelho (não coube à direita), e onde começa em x neste quadro. */
	private static boolean cardLeft;
	private static float cardX0 = EDGE + CARD_GAP;

	private PhoneSide() {
	}

	// ------------------------------------------------------------------ clique (celular expandido)

	/** Um clique do botão esquerdo fora da tela do aparelho: tecla de volume ou cartão. Frações da janela (0..1). */
	static boolean click(PhoneController ctrl, double fracX, double fracY, double aspect) {
		float[] k = ctrl.pickPlane(fracX, fracY, aspect, (KEY_Z0 + KEY_Z1) / 2f);
		if (k != null && k[0] >= EDGE - PhoneMesh.RIM && k[0] <= EDGE + KEY_OUT + KEY_REACH && k[1] >= MINUS_Y0 - 0.012f && k[1] <= PLUS_Y1 + 0.012f) {
			volume(ctrl, k[1] >= (MINUS_Y1 + PLUS_Y0) / 2f ? 1 : -1);
			return true;
		}
		if (cardAlpha < 0.6f || !ctrl.display.cardVisible()) {
			return false;
		}
		float[] c = ctrl.pickPlane(fracX, fracY, aspect, CARD_Z);
		if (c == null) {
			return false;
		}
		float px = (c[0] - cardX0) / (UNIT * cardScale), py = (CARD_TOP - c[1]) / (UNIT * cardScale);
		synchronized (ctrl.os) {
			return ctrl.os.sideCardTap(px, py);
		}
	}

	private static void volume(PhoneController ctrl, int dir) {
		pressedKey = dir;
		lastDir = dir;
		pressedSince = System.nanoTime();
		synchronized (ctrl.os) {
			volumeLevel = ctrl.os.sideVolume(dir);
		}
		volumeShownAt = PhoneClock.millis();
	}

	/** O botão do mouse soltou (ou a tela fechou): a tecla volta. */
	static void release() {
		pressedKey = 0;
	}

	/** Centro de uma tecla de volume no espaço local do aparelho, {x, y, z}; para os testes clicarem ({@link PhoneController#project}). */
	public static float[] keyCenter(int dir) {
		return new float[] {EDGE + KEY_OUT * 0.6f, dir > 0 ? (PLUS_Y0 + PLUS_Y1) / 2f : (MINUS_Y0 + MINUS_Y1) / 2f, (KEY_Z0 + KEY_Z1) / 2f};
	}

	/** Um ponto do cartão (em pontos dele, como {@link PhoneOS#sideCardTap}) no espaço local do aparelho, {x, y, z}; para os testes. */
	public static float[] cardPoint(float px, float py) {
		return new float[] {cardX0 + px * UNIT * cardScale, CARD_TOP - py * UNIT * cardScale, CARD_Z};
	}

	/** O indicador de volume está à vista; para os testes. */
	public static boolean volumeShown() {
		return volumeAlpha() > 0f;
	}

	// ------------------------------------------------------------------ desenho

	/** As teclas de volume deste quadro (cor do tema, afundadas ou não), para irem junto com o corpo ({@code submitModel}). */
	static List<PhoneMesh.Part> keys(PhoneController ctrl) {
		long now = System.nanoTime();
		float dt = lastNanos == 0 ? 0f : Math.min((now - lastNanos) / 1e9f, 0.1f);
		lastNanos = now;
		boolean held = now - pressedSince < PRESS_MIN_NANOS;
		for (int i = 0; i < 2; i++) {
			int dir = i == 0 ? 1 : -1;
			float target = (pressedKey == dir || (held && lastDir == dir)) ? 1f : 0f;
			float step = dt / (target > sink[i] ? 0.035f : 0.09f);
			sink[i] = target > sink[i] ? Math.min(target, sink[i] + step) : Math.max(target, sink[i] - step);
		}
		frameDt = dt;
		int[] colors = ctrl.os.sideKeyColors();
		// As teclas só aparecem com o celular expandido, que é quando funcionam; na mão (andando) entram no corpo e somem, saindo e
		// entrando junto com a animação de expandir (pedido do Migzu, 2026-12-13).
		float shown = Math.clamp(ctrl.expand.f(), 0f, 1f);
		if (shown <= 0.01f) {
			return List.of();
		}
		// Paradas (quase sempre): as mesmas do quadro anterior, sem montar nada.
		boolean still = sink[0] == 0f && sink[1] == 0f && shown >= 1f;
		if (still && restKeys != null && restColors[0] == colors[0] && restColors[1] == colors[1]) {
			return restKeys;
		}
		float plusOut = Mth.lerp(sink[0], KEY_OUT, KEY_PRESSED_OUT) * shown, minusOut = Mth.lerp(sink[1], KEY_OUT, KEY_PRESSED_OUT) * shown;
		float x0 = EDGE - 0.004f, markZ = KEY_Z1 + 0.0006f;
		float px = EDGE + plusOut - KEY_OUT * 0.47f, py = (PLUS_Y0 + PLUS_Y1) / 2f;
		float mx = EDGE + minusOut - KEY_OUT * 0.47f, my = (MINUS_Y0 + MINUS_Y1) / 2f;
		List<PhoneMesh.Part> parts = List.of(
			new PhoneMesh.Part(colors[0], PhoneMesh.boxQuads(x0, PLUS_Y0, KEY_Z0, EDGE + plusOut, PLUS_Y1, KEY_Z1, 0f)),
			new PhoneMesh.Part(colors[0], PhoneMesh.boxQuads(x0, MINUS_Y0, KEY_Z0, EDGE + minusOut, MINUS_Y1, KEY_Z1, 0f)),
			// "+" (duas barras) e "−" na face da frente de cada tecla.
			new PhoneMesh.Part(colors[1], PhoneMesh.frontQuad(px - MARK_ARM, py - MARK_THICK, px + MARK_ARM, py + MARK_THICK, markZ)),
			new PhoneMesh.Part(colors[1], PhoneMesh.frontQuad(px - MARK_THICK, py - MARK_ARM, px + MARK_THICK, py + MARK_ARM, markZ + 0.0002f)),
			new PhoneMesh.Part(colors[1], PhoneMesh.frontQuad(mx - MARK_ARM, my - MARK_THICK, mx + MARK_ARM, my + MARK_THICK, markZ)));
		if (still) {
			restKeys = parts;
			restColors = colors;
		}
		return parts;
	}

	/** As teclas soltas, prontas, e as cores com que foram feitas. */
	private static List<PhoneMesh.Part> restKeys;
	private static int[] restColors = new int[2];

	/** A última tecla apertada, e o tempo deste quadro (medido em {@link #keys}). */
	private static int lastDir;
	private static float frameDt;

	/** Indicador de volume e cartão; chamado pelo desenho da mão, com a pilha de poses já no espaço do aparelho. */
	static void submit(SubmitNodeCollector collector, PoseStack poseStack, PhoneController ctrl, float pullProgress, float mirror) {
		float settled = Math.clamp((pullProgress - 0.85f) / 0.15f, 0f, 1f) * Math.clamp(ctrl.raise.f(), 0f, 1f) * (1f - Math.clamp(mirror * 4f, 0f, 1f));

		float va = volumeAlpha() * settled;
		if (va > 0f) {
			int level = volumeLevel;
			collector.order(PhoneHandRenderer.ORDER_SIDE_VOLUME).submitCustomGeometry(poseStack, RenderTypes.text(PhoneDisplay.BODY_TEXTURE),
				(pose, buffer) -> volumeBar(pose, buffer, level, va));
		}

		// O cartão aparece e some aos poucos (e escorrega um pouco de dentro para fora).
		boolean wanted = ctrl.display.cardVisible() && settled > 0.97f;
		if (!wanted && cardAlpha <= 0f) {
			return;
		}
		// O lugar do cartão é à direita. Se ali ele teria de encolher demais para caber na janela (janela estreita, com o aparelho na mão
		// perto da borda), vai para a esquerda do aparelho. A troca de lado é um some-e-aparece, nunca um salto.
		float e = Math.clamp(ctrl.expand.f(), 0f, 1f);
		float grow = Mth.lerp(e, 1f, CARD_EXPANDED_SCALE), rightX0 = EDGE + Mth.lerp(e, CARD_GAP_HAND, CARD_GAP);
		float fitRight = fit(ctrl, false, rightX0, grow);
		boolean left = cardLeft ? fitRight < CARD_UNFLIP : fitRight < CARD_FLIP;
		if (left != cardLeft) {
			if (cardAlpha <= 0f) {
				cardLeft = left;
			} else {
				wanted = false;
			}
		}
		float dt = frameDt;
		cardAlpha = wanted ? Math.min(1f, cardAlpha + dt / 0.22f) : Math.max(0f, cardAlpha - dt / 0.14f);
		if (cardAlpha <= 0f) {
			return;
		}
		cardScale = grow * Math.clamp(cardLeft ? fit(ctrl, true, CARD_LEFT_X1, grow) : fitRight, CARD_MIN_SCALE, 1f);
		float a = cardAlpha * cardAlpha * (3f - 2f * cardAlpha);
		float s = cardScale, m = CARD_MARGIN * s;
		cardX0 = cardLeft ? CARD_LEFT_X1 - CARD_W * s : rightX0;
		// Aparece escorregando de perto do aparelho para fora.
		float slide = (1f - a) * (cardLeft ? 0.03f : -0.03f);
		float x0 = cardX0 + slide - m, x1 = cardX0 + slide + CARD_W * s + m;
		float y1 = CARD_TOP + m, y0 = CARD_TOP - CARD_H * s - m;
		int color = (Math.round(a * 255f) << 24) | 0xFFFFFF;
		collector.order(PhoneHandRenderer.ORDER_SIDE_CARD).submitCustomGeometry(poseStack, RenderTypes.text(PhoneDisplay.CARD_TEXTURE), (pose, buffer) -> {
			int light = LightCoordsUtil.FULL_BRIGHT;
			buffer.addVertex(pose, x0, y0, CARD_Z).setColor(color).setUv(0f, 1f).setLight(light);
			buffer.addVertex(pose, x1, y0, CARD_Z).setColor(color).setUv(1f, 1f).setLight(light);
			buffer.addVertex(pose, x1, y1, CARD_Z).setColor(color).setUv(1f, 0f).setLight(light);
			buffer.addVertex(pose, x0, y1, CARD_Z).setColor(color).setUv(0f, 0f).setLight(light);
		});
	}

	/**
	 * Quanto do tamanho o cartão pode ter para caber na janela daquele lado do aparelho: 1 = cabe inteiro, menos = teria de encolher
	 * (na mão o aparelho fica perto da borda da janela, e numa janela estreita o cartão inteiro passaria dela).
	 */
	private static float fit(PhoneController ctrl, boolean left, float nearX, float grow) {
		Window window = Minecraft.getInstance().getWindow();
		int w = window.getGuiScaledWidth(), h = window.getGuiScaledHeight();
		if (w <= 0 || h <= 0) {
			return 1f;
		}
		double aspect = (double) w / h;
		float y = CARD_TOP - CARD_H * grow / 2f, span = (CARD_W + CARD_MARGIN) * grow, farX = left ? nearX - span : nearX + span;
		float[] near = ctrl.project(nearX, y, CARD_Z, aspect), far = ctrl.project(farX, y, CARD_Z, aspect);
		if (near == null || far == null) {
			return 1f;
		}
		float edge = left ? 0.015f : 0.985f;
		float room = left ? near[0] - edge : edge - near[0], need = Math.abs(far[0] - near[0]);
		return need < 1e-4f ? 1f : Math.clamp(room / need, 0f, 1f);
	}

	private static float volumeAlpha() {
		long age = PhoneClock.millis() - volumeShownAt;
		if (age < 0 || age > VOL_HOLD_MS + VOL_OUT_MS) {
			return 0f;
		}
		if (age < VOL_IN_MS) {
			return age / (float) VOL_IN_MS;
		}
		return age <= VOL_HOLD_MS ? 1f : 1f - (age - VOL_HOLD_MS) / (float) VOL_OUT_MS;
	}

	/** Uma placa escura com 10 degraus: os acesos são o volume. No plano da face, ao lado das teclas. */
	private static void volumeBar(PoseStack.Pose pose, VertexConsumer buffer, int level, float alpha) {
		int light = LightCoordsUtil.FULL_BRIGHT;
		float y0 = MINUS_Y0, y1 = PLUS_Y1, seg = (y1 - y0 - 9 * VOL_GAP) / 10f;
		float x0 = VOL_X0, x1 = VOL_X0 + VOL_W, c = VOL_PAD * 0.55f;
		int back = argb(0x15161C, 0.86f * alpha);
		// Placa com os cantos cortados (três faixas), no estilo de blocos do aparelho.
		rect(pose, buffer, x0 - VOL_PAD + c, y0 - VOL_PAD, x1 + VOL_PAD - c, y0 - VOL_PAD + c, 0f, back, light);
		rect(pose, buffer, x0 - VOL_PAD, y0 - VOL_PAD + c, x1 + VOL_PAD, y1 + VOL_PAD - c, 0f, back, light);
		rect(pose, buffer, x0 - VOL_PAD + c, y1 + VOL_PAD - c, x1 + VOL_PAD - c, y1 + VOL_PAD, 0f, back, light);
		int lit = Math.round(level / 10f);
		for (int i = 0; i < 10; i++) {
			float sy = y0 + i * (seg + VOL_GAP);
			rect(pose, buffer, x0, sy, x1, sy + seg, 0.0006f, i < lit ? argb(0xFFFFFF, 0.96f * alpha) : argb(0xFFFFFF, 0.16f * alpha), light);
		}
	}

	private static int argb(int rgb, float alpha) {
		return (Math.round(Math.clamp(alpha, 0f, 1f) * 255f) << 24) | rgb;
	}

	private static void rect(PoseStack.Pose pose, VertexConsumer buffer, float x0, float y0, float x1, float y1, float z, int color, int light) {
		buffer.addVertex(pose, x0, y0, z).setColor(color).setUv(0.5f, 0.5f).setLight(light);
		buffer.addVertex(pose, x1, y0, z).setColor(color).setUv(0.5f, 0.5f).setLight(light);
		buffer.addVertex(pose, x1, y1, z).setColor(color).setUv(0.5f, 0.5f).setLight(light);
		buffer.addVertex(pose, x0, y1, z).setColor(color).setUv(0.5f, 0.5f).setLight(light);
	}
}
