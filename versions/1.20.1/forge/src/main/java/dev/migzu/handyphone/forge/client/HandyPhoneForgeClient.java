package dev.migzu.handyphone.forge.client;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.ClientNet;
import dev.migzu.handyphone.client.ClientPlatform;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.phone.CallHud;
import dev.migzu.handyphone.client.phone.PhoneHintHud;
import dev.migzu.handyphone.client.phone.RouteBeam;
import dev.migzu.handyphone.client.phone.RouteHud;
import dev.migzu.handyphone.forge.ForgeNet;
import dev.migzu.handyphone.net.SharedChannel;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * A cola do cliente com o Forge 1.20.1: o celular em si ({@code versions/1.20.1/mc/}, {@link HandyPhoneMc}) não conhece o carregador; aqui ficam a tecla,
 * as camadas do HUD, os eventos de tick, entrada e saída, e a rede ({@link ClientPlatform}). Igual ao {@code HandyPhoneNeoClient}.
 */
public final class HandyPhoneForgeClient implements ClientPlatform {
	/** O Hello do servidor nesta conexão (canais novos, 1.8.1). */
	private static volatile SharedChannel.Hello serverHello;
	private static boolean helloSent;

	private HandyPhoneForgeClient() {
	}

	public static void init(IEventBus modBus, IEventBus gameBus) {
		// No construtor do mod: o jogo pode desenhar um quadro antes do setup terminar.
		HandyPhoneMc.setPlatform(new HandyPhoneForgeClient());
		modBus.addListener((RegisterKeyMappingsEvent event) -> {
			event.register(HandyPhoneMc.EXPAND_KEY);
			event.register(HandyPhoneMc.SOUND_MODE_KEY);
		});
		modBus.addListener((RegisterGuiOverlaysEvent event) -> {
			event.registerAboveAll("location_hud", (gui, graphics, partialTick, width, height) -> RouteHud.render(graphics, partialTick));
			event.registerAboveAll("call_hud", (gui, graphics, partialTick, width, height) -> CallHud.render(graphics, partialTick));
			event.registerAboveAll("phone_hint", (gui, graphics, partialTick, width, height) -> PhoneHintHud.render(graphics, partialTick));
		});
		// Na thread principal, com o jogo já montado (o PhoneController lê a pasta do jogo e as opções salvas).
		modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
			HandyPhoneMc.init();
			ForgeNet.clientReceiver = payload -> {
				if (payload instanceof SharedChannel.Hello hello) {
					serverHello = hello;
				} else {
					ClientNet.dispatch(payload);
				}
			};
		}));
		gameBus.addListener((TickEvent.ClientTickEvent event) -> {
			if (event.phase == TickEvent.Phase.END) {
				sendHelloIfReady();
				HandyPhoneMc.clientTick(Minecraft.getInstance());
				DevShots.tick(Minecraft.getInstance());
			}
		});
		gameBus.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> {
			serverHello = null;
			helloSent = false;
			sendHelloIfReady();
			HandyPhoneMc.onJoin();
			DevShots.start();
		});
		gameBus.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
			serverHello = null;
			helloSent = false;
			HandyPhoneMc.onDisconnect();
		});
		// O feixe da rota, com os sinalizadores (depois das entidades de bloco), nas coordenadas relativas à câmera.
		gameBus.addListener((RenderLevelStageEvent event) -> {
			if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
				MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
				RouteBeam.render(event.getPoseStack(), buffers, event.getCamera().getPosition(), event.getPartialTick());
				buffers.endBatch();
			}
		});
	}

	@Override
	public Path configDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	@Override
	public String modVersion() {
		return ModList.get().getModContainerById(HandyPhoneCore.MOD_ID).map(m -> m.getModInfo().getVersion().toString()).orElse("");
	}

	@Override
	public boolean canSend(PacketType<?> type) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null) {
			return false;
		}
		if (ForgeNet.sharedPresent(connection.getConnection(), false)) {
			SharedChannel.Hello hello = serverHello;
			return hello != null && hello.knows(type);
		}
		return ForgeNet.canSend(connection.getConnection(), type);
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null) {
			return;
		}
		if (ForgeNet.sharedPresent(connection.getConnection(), false)) {
			connection.send(ForgeNet.toServerShared(payload));
		} else {
			connection.send(ForgeNet.toServer(payload));
		}
	}

	/** Os dois canais (1.8.1): o Hello vai uma vez por conexão, quando o servidor tem o c2s. No 1.20.1 não há Paper: os canais antigos seguem anunciados. */
	private static void sendHelloIfReady() {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection != null && !helloSent && ForgeNet.sharedPresent(connection.getConnection(), false)) {
			helloSent = true;
			connection.send(ForgeNet.toServerShared(SharedChannel.localHello()));
		}
	}
}
