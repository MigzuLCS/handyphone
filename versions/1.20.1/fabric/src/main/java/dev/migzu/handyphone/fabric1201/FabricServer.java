package dev.migzu.handyphone.fabric1201;

import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.server.PhoneService;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;

/**
 * Liga o serviço do celular ({@code common}) aos eventos do servidor Fabric 1.20.1 e aos pacotes (cópia do {@code FabricServer} do 26.3:
 * a ordem e os eventos são os mesmos).
 */
public final class FabricServer {
	private FabricServer() {
	}

	/** Chamado uma vez na inicialização do mod. */
	public static void register() {
		ServerLifecycleEvents.SERVER_STARTED.register(server -> PhoneService.onServerStarted(new FabricPlatform(server)));
		ServerTickEvents.END_SERVER_TICK.register(server -> PhoneService.onServerTick());
		// O salvamento (PhoneService.onAfterSave) vem do MinecraftServerMixin: a Fabric API do 1.20.1 não tem o AFTER_SAVE.
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			PhoneService.onServerStopping();
			FabricPlatform.forgetAll();
		});
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> PhoneService.onJoin(FabricPlatform.cached(handler.player)));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			PhoneService.onDisconnect(handler.player.getUUID());
			FabricPlatform.forget(handler.player.getUUID());
		});
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> PhoneService.onWorldChange(newPlayer.getUUID()));
		ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> PhoneService.onWorldChange(player.getUUID()));
		FabricNet.registerServerReceivers();
	}

	/**
	 * Para os testes de ataque: o mesmo caminho de um pacote vindo da rede, já na thread do servidor (antes era
	 * {@code PhoneService.handlePacket(ServerPlayer, ...)}).
	 */
	public static void handlePacket(ServerPlayer player, PhonePayloads.Payload packet) {
		PhoneService.handlePacket(FabricPlatform.wrap(player), packet);
	}

}
