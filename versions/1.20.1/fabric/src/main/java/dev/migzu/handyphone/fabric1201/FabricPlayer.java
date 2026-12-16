package dev.migzu.handyphone.fabric1201;

import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.server.Msg;
import dev.migzu.handyphone.server.PhoneCommands;
import dev.migzu.handyphone.server.PhonePlayer;
import dev.migzu.handyphone.server.SharedLinks;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

/** Um {@link ServerPlayer} visto pelo serviço do celular. Criado uma vez por instância de jogador (ver {@link FabricPlatform#wrap}). */
final class FabricPlayer implements PhonePlayer {
	final ServerPlayer handle;

	FabricPlayer(ServerPlayer handle) {
		this.handle = handle;
	}

	@Override
	public UUID getUUID() {
		return handle.getUUID();
	}

	@Override
	public String name() {
		return handle.getGameProfile().getName();
	}

	@Override
	public boolean canSend(PacketType<?> type) {
		if (usesSharedChannel()) {
			return SharedLinks.knows(handle.getUUID(), type);
		}
		return ServerPlayNetworking.canSend(handle, FabricNet.id(type));
	}

	@Override
	public boolean usesSharedChannel() {
		return ServerPlayNetworking.canSend(handle, FabricNet.SHARED_TO_CLIENT);
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		if (usesSharedChannel()) {
			ServerPlayNetworking.send(handle, FabricNet.SHARED_TO_CLIENT, FabricNet.writeShared(payload));
		} else if (FabricNet.id(payload.type()) != null) {
			ServerPlayNetworking.send(handle, FabricNet.id(payload.type()), FabricNet.write(payload));
		}
	}

	@Override
	public void disconnect(Msg reason) {
		handle.connection.disconnect(FabricText.component(reason));
	}

	@Override
	public String dimension() {
		return handle.level().dimension().location().toString();
	}

	@Override
	public double getX() {
		return handle.getX();
	}

	@Override
	public double getY() {
		return handle.getY();
	}

	@Override
	public double getZ() {
		return handle.getZ();
	}

	@Override
	public int blockX() {
		return handle.blockPosition().getX();
	}

	@Override
	public int blockY() {
		return handle.blockPosition().getY();
	}

	@Override
	public int blockZ() {
		return handle.blockPosition().getZ();
	}

	@Override
	public boolean isSpectator() {
		return handle.isSpectator();
	}

	/** O tempo do mundo onde o jogador está, só lido (1.7, app Clima): o celular nunca muda o clima. */
	@Override
	public dev.migzu.handyphone.server.WeatherSnapshot weather() {
		net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) handle.level();
		net.minecraft.world.level.storage.ServerLevelData data = level.getServer().getWorldData().overworldData();
		net.minecraft.world.level.GameRules rules = level.getGameRules();
		net.minecraft.core.BlockPos pos = handle.blockPosition();
		int precip = level.getBiome(pos).value().getPrecipitationAt(pos).ordinal();
		// O jogo (ServerLevel.advanceWeatherCycle) só tem clima em dimensão com luz do céu: o Nether e o End não têm.
		return new dev.migzu.handyphone.server.WeatherSnapshot(level.dimensionType().hasSkyLight(),
			rules.getBoolean(net.minecraft.world.level.GameRules.RULE_WEATHER_CYCLE), level.getLevelData().isRaining(),
			level.getLevelData().isThundering(), data.getClearWeatherTime(), data.getRainTime(), data.getThunderTime(), level.getDayTime(),
			rules.getBoolean(net.minecraft.world.level.GameRules.RULE_DAYLIGHT), precip);
	}

	@Override
	public boolean isAdmin() {
		return PhoneCommands.isAdmin(handle);
	}
}
