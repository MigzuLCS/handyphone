package dev.migzu.handyphone.neoforge.client;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.clip.ClipCapture;
import dev.migzu.handyphone.client.clip.ClipSounds;
import dev.migzu.handyphone.client.ClientNet;
import dev.migzu.handyphone.client.os.PhoneData;
import dev.migzu.handyphone.client.os.PhoneOS;
import dev.migzu.handyphone.client.phone.PhoneController;
import dev.migzu.handyphone.net.PhonePayloads;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * Só no ambiente de desenvolvimento, com {@code -Pshots} ({@code -Dhpdev.shots=dev} ou {@code bia}): o port NeoForge ainda não tem os testes de
 * jogo do Fabric, então estes roteiros mexem no celular e tiram uma captura em cada passo ({@code run/1.21.11-neoforge*}/screenshots/nf_*.png}).
 * {@code dev}: celular na mão, apps, câmera, mapa, rota, terceira pessoa e uma ligação para {@code hpdev.call}. {@code bia}: segura o celular
 * (para o Dev vê-lo de fora), guarda, e atende a ligação que chegar. Nunca roda no jar publicado ({@link FMLEnvironment#isProduction}).
 */
final class DevShots {
	private record Step(int waitTicks, Consumer<Minecraft> action) {
	}

	private static final List<Step> STEPS = new ArrayList<>();
	private static int index = -1;
	private static int countdown;
	private static String role = "";
	/** Bia: ticks desde que a ligação começou a tocar (-1 = nada tocando). */
	private static int ringingTicks = -1;
	private static int activeTicks = -1;

	private DevShots() {
	}

	private static String role() {
		return FMLEnvironment.isProduction() ? "" : System.getProperty("hpdev.shots", "");
	}

	/** Entrou no mundo: começa o roteiro (uns segundos depois, para o mundo carregar). */
	static void start() {
		role = role();
		if (role.isEmpty()) {
			return;
		}
		STEPS.clear();
		if (role.equals("bia")) {
			bia();
		} else if (role.equals("biaact")) {
			biaActivities();
		} else if (role.equals("act")) {
			devActivities();
		} else if (role.equals("cam")) {
			cam();
		} else {
			dev();
		}
		index = 0;
		countdown = STEPS.get(0).waitTicks();
	}

	private static void bia() {
		PhoneController ctrl = PhoneController.INSTANCE;
		step(80, mc -> mc.options.pauseOnLostFocus = false);
		step(5, mc -> ctrl.open(false));
		// Segura o celular por um minuto (o Dev a fotografa de fora), depois guarda e espera a ligação.
		step(1200, mc -> ctrl.putAway());
		step(1, mc -> HandyPhoneCore.LOGGER.info("[hpdev] bia waiting for a call"));
	}

	/** 1.7 ({@code -Pshots=act}): com "O que faço", a Bia passa pela Câmera, Mensagens, Mapa e scroll.in, 15 s em cada (o Dev fotografa). */
	private static void biaActivities() {
		PhoneController ctrl = PhoneController.INSTANCE;
		PhoneOS os = ctrl.os;
		step(80, mc -> {
			mc.options.pauseOnLostFocus = false;
			synchronized (os) {
				os.setOthersView(dev.migzu.handyphone.client.os.PhoneSettings.VIEW_ACTIVITY);
			}
		});
		step(5, mc -> ctrl.open(false));
		for (String app : new String[] {"camera", "messages", "map", "feed", "camera", "messages", "map", "feed", "camera", "messages", "map", "feed"}) {
			step(300, mc -> {
				HandyPhoneCore.LOGGER.info("[hpdev] bia opens {}", app);
				tapApp(os, app);
			});
			step(300, mc -> back(os));
		}
		step(40, mc -> ctrl.putAway());
	}

	/** O Dev atrás e acima da Bia, olhando por cima do ombro dela; uma captura a cada 3 s. */
	private static void devActivities() {
		step(100, mc -> {
			mc.options.pauseOnLostFocus = false;
			mc.player.connection.sendCommand("time set noon");
			mc.player.connection.sendCommand("weather clear");
			mc.player.connection.sendCommand("fill ~-8 ~ ~-8 ~8 ~5 ~8 air");
			mc.player.connection.sendCommand("fill ~-8 ~-1 ~-8 ~8 ~-1 ~8 grass_block");
			mc.player.connection.sendCommand("gamemode creative");
		});
		// A Bia um bloco e meio à frente, de costas para o Dev, um pouco para a esquerda; o Dev sobe meio bloco e olha para baixo.
		step(20, mc -> mc.player.connection.sendCommand("execute at @s rotated ~ 0 positioned ^-0.5 ^ ^1.2 run tp Bia ~ ~ ~ ~ 30"));
		step(10, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.setPos(mc.player.getX(), mc.player.getY() + 0.6, mc.player.getZ());
			mc.player.setXRot(55f);
		});
		for (int i = 0; i < 200; i++) {
			int n = i;
			step(60, mc -> shot(mc, String.format("n11a_%03d", n)));
		}
		step(1, mc -> HandyPhoneCore.LOGGER.info("[hpdev] act done"));
	}

	/** Só a câmera, num mundo local (sem servidor): para conferir o celular e o braço com shader ({@code -Pshots=cam}). */
	private static void cam() {
		PhoneController ctrl = PhoneController.INSTANCE;
		PhoneOS os = ctrl.os;
		step(100, mc -> mc.options.pauseOnLostFocus = false);
		step(5, mc -> ctrl.open(false));
		step(40, mc -> shot(mc, "n11c_01_mao"));
		step(1, mc -> ctrl.toggleExpanded());
		step(20, mc -> tapApp(os, "camera"));
		step(40, mc -> shot(mc, "n11c_02_camera"));
		step(1, mc -> ctrl.toggleExpanded());
		step(30, mc -> shot(mc, "n11c_03_camera_na_mao"));
		step(1, mc -> tap(os, "flip"));
		step(50, mc -> shot(mc, "n11c_04_selfie"));
		step(1, mc -> tap(os, "flip"));
		step(30, mc -> back(os));
		step(30, mc -> shot(mc, "n11c_05_fora_da_camera"));
		step(1, mc -> HandyPhoneCore.LOGGER.info("[hpdev] cam done"));
	}

	private static void dev() {
		PhoneController ctrl = PhoneController.INSTANCE;
		PhoneOS os = ctrl.os;
		String callee = System.getProperty("hpdev.call", "");
		step(100, mc -> {
			mc.options.pauseOnLostFocus = false;
			mc.player.connection.sendCommand("time set noon");
			mc.player.connection.sendCommand("weather clear");
			// Um pedaço de chão limpo (sem mato nem árvore) para as cenas de terceira pessoa.
			mc.player.connection.sendCommand("fill ~-8 ~ ~-8 ~8 ~5 ~8 air");
			mc.player.connection.sendCommand("fill ~-8 ~-1 ~-8 ~8 ~-1 ~8 grass_block");
			mc.player.setXRot(0f);
		});
		// A Bia três blocos à frente, na mesma altura, olhando para o Dev (ela já está com o celular na mão).
		step(20, mc -> mc.player.connection.sendCommand("execute at @s rotated ~ 0 positioned ^ ^ ^3 run tp Bia ~ ~ ~ facing entity @s"));
		step(40, mc -> ctrl.open(false));
		step(40, mc -> shot(mc, "n11_01_bia_com_celular"));
		step(1, mc -> ctrl.toggleExpanded());
		step(20, mc -> tapApp(os, "camera"));
		step(40, mc -> shot(mc, "n11_02_camera_visor"));
		for (int i = 0; i < 3; i++) {
			step(3, mc -> tap(os, "zoom:plus"));
		}
		step(30, mc -> shot(mc, "n11_03_camera_zoom"));
		for (int i = 0; i < 3; i++) {
			step(3, mc -> tap(os, "zoom:minus"));
		}
		step(20, mc -> tap(os, "shutter"));
		step(25, mc -> shot(mc, "n11_04_camera_disparo"));
		step(40, mc -> tap(os, "flip"));
		step(50, mc -> shot(mc, "n11_05_selfie"));
		step(1, mc -> tap(os, "flip"));
		// Frente 4: clipe de vídeo de uns 4 s, com sons do jogo no meio (um perto, à direita; um da interface), e a Bia falando se tiver voz.
		step(30, mc -> tap(os, "mode:video"));
		step(30, mc -> shot(mc, "nf4_01_modo_video"));
		step(1, mc -> tap(os, "shutter"));
		step(20, mc -> mc.player.connection.sendCommand("execute at @s run playsound minecraft:block.note_block.bell master @s ^3 ^ ^"));
		step(20, mc -> shot(mc, "nf4_02_gravando"));
		step(10, mc -> mc.player.connection.sendCommand("playsound minecraft:entity.experience_orb.pickup master @s ~ ~ ~"));
		step(30, mc -> mc.player.connection.sendCommand("execute at @s run playsound minecraft:block.anvil.land master @s ^-3 ^ ^"));
		step(20, mc -> tap(os, "shutter"));
		step(1, mc -> HandyPhoneCore.LOGGER.info("[hpdev] clip stopped: captures={} readback={} us/frame dropRing={} dropPool={} activeSounds={}",
			ClipCapture.INSTANCE.captures, ClipCapture.INSTANCE.readbackNanos / Math.max(1, ClipCapture.INSTANCE.captures) / 1000,
			ClipCapture.INSTANCE.droppedRing, ClipCapture.INSTANCE.droppedPool, ClipSounds.activeCount()));
		step(100, mc -> HandyPhoneCore.LOGGER.info("[hpdev] clip frames={} gallery clips={}", ClipCapture.INSTANCE.lastFrames, dev.migzu.handyphone.client.clip.ClipRules.clips().size()));
		step(1, mc -> tap(os, "mode:photo"));
		step(30, mc -> back(os));
		step(10, mc -> tapApp(os, "gallery"));
		step(40, mc -> shot(mc, "n11_06_galeria"));
		step(1, mc -> {
			long newest = -1;
			for (PhonePayloads.ClipEntry clip : dev.migzu.handyphone.client.clip.ClipRules.clips()) {
				newest = Math.max(newest, clip.id());
			}
			if (newest >= 0) {
				tap(os, "photo:" + newest);
			}
		});
		step(30, mc -> shot(mc, "nf4_03_clipe_tocando"));
		step(40, mc -> shot(mc, "nf4_04_clipe_tocando_2"));
		step(60, mc -> back(os));
		step(1, mc -> back(os));
		step(10, mc -> tapApp(os, "map"));
		step(60, mc -> shot(mc, "n11_07_mapa"));
		// Olhando para o sul (+Z), onde fica o destino: o roteiro vira o Dev 180° mais adiante e o servidor guarda a rotação, então sem isto
		// cada execução começava virada para o lado oposto da anterior e, numa sim, noutra não, o feixe ficava atrás da câmera.
		step(1, mc -> mc.player.setYRot(0f));
		step(1, mc -> {
			synchronized (os) {
				os.startRoute("Teste", mc.level.dimension().identifier().toString(), (int) mc.player.getX() + 4, (int) mc.player.getZ() + 25, "");
			}
		});
		step(1, mc -> back(os));
		step(1, mc -> ctrl.toggleExpanded());
		step(40, mc -> shot(mc, "n11_08_rota_na_mao"));
		step(1, mc -> ctrl.putAway());
		step(40, mc -> shot(mc, "n11_09_rota_hud"));
		step(1, mc -> {
			synchronized (os) {
				os.cancelRoute();
			}
		});
		// Terceira pessoa: o próprio celular visto de fora (usando e com a câmera).
		// De costas para a Bia: a câmera de frente do F5 fica do outro lado, com ela ao fundo.
		step(5, mc -> {
			mc.player.setYRot(mc.player.getYRot() + 180f);
			ctrl.open(false);
		});
		step(30, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		step(30, mc -> shot(mc, "n11_10_f5_usando"));
		step(1, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			ctrl.toggleExpanded();
		});
		step(10, mc -> tapApp(os, "camera"));
		step(20, mc -> {
			ctrl.toggleExpanded();
			mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
		});
		step(30, mc -> shot(mc, "n11_11_f5_camera"));
		step(1, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		step(5, mc -> ctrl.putAway());
		// Ligação para a Bia (ela atende sozinha).
		step(30, mc -> ClientNet.send(new PhonePayloads.CallStart(callee)));
		step(30, mc -> shot(mc, "n11_12_chamando"));
		step(160, mc -> shot(mc, "n11_13_em_ligacao"));
		step(1, mc -> ctrl.open(true));
		step(30, mc -> shot(mc, "n11_14_tela_da_ligacao"));
		step(1, mc -> {
			long id = os.callView().id();
			if (id != 0) {
				ClientNet.send(new PhonePayloads.CallDecline(id));
			}
		});
		step(40, mc -> shot(mc, "n11_15_encerrada"));
		step(1, mc -> ctrl.putAway());
		step(1, mc -> HandyPhoneCore.LOGGER.info("[hpdev] shots done"));
	}

	private static void step(int waitTicks, Consumer<Minecraft> action) {
		STEPS.add(new Step(waitTicks, action));
	}

	/** Fim de cada tick do cliente. */
	static void tick(Minecraft mc) {
		if (mc.player == null || role.isEmpty()) {
			return;
		}
		if (role.equals("bia")) {
			answerCalls(mc);
		}
		if (index < 0 || index >= STEPS.size()) {
			return;
		}
		if (--countdown > 0) {
			return;
		}
		try {
			STEPS.get(index).action().accept(mc);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("[hpdev] step {} failed", index, e);
		}
		index++;
		if (index < STEPS.size()) {
			countdown = STEPS.get(index).waitTicks();
		}
	}

	/** Bia: tira foto do toque e atende depois de uns segundos; tira foto da ligação em andamento. */
	private static void answerCalls(Minecraft mc) {
		PhoneData.CallView view = PhoneController.INSTANCE.os.callView();
		if (view.state() == PhoneData.CALL_INCOMING) {
			ringingTicks++;
			if (ringingTicks == 30) {
				shot(mc, "n11_bia_01_tocando");
			} else if (ringingTicks == 80) {
				ClientNet.send(new PhonePayloads.CallAnswer(view.id()));
			}
		} else {
			ringingTicks = -1;
		}
		if (view.state() == PhoneData.CALL_ACTIVE) {
			activeTicks++;
			if (activeTicks == 40) {
				shot(mc, "n11_bia_02_em_ligacao");
			}
		} else {
			activeTicks = -1;
		}
	}

	private static void tapApp(PhoneOS os, String app) {
		synchronized (os) {
			float[] c = os.iconCenter(app);
			os.pointerDown(c[0], c[1]);
			os.pointerUp(c[0], c[1]);
		}
	}

	private static void tap(PhoneOS os, String key) {
		synchronized (os) {
			float[] c = os.areaCenter(key);
			if (c == null) {
				HandyPhoneCore.LOGGER.warn("[hpdev] no area {}", key);
				return;
			}
			os.pointerDown(c[0], c[1]);
			os.pointerUp(c[0], c[1]);
		}
	}

	private static void back(PhoneOS os) {
		synchronized (os) {
			os.back();
		}
	}

	private static void shot(Minecraft mc, String name) {
		Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), 1, msg -> HandyPhoneCore.LOGGER.info("[hpdev] {}", msg.getString()));
	}
}
