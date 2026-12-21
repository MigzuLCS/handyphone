package dev.migzu.handyphone.fabric1211.client;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.os.PhoneOS;
import dev.migzu.handyphone.client.phone.PhoneController;
import dev.migzu.handyphone.client.phone.PhoneLens;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.server.CallService;
import dev.migzu.handyphone.server.PhoneService;
import dev.migzu.handyphone.server.VoiceStatus;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.server.MinecraftServer;

/**
 * Só no ambiente de desenvolvimento, com {@code -Pshots=vc}: a videochamada (1.8) sem servidor nem segundo cliente. Cria um mundo plano
 * novo, a "Bia" é uma conta falsa no servidor integrado (como no gametest do 26.3: {@code CallService.useFakePeer}, voz fingida), liga,
 * manda quadros sintéticos e guarda os que o celular manda a ela. Capturas e quadros em {@code run/<versão>-fabric/screenshots/vc_*}.
 * (Igual no fabric1.20.1, só o pacote e o {@code createFreshLevel} mudam.)
 */
final class VideoCallShots {
	private record Step(int waitTicks, Consumer<Minecraft> action) {
	}

	private static final List<Step> STEPS = new ArrayList<>();
	private static int index = -1, countdown;
	private static boolean worldAsked;
	private static final UUID BIA = UUID.randomUUID();
	private static volatile byte[] lastSent;
	private static volatile int sentCount;
	private static long call;
	private static boolean pumping;
	private static int pumpSeq, ticks;
	private static String tag = "plain";

	private VideoCallShots() {
	}

	static boolean wanted() {
		String role = System.getProperty("hpdev.shots", "");
		return role.equals("vc") || role.equals("open");
	}

	/** Fora de um mundo (título ou a tela de acessibilidade da primeira abertura), com tudo carregado: cria o mundo plano (uma vez). */
	static void title(Minecraft mc) {
		if (worldAsked || mc.level != null || mc.screen == null || mc.getOverlay() != null) {
			return;
		}
		if (!(mc.screen instanceof TitleScreen)) {
			mc.setScreen(new TitleScreen());
			return;
		}
		worldAsked = true;
		GameRules rules = new GameRules();
		rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
		rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
		LevelSettings settings = new LevelSettings("hpvc-" + System.currentTimeMillis(), GameType.CREATIVE, false, Difficulty.PEACEFUL, true, rules,
			WorldDataConfiguration.DEFAULT);
		mc.createWorldOpenFlows().createFreshLevel(settings.levelName(), settings, new WorldOptions(1L, false, false),
			access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
			mc.screen);
	}

	/** Entrou no mundo: monta o roteiro. */
	static void start() {
		STEPS.clear();
		if ("open".equals(System.getProperty("hpdev.shots", ""))) {
			openProbe();
			return;
		}
		PhoneController ctrl = PhoneController.INSTANCE;
		PhoneOS os = ctrl.os;
		tag = shaders() ? "shader" : "plain";
		step(100, mc -> {
			mc.options.pauseOnLostFocus = false;
			server(mc, s -> {
				s.overworld().setDayTime(6000);
				VoiceStatus.serverStarted();
				VoiceStatus.setVoice(mc.player.getUUID(), true);
				PhoneService.numberFor(BIA);
				VoiceStatus.setVoice(BIA, true);
				PhoneService.calls().useFakePeer(BIA, payload -> {
					if (payload instanceof PhonePayloads.VideoRelay relay) {
						lastSent = relay.jpeg();
						sentCount++;
					}
				});
			});
			synchronized (os) {
				os.setTheme("flat");
			}
		});
		step(20, mc -> server(mc, s -> PhoneService.calls().startAs(BIA, PhoneService.numberFor(mc.player.getUUID()))));
		step(10, mc -> ctrl.open(true));
		step(30, mc -> {
			synchronized (os) {
				os.answerCallForTests();
			}
		});
		step(20, mc -> {
			synchronized (os) {
				call = os.callId();
			}
			server(mc, s -> PhoneService.videoCameraAs(BIA, call, PhonePayloads.VIDEO_ON, true));
			pumping = true;
			camera(os, PhoneOS.CALL_CAMERA_BACK);
		});
		step(60, mc -> {
			shot(mc, "vc_" + tag + "_1_traseira");
			save(mc, "vc_" + tag + "_sent_rear.jpg");
			camera(os, PhoneOS.CALL_CAMERA_FRONT);
		});
		step(60, mc -> {
			log("doll: selfie=" + PhoneLens.selfie() + " sent=" + sentCount);
			shot(mc, "vc_" + tag + "_2_boneco");
			save(mc, "vc_" + tag + "_sent_doll.jpg");
			ctrl.toggleExpanded();
		});
		// Na mão, andando e virando: o boneco segue indo, a vista é a de sempre.
		step(20, mc -> mc.options.keyUp.setDown(true));
		for (int i = 0; i < 4; i++) {
			int step = i;
			step(14, mc -> {
				mc.player.setYRot(mc.player.getYRot() + 35f);
				save(mc, "vc_" + tag + "_sent_doll_walk" + step + ".jpg");
				if (step == 2) {
					shot(mc, "vc_" + tag + "_3_boneco_andando");
				}
			});
		}
		step(10, mc -> {
			mc.options.keyUp.setDown(false);
			ctrl.toggleExpanded();
		});
		// 1.8 (2026-12-13): o botão de virar gira traseira -> boneco -> selfie real; o nome do modo aparece por 1,5 s.
		step(30, mc -> {
			log("chip gone: " + (os.callAreaCenter("video_real_selfie") == null) + " mode=" + os.callCameraMode());
			flip(os);
		});
		step(8, mc -> shot(mc, "vc_" + tag + "_4a_modo_selfie_real"));
		step(60, mc -> {
			log("real selfie: selfie=" + PhoneLens.selfie() + " mode=" + os.callCameraMode() + " sent=" + sentCount);
			shot(mc, "vc_" + tag + "_4_selfie_real");
			save(mc, "vc_" + tag + "_sent_selfie.jpg");
			ctrl.toggleExpanded();
		});
		// Na mão, andando e virando, a selfie real continua.
		step(20, mc -> mc.options.keyUp.setDown(true));
		for (int i = 0; i < 3; i++) {
			int step = i;
			step(14, mc -> {
				mc.player.setYRot(mc.player.getYRot() + 35f);
				save(mc, "vc_" + tag + "_sent_real_walk" + step + ".jpg");
				if (step == 1) {
					log("real selfie walking in hand: selfie=" + PhoneLens.selfie() + " inHand=" + ctrl.inHand());
					shot(mc, "vc_" + tag + "_5_selfie_real_andando");
				}
			});
		}
		// Na mão, o botão de virar: selfie real -> traseira -> boneco (fica no boneco para a próxima vez).
		step(10, mc -> {
			mc.options.keyUp.setDown(false);
			flip(os);
		});
		step(10, mc -> {
			log("flip in hand: mode=" + os.callCameraMode() + " selfie=" + PhoneLens.selfie());
			flip(os);
		});
		step(40, mc -> {
			log("back to doll: mode=" + os.callCameraMode() + " selfie=" + PhoneLens.selfie());
			pumping = false;
			server(mc, s -> {
				CallService calls = PhoneService.calls();
				calls.declineAs(BIA, calls.callOf(BIA));
			});
		});
		step(30, mc -> {
			ctrl.putAway();
			server(mc, s -> VoiceStatus.resetForTests());
			log("vc done, frames sent: " + sentCount);
		});
		step(40, Minecraft::stop);
		index = 0;
		countdown = STEPS.get(0).waitTicks();
	}

	/** 1.8.2 ({@code -Pshots=open}): mede a primeira puxada do celular e as seguintes ({@code OpenProbe}, resumo no log) e fecha o jogo. */
	private static void openProbe() {
		PhoneController ctrl = PhoneController.INSTANCE;
		dev.migzu.handyphone.client.os.OpenProbe.enable();
		step(300, mc -> mc.options.pauseOnLostFocus = false);
		for (int i = 0; i < 3; i++) {
			step(i == 0 ? 1 : 60, mc -> ctrl.open(false));
			step(100, mc -> ctrl.putAway());
		}
		step(20, mc -> ctrl.open(true));
		step(100, mc -> ctrl.putAway());
		step(40, Minecraft::stop);
		index = 0;
		countdown = STEPS.get(0).waitTicks();
	}

	/** Toca o botão de virar da tela da chamada (o mesmo caminho do clique e do esquerdo na mão). */
	private static void flip(PhoneOS os) {
		synchronized (os) {
			float[] c = os.callAreaCenter("video_flip");
			if (c == null) {
				log("no flip button");
			} else {
				os.pointerDown(c[0], c[1]);
				os.pointerUp(c[0], c[1]);
			}
		}
	}

	/** Fim de cada tick do cliente. */
	static void tick(Minecraft mc) {
		if (mc.player == null || index < 0) {
			return;
		}
		ticks++;
		if (pumping && ticks % 2 == 0) {
			byte[] frame = synthetic(++pumpSeq);
			int seq = pumpSeq;
			long id = call;
			server(mc, s -> PhoneService.videoFrameAs(BIA, id, seq, frame));
		}
		if (index >= STEPS.size() || --countdown > 0) {
			return;
		}
		try {
			STEPS.get(index).action().accept(mc);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("[hpdev] vc step {} failed", index, e);
		}
		index++;
		if (index < STEPS.size()) {
			countdown = STEPS.get(index).waitTicks();
		}
	}

	private static void step(int waitTicks, Consumer<Minecraft> action) {
		STEPS.add(new Step(waitTicks, action));
	}

	private static void camera(PhoneOS os, int camera) {
		synchronized (os) {
			os.setCallCameraForTests(camera);
		}
	}

	private static void server(Minecraft mc, Consumer<MinecraftServer> action) {
		MinecraftServer server = mc.getSingleplayerServer();
		if (server != null) {
			server.execute(() -> action.accept(server));
		}
	}

	private static boolean shaders() {
		try {
			Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
			Object instance = api.getMethod("getInstance").invoke(null);
			return (Boolean) api.getMethod("isShaderPackInUse").invoke(instance);
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			return false;
		}
	}

	private static void log(String msg) {
		HandyPhoneCore.LOGGER.info("[hpdev] {}", msg);
	}

	private static void shot(Minecraft mc, String name) {
		Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), msg -> log(msg.getString()));
	}

	/** O último quadro que o celular mandou à Bia. */
	private static void save(Minecraft mc, String name) {
		byte[] jpeg = lastSent;
		if (jpeg == null) {
			log("nothing sent yet for " + name);
			return;
		}
		try {
			Path dir = mc.gameDirectory.toPath().resolve("screenshots");
			Files.createDirectories(dir);
			Files.write(dir.resolve(name), jpeg);
		} catch (java.io.IOException e) {
			log("couldn't save " + name + ": " + e);
		}
	}

	/** Um quadro "de câmera" da Bia: céu em degradê, chão, uma bola que anda. */
	private static byte[] synthetic(int seq) {
		int w = PhonePayloads.VIDEO_W, h = PhonePayloads.VIDEO_H;
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		Color color = new Color(0xD9644A);
		g.setPaint(new GradientPaint(0, 0, color.brighter(), 0, h, color.darker()));
		g.fillRect(0, 0, w, h);
		g.setColor(new Color(0x2E6B3A));
		g.fillRect(0, h * 3 / 4, w, h / 4);
		g.setColor(new Color(255, 236, 190));
		int x = (seq * 6) % (w + 40) - 20;
		g.fillOval(x, h / 3, 34, 34);
		g.setColor(Color.WHITE);
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
		g.drawString("Bia", 8, 20);
		g.dispose();
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			ImageIO.write(img, "jpg", out);
			return out.toByteArray();
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
