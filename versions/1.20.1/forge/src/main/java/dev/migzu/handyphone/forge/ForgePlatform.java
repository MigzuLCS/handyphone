package dev.migzu.handyphone.forge;

import dev.migzu.handyphone.server.PhonePlatform;
import dev.migzu.handyphone.server.PhonePlayer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

/** O servidor do Minecraft (Forge 1.20.1) visto pelo serviço do celular. Igual ao {@code FabricPlatform}. */
public final class ForgePlatform implements PhonePlatform {
	/** Um embrulho por jogador ligado, trocado quando a instância muda (respawn). Sai do mapa quando o jogador sai. */
	private static final Map<UUID, ForgePlayer> WRAPPERS = new ConcurrentHashMap<>();

	private final MinecraftServer server;

	public ForgePlatform(MinecraftServer server) {
		this.server = server;
	}

	/**
	 * O embrulho de um jogador. Na thread de rede (pacote recebido) só reaproveita o que já existe, sem guardar nada: um pacote atrasado
	 * depois da saída não pode prender a entidade de quem saiu no mapa.
	 */
	public static PhonePlayer wrap(ServerPlayer player) {
		if (player == null) {
			return null;
		}
		ForgePlayer wrapper = WRAPPERS.get(player.getUUID());
		return wrapper != null && wrapper.handle == player ? wrapper : new ForgePlayer(player);
	}

	/** Como {@link #wrap}, guardando o embrulho; só na thread do servidor, para um jogador que está na lista. */
	static PhonePlayer cached(ServerPlayer player) {
		if (player == null) {
			return null;
		}
		ForgePlayer wrapper = WRAPPERS.get(player.getUUID());
		if (wrapper == null || wrapper.handle != player) {
			wrapper = new ForgePlayer(player);
			WRAPPERS.put(player.getUUID(), wrapper);
		}
		return wrapper;
	}

	static void forget(UUID uuid) {
		WRAPPERS.remove(uuid);
	}

	static void forgetAll() {
		WRAPPERS.clear();
	}

	@Override
	public Path worldRoot() {
		return server.getWorldPath(LevelResource.ROOT);
	}

	@Override
	public Path configDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	@Override
	public boolean isModLoaded(String id) {
		return ModList.get().isLoaded(id);
	}

	@Override
	public void execute(Runnable task) {
		server.execute(task);
	}

	@Override
	public boolean isServerThread() {
		return server.isSameThread();
	}

	@Override
	public PhonePlayer player(UUID uuid) {
		return cached(server.getPlayerList().getPlayer(uuid));
	}

	@Override
	public Collection<? extends PhonePlayer> players() {
		List<ServerPlayer> players = server.getPlayerList().getPlayers();
		List<PhonePlayer> out = new ArrayList<>(players.size());
		for (ServerPlayer player : players) {
			out.add(cached(player));
		}
		return out;
	}

	@Override
	public String dimension(String id) {
		ResourceLocation dimension = ResourceLocation.tryParse(id);
		if (dimension == null || server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension)) == null) {
			return null;
		}
		return dimension.toString();
	}
}
