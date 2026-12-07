package dev.migzu.handyphone.neoforge;

import dev.migzu.handyphone.server.PhoneService;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Liga o serviço do celular ({@code common}) aos eventos do servidor NeoForge, na mesma ordem do {@code FabricServer}. O salvamento
 * ({@code onAfterSave}) vem do {@code MinecraftServerMixin}, porque o evento de salvamento do NeoForge não diz se é o {@code /save-all flush}.
 */
final class NeoServer {
	private NeoServer() {
	}

	/** Chamado uma vez na inicialização do mod, com o barramento do jogo. */
	static void register(IEventBus bus) {
		bus.addListener((ServerStartedEvent event) -> PhoneService.onServerStarted(new NeoPlatform(event.getServer())));
		bus.addListener((ServerTickEvent.Post event) -> PhoneService.onServerTick());
		bus.addListener((ServerStoppingEvent event) -> {
			PhoneService.onServerStopping();
			NeoPlatform.forgetAll();
		});
		bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
			if (event.getEntity() instanceof ServerPlayer player) {
				PhoneService.onJoin(NeoPlatform.cached(player));
			}
		});
		bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
			PhoneService.onDisconnect(event.getEntity().getUUID());
			NeoPlatform.forget(event.getEntity().getUUID());
		});
		bus.addListener((PlayerEvent.PlayerRespawnEvent event) -> PhoneService.onWorldChange(event.getEntity().getUUID()));
		bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> PhoneService.onWorldChange(event.getEntity().getUUID()));
	}
}
