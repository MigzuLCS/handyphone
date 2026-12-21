package dev.migzu.handyphone.fabric1201.client;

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
import net.fabricmc.loader.api.FabricLoader;

/**
 * Só no ambiente de desenvolvimento, com {@code -Pshots} ({@code -Dhpdev.shots=dev} ou {@code bia}): o port Fabric 1.20.1 ainda não tem os testes de
 * jogo do Fabric (cópia do DevShots do Forge), então estes roteiros mexem no celular e tiram uma captura em cada passo ({@code run/1.20.1-fabric*}/screenshots/fb*.png}).
 * {@code dev}: celular na mão, apps, câmera, mapa, rota, terceira pessoa e uma ligação para {@code hpdev.call}. {@code bia}: segura o celular
 * (para o Dev vê-lo de fora), guarda, e atende a ligação que chegar. Nunca roda no jar publicado (só no ambiente de desenvolvimento do Loom).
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
		return !FabricLoader.getInstance().isDevelopmentEnvironment() ? "" : System.getProperty("hpdev.shots", "");
	}

	/** Entrou no mundo: começa o roteiro (uns segundos depois, para o mundo carregar). */
	static void start() {
		role = role();
		if (role.equals("vc") || role.equals("open")) {
			// Videochamada (1.8): roteiro próprio, num mundo local criado por ele.
			VideoCallShots.start();
			role = "";
			return;
		}
		if (role.isEmpty()) {
			return;
		}
		STEPS.clear();
		if (role.equals("bia")) {
			bia();
		} else if (role.equals("cam")) {
			cam();
		} else if (role.equals("hand")) {
			hand();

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

	/**
	 * Frente 2 ({@code -Pshots=hand}): o celular na mão e expandido, o destaque, os apps sem câmera, os 4 temas, guardado e em terceira pessoa
	 * (o próprio F5 e, se a Bia estiver no servidor com {@code -Pshots} no runClient2, ela segurando o celular).
	 */
	private static void hand() {
		PhoneController ctrl = PhoneController.INSTANCE;
		PhoneOS os = ctrl.os;
		step(100, mc -> {
			mc.options.pauseOnLostFocus = false;
			mc.player.connection.sendCommand("time set noon");
			mc.player.connection.sendCommand("weather clear");
			mc.player.connection.sendCommand("fill ~-8 ~ ~-8 ~8 ~5 ~8 air");
			mc.player.connection.sendCommand("fill ~-8 ~-1 ~-8 ~8 ~-1 ~8 grass_block");
			mc.player.setXRot(0f);
		});
		step(20, mc -> mc.player.connection.sendCommand("execute at @s rotated ~ 0 positioned ^ ^ ^3 run tp Bia ~ ~ ~ facing entity @s"));
		step(40, mc -> shot(mc, "fb2_00_bia_com_celular"));
		step(1, mc -> ctrl.open(false));
		step(40, mc -> shot(mc, "fb2_01_na_mao"));
		step(1, mc -> ctrl.handScroll(-1));
		step(10, mc -> ctrl.handScroll(-1));
		step(30, mc -> shot(mc, "fb2_02_destaque"));
		step(1, mc -> ctrl.toggleExpanded());
		step(40, mc -> shot(mc, "fb2_03_expandido"));
		step(1, mc -> tapApp(os, "messages"));
		step(40, mc -> shot(mc, "fb2_04_mensagens"));
		step(1, mc -> back(os));
		step(20, mc -> tapApp(os, "contacts"));
		step(40, mc -> shot(mc, "fb2_05_contatos"));
		step(1, mc -> back(os));
		step(20, mc -> tapApp(os, "about"));
		step(40, mc -> shot(mc, "fb2_06_sobre"));
		step(1, mc -> back(os));
		step(20, mc -> tapApp(os, "settings"));
		step(40, mc -> shot(mc, "fb2_07_ajustes"));
		step(1, mc -> tap(os, "page:appearance"));
		String[] themes = {"retro", "aero", "modern", "flat"};
		for (int i = 0; i < themes.length; i++) {
			String theme = themes[i];
			String n = String.valueOf(8 + i);
			step(20, mc -> tap(os, "theme:" + theme));
			step(40, mc -> shot(mc, "fb2_" + n + "_tema_" + theme));
		}
		step(1, mc -> back(os));
		step(10, mc -> back(os));
		step(30, mc -> shot(mc, "fb2_12_inicio"));
		step(1, mc -> ctrl.toggleExpanded());
		step(30, mc -> shot(mc, "fb2_13_de_volta_na_mao"));
		step(1, mc -> ctrl.putAway());
		step(40, mc -> shot(mc, "fb2_14_guardado"));
		// Sem girar o jogador antes: o corpo demora a acompanhar a cabeça, e a pose sairia torta na foto. A Bia sai da frente (a câmera do F5
		// fica a uns 4 blocos, atrás dela).
		step(5, mc -> {
			mc.player.connection.sendCommand("execute at @s rotated ~ 0 positioned ^6 ^ ^ run tp Bia ~ ~ ~");
			ctrl.open(false);
		});
		step(30, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		step(40, mc -> shot(mc, "fb2_15_f5_usando"));
		step(1, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		step(5, mc -> ctrl.putAway());
		finish("hand shots done");
	}

	/** Só a câmera, num mundo local (sem servidor): para conferir o celular e o braço com shader ({@code -Pshots=cam}). */
	private static void cam() {
		PhoneController ctrl = PhoneController.INSTANCE;
		PhoneOS os = ctrl.os;
		step(100, mc -> {
			mc.options.pauseOnLostFocus = false;
			// Meio-dia no mundo local (sem depender de o mundo permitir comandos).
			var server = mc.getSingleplayerServer();
			if (server != null) {
				server.execute(() -> server.overworld().setDayTime(6000));
			}
		});
		step(40, mc -> ctrl.open(false));
		step(40, mc -> shot(mc, "fbc_01_mao"));
		step(1, mc -> ctrl.toggleExpanded());
		step(20, mc -> tapApp(os, "camera"));
		step(40, mc -> shot(mc, "fbc_02_camera"));
		step(1, mc -> ctrl.toggleExpanded());
		step(30, mc -> shot(mc, "fbc_03_camera_na_mao"));
		step(1, mc -> tap(os, "flip"));
		step(50, mc -> shot(mc, "fbc_04_selfie"));
		step(1, mc -> tap(os, "flip"));
		step(30, mc -> back(os));
		step(30, mc -> shot(mc, "fbc_05_fora_da_camera"));
		// Foto e clipe na Galeria com shader: a foto sai dentro da imagem da tela; o clipe, numa textura própria atrás do furo do vidro.
		step(1, mc -> ctrl.toggleExpanded());
		step(20, mc -> tapApp(os, "camera"));
		step(30, mc -> tap(os, "shutter"));
		step(60, mc -> tap(os, "mode:video"));
		step(30, mc -> tap(os, "shutter"));
		step(60, mc -> tap(os, "shutter"));
		step(100, mc -> tap(os, "mode:photo"));
		step(20, mc -> back(os));
		step(20, mc -> tapApp(os, "gallery"));
		step(40, mc -> shot(mc, "fbc_06_galeria"));
		step(1, mc -> {
			long newest = -1;
			for (PhoneData.GalleryPhoto p : data(os).gallery) {
				newest = Math.max(newest, p.id());
			}
			tap(os, "photo:" + newest);
		});
		step(40, mc -> shot(mc, "fbc_07_foto"));
		step(20, mc -> back(os));
		step(20, mc -> {
			long newest = -1;
			for (PhonePayloads.ClipEntry clip : dev.migzu.handyphone.client.clip.ClipRules.clips()) {
				newest = Math.max(newest, clip.id());
			}
			tap(os, "photo:" + newest);
		});
		step(30, mc -> shot(mc, "fbc_08_clipe"));
		step(20, mc -> shot(mc, "fbc_09_clipe_2"));
		finish("cam done");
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
		step(40, mc -> shot(mc, "fb3_01_bia_com_celular"));
		step(1, mc -> ctrl.toggleExpanded());
		step(20, mc -> tapApp(os, "camera"));
		step(40, mc -> shot(mc, "fb3_02_camera_visor"));
		for (int i = 0; i < 3; i++) {
			step(3, mc -> tap(os, "zoom:plus"));
		}
		step(30, mc -> shot(mc, "fb3_03_camera_zoom"));
		for (int i = 0; i < 3; i++) {
			step(3, mc -> tap(os, "zoom:minus"));
		}
		step(20, mc -> tap(os, "shutter"));
		step(25, mc -> shot(mc, "fb3_04_camera_disparo"));
		step(40, mc -> tap(os, "flip"));
		step(50, mc -> shot(mc, "fb3_05_selfie"));
		step(1, mc -> tap(os, "flip"));
		// Frente 4: clipe de vídeo de uns 4 s, com sons do jogo no meio (um perto, à direita; um da interface), e a Bia falando se tiver voz.
		step(30, mc -> tap(os, "mode:video"));
		step(30, mc -> shot(mc, "fb4_01_modo_video"));
		step(1, mc -> tap(os, "shutter"));
		step(20, mc -> mc.player.connection.sendCommand("execute at @s run playsound minecraft:block.note_block.bell master @s ^3 ^ ^"));
		step(20, mc -> shot(mc, "fb4_02_gravando"));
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
		step(40, mc -> shot(mc, "fb3_06_galeria"));
		step(1, mc -> {
			long newest = -1;
			for (PhonePayloads.ClipEntry clip : dev.migzu.handyphone.client.clip.ClipRules.clips()) {
				newest = Math.max(newest, clip.id());
			}
			if (newest >= 0) {
				tap(os, "photo:" + newest);
			}
		});
		step(30, mc -> shot(mc, "fb4_03_clipe_tocando"));
		step(40, mc -> shot(mc, "fb4_04_clipe_tocando_2"));
		// Frente 4: o clipe vai para a conversa com a Bia (ela o abre depois da ligação).
		step(1, mc -> {
			long newest = -1;
			for (PhonePayloads.ClipEntry clip : dev.migzu.handyphone.client.clip.ClipRules.clips()) {
				newest = Math.max(newest, clip.id());
			}
			for (PhoneData.Conversation c : data(os).conversations) {
				if (!c.group && c.members.contains(callee) && newest >= 0) {
					ClientNet.send(new PhonePayloads.SendPhoto(c.id, newest));
					HandyPhoneCore.LOGGER.info("[hpdev] clip {} sent to conversation {}", newest, c.id);
				}
			}
		});
		step(60, mc -> back(os));
		step(1, mc -> back(os));
		step(10, mc -> tapApp(os, "map"));
		step(60, mc -> shot(mc, "fb3_07_mapa"));
		step(1, mc -> {
			synchronized (os) {
				os.startRoute("Teste", mc.level.dimension().location().toString(), (int) mc.player.getX() + 4, (int) mc.player.getZ() + 25, "");
			}
		});
		step(1, mc -> back(os));
		step(1, mc -> ctrl.toggleExpanded());
		step(40, mc -> shot(mc, "fb3_08_rota_na_mao"));
		// Guardado e virado para o destino: a seta no HUD e o feixe azul no mundo.
		step(1, mc -> {
			ctrl.putAway();
			mc.player.setYRot((float) Math.toDegrees(Math.atan2(-4.0, 25.0)));
			mc.player.setXRot(-10f);
		});
		step(40, mc -> shot(mc, "fb3_09_rota_hud"));
		step(1, mc -> mc.player.setXRot(0f));
		step(1, mc -> {
			synchronized (os) {
				os.cancelRoute();
			}
		});
		// Terceira pessoa: o próprio celular visto de fora (usando e com a câmera).
		// Sem girar o jogador (o corpo demora a acompanhar a cabeça e a pose sairia torta); a Bia sai da frente da câmera do F5.
		step(5, mc -> {
			mc.player.connection.sendCommand("execute at @s rotated ~ 0 positioned ^6 ^ ^ run tp Bia ~ ~ ~");
			ctrl.open(false);
		});
		step(30, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		step(40, mc -> shot(mc, "fb3_10_f5_usando"));
		step(1, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			ctrl.toggleExpanded();
		});
		step(10, mc -> tapApp(os, "camera"));
		step(20, mc -> {
			ctrl.toggleExpanded();
			mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
		});
		step(30, mc -> shot(mc, "fb3_11_f5_camera"));
		step(1, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		step(5, mc -> ctrl.putAway());
		// Ligação para a Bia (ela atende sozinha).
		step(30, mc -> ClientNet.send(new PhonePayloads.CallStart(callee)));
		step(30, mc -> shot(mc, "fb3_12_chamando"));
		step(160, mc -> shot(mc, "fb3_13_em_ligacao"));
		step(1, mc -> ctrl.open(true));
		step(30, mc -> shot(mc, "fb3_14_tela_da_ligacao"));
		step(1, mc -> {
			long id = os.callView().id();
			if (id != 0) {
				ClientNet.send(new PhonePayloads.CallDecline(id));
			}
		});
		step(40, mc -> shot(mc, "fb3_15_encerrada"));
		step(1, mc -> ctrl.putAway());
		finish("shots done");
	}

	private static void step(int waitTicks, Consumer<Minecraft> action) {
		STEPS.add(new Step(waitTicks, action));
	}

	/** Fim de cada tick do cliente. */
	static void tick(Minecraft mc) {
		if (FabricLoader.getInstance().isDevelopmentEnvironment() && VideoCallShots.wanted()) {
			if (mc.player == null) {
				VideoCallShots.title(mc);
			} else {
				VideoCallShots.tick(mc);
			}
			return;
		}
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
				shot(mc, "fb3_bia_01_tocando");
			} else if (ringingTicks == 80) {
				ClientNet.send(new PhonePayloads.CallAnswer(view.id()));
			}
		} else {
			ringingTicks = -1;
		}
		if (view.state() == PhoneData.CALL_ACTIVE) {
			sawCall = true;
			activeTicks++;
			if (activeTicks == 40) {
				shot(mc, "fb3_bia_02_em_ligacao");
			}
		} else {
			activeTicks = -1;
			if (sawCall && view.state() == PhoneData.CALL_NONE) {
				sawCall = false;
				watchClip();
			}
		}
	}

	private static boolean sawCall;

	/** Bia, frente 4: abre a conversa com o clipe que o Dev mandou e o toca no vidro. */
	private static void watchClip() {
		PhoneController ctrl = PhoneController.INSTANCE;
		PhoneOS os = ctrl.os;
		long[] chat = {-1};
		int[] seq = {-1};
		int first = STEPS.size();
		step(60, mc -> ctrl.open(true));
		step(20, mc -> tapApp(os, "messages"));
		step(30, mc -> {
			for (PhoneData.Conversation c : data(os).conversations) {
				for (PhoneData.Message m : c.messages) {
					if (m.photo() != 0 && dev.migzu.handyphone.client.clip.ClipRules.clips().stream().noneMatch(e -> e.id() == m.photo())) {
						chat[0] = c.id;
						seq[0] = m.seq();
					}
				}
			}
			HandyPhoneCore.LOGGER.info("[hpdev] bia clip message: conversation {} seq {}", chat[0], seq[0]);
			tap(os, "conv:" + chat[0]);
		});
		step(40, mc -> shot(mc, "fb4_bia_01_conversa"));
		step(1, mc -> tap(os, "photo:" + seq[0]));
		step(30, mc -> shot(mc, "fb4_bia_02_clipe_tocando"));
		step(40, mc -> shot(mc, "fb4_bia_03_clipe_tocando_2"));
		step(60, mc -> back(os));
		step(10, mc -> {
			ctrl.putAway();
			HandyPhoneCore.LOGGER.info("[hpdev] bia clip done");
		});
		step(40, Minecraft::stop);
		// Passos somados com o roteiro já no fim: a espera do primeiro precisa ser armada aqui.
		if (index >= first) {
			index = first;
			countdown = STEPS.get(first).waitTicks();
		}
	}

	/**
	 * Fim do roteiro: avisa no log e fecha o jogo (sem isso a janela ficava aberta, o Gradle esperando, e o próximo roteiro abria uma segunda
	 * instância por cima, que travava no mesmo mundo ou entrava no servidor no meio do carregamento da outra).
	 */
	private static void finish(String tag) {
		step(1, mc -> HandyPhoneCore.LOGGER.info("[hpdev] {}", tag));
		step(40, Minecraft::stop);
	}

	/** Os dados do celular (campo do pacote client.os; só o roteiro de desenvolvimento o lê). */
	private static PhoneData data(PhoneOS os) {
		try {
			java.lang.reflect.Field f = PhoneOS.class.getDeclaredField("data");
			f.setAccessible(true);
			return (PhoneData) f.get(os);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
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
		Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), msg -> HandyPhoneCore.LOGGER.info("[hpdev] {}", msg.getString()));
	}
}
