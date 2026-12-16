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
import dev.migzu.handyphone.neoforge.NeoSharedPayload;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.network.payload.MinecraftRegisterPayload;

/**
 * A cola do cliente com o NeoForge: o celular em si ({@code versions/1.21.11/mc/}, {@link HandyPhoneMc}) não conhece o carregador; aqui ficam a tecla,
 * a camada do HUD, os eventos de tick, entrada e saída, e a rede ({@link ClientPlatform}).
 */
public final class HandyPhoneNeoClient implements ClientPlatform {
	/** O Hello do servidor nesta conexão (canais novos, 1.8.1); só na thread do cliente. */
	private static SharedChannel.Hello serverHello;
	private static boolean helloSent;
	/** Os canais antigos já foram anunciados de volta (servidor não-NeoForge sem os canais novos: Paper 1.8.0). */
	private static boolean legacyRestored;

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
			NeoNet.clientReceiver = payload -> {
				if (payload instanceof SharedChannel.Hello hello) {
					serverHello = hello;
				} else {
					ClientNet.dispatch(payload);
				}
			};
		}));
		gameBus.addListener((ClientTickEvent.Post event) -> {
			sharedChannelTick(Minecraft.getInstance().getConnection());
			HandyPhoneMc.clientTick(Minecraft.getInstance());
			DevShots.tick(Minecraft.getInstance());
		});
		gameBus.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> {
			resetSharedChannel();
			HandyPhoneMc.onJoin();
			DevShots.start();
		});
		gameBus.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
			resetSharedChannel();
			HandyPhoneMc.onDisconnect();
		});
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

	private static void resetSharedChannel() {
		serverHello = null;
		helloSent = false;
		legacyRestored = false;
	}

	/**
	 * Os dois canais (1.8.1, {@code SharedChannel}): manda o Hello quando o servidor tem o {@code c2s} (NeoForge: já negociado ao entrar;
	 * Paper: depois do anúncio dele). Num servidor que não é NeoForge, o {@code CommonPlayChannelsMixin} tirou os canais antigos do anúncio;
	 * se o servidor anunciar os antigos sem o {@code c2s} (Paper 1.8.0), eles voltam aqui, com o {@code sync_v3} por último.
	 */
	private static void sharedChannelTick(ClientPacketListener connection) {
		if (connection == null) {
			return;
		}
		if (!helloSent && connection.hasChannel(NeoNet.SHARED_TO_SERVER)) {
			helloSent = true;
			ClientPacketDistributor.sendToServer(new NeoSharedPayload(SharedChannel.localHello(), false));
		}
		if (!legacyRestored && !helloSent && !connection.getConnectionType().isNeoForge()
			&& connection.hasChannel(NeoNet.type(SharedChannel.LEGACY_SERVER_MARK))) {
			legacyRestored = true;
			Set<Identifier> ids = new LinkedHashSet<>();
			for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
				if (type != SharedChannel.LEGACY_CLIENT_MARK) {
					ids.add(NeoNet.type(type).id());
				}
			}
			ids.add(NeoNet.type(SharedChannel.LEGACY_CLIENT_MARK).id());
			connection.send(new MinecraftRegisterPayload(ids));
		}
	}

	/** O servidor fala pelos canais novos? */
	private static boolean shared(ClientPacketListener connection) {
		return connection.hasChannel(NeoNet.SHARED_TO_SERVER);
	}

	@Override
	public boolean canSend(PacketType<?> type) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null) {
			return false;
		}
		if (shared(connection)) {
			SharedChannel.Hello hello = serverHello;
			return hello != null && hello.knows(type);
		}
		return connection.hasChannel(NeoNet.type(type));
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection != null && shared(connection)) {
			ClientPacketDistributor.sendToServer(new NeoSharedPayload(payload, false));
		} else {
			ClientPacketDistributor.sendToServer(new NeoPayload(payload));
		}
	}
}
