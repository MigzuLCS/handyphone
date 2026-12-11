package dev.migzu.handyphone.neoforge.client;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.ClientNet;
import dev.migzu.handyphone.client.ClientPlatform;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.phone.CallHud;
import dev.migzu.handyphone.client.phone.PhoneHintHud;
import dev.migzu.handyphone.client.phone.RouteHud;
import dev.migzu.handyphone.neoforge.NeoNet;
import dev.migzu.handyphone.neoforge.NeoPayload;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * A cola do cliente com o NeoForge: o celular em si ({@code versions/1.21.11/mc/}, {@link HandyPhoneMc}) não conhece o carregador; aqui ficam a tecla,
 * a camada do HUD, os eventos de tick, entrada e saída, e a rede ({@link ClientPlatform}).
 */
public final class HandyPhoneNeoClient implements ClientPlatform {
	private HandyPhoneNeoClient() {
	}

	public static void init(IEventBus modBus, IEventBus gameBus) {
		HandyPhoneMc.setPlatform(new HandyPhoneNeoClient());
		modBus.addListener((RegisterKeyMappingsEvent event) -> {
			event.registerCategory(HandyPhoneMc.CATEGORY);
			event.register(HandyPhoneMc.EXPAND_KEY);
			event.register(HandyPhoneMc.SOUND_MODE_KEY);
		});
		modBus.addListener((RegisterGuiLayersEvent event) -> {
			event.registerAboveAll(HandyPhoneMc.id("location_hud"), RouteHud::render);
			event.registerAboveAll(HandyPhoneMc.id("call_hud"), CallHud::render);
			event.registerAboveAll(HandyPhoneMc.id("phone_hint"), PhoneHintHud::render);
		});
		// Na thread principal, com o jogo já montado (o PhoneController lê a pasta do jogo e as opções salvas).
		modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
			HandyPhoneMc.init();
			NeoNet.clientReceiver = ClientNet::dispatch;
		}));
		gameBus.addListener((ClientTickEvent.Post event) -> {
			HandyPhoneMc.clientTick(Minecraft.getInstance());
			DevShots.tick(Minecraft.getInstance());
		});
		gameBus.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> {
			HandyPhoneMc.onJoin();
			DevShots.start();
		});
		gameBus.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> HandyPhoneMc.onDisconnect());
		// O feixe da rota vem do RouteBeamMixin (versions/1.21.11/mc): o RenderLevelStageEvent do NeoForge 21.11 não entrega a fila de desenho.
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
		return connection != null && connection.hasChannel(NeoNet.type(type));
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		ClientPacketDistributor.sendToServer(new NeoPayload(payload));
	}
}
