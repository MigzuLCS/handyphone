package dev.migzu.handyphone.forge;

import dev.migzu.handyphone.server.PhoneService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Liga o serviço do celular ({@code common}) aos eventos do servidor Forge, na mesma ordem do {@code FabricServer} e do {@code NeoServer}. O
 * salvamento ({@code onAfterSave}) vem do {@code MinecraftServerMixin}, porque o evento de salvamento do Forge não diz se é o
 * {@code /save-all flush}.
 */
final class ForgeServer {
	private ForgeServer() {
	}

	/** Chamado uma vez na inicialização do mod, com o barramento do jogo. */
	static void register(IEventBus bus) {
		bus.addListener((ServerStartedEvent event) -> PhoneService.onServerStarted(new ForgePlatform(event.getServer())));
		bus.addListener((TickEvent.ServerTickEvent event) -> {
			if (event.phase == TickEvent.Phase.END) {
				PhoneService.onServerTick();
			}
		});
		bus.addListener((ServerStoppingEvent event) -> {
			PhoneService.onServerStopping();
			ForgePlatform.forgetAll();
		});
		bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
			if (event.getEntity() instanceof ServerPlayer player) {
				PhoneService.onJoin(ForgePlatform.cached(player));
			}
		});
		bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
			PhoneService.onDisconnect(event.getEntity().getUUID());
			ForgePlatform.forget(event.getEntity().getUUID());
		});
		bus.addListener((PlayerEvent.PlayerRespawnEvent event) -> PhoneService.onWorldChange(event.getEntity().getUUID()));
		bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> PhoneService.onWorldChange(event.getEntity().getUUID()));
	}
}
