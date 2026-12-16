package dev.migzu.handyphone.paper;

import dev.migzu.handyphone.net.ByteArrayBuf;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import dev.migzu.handyphone.server.Msg;
import dev.migzu.handyphone.server.PhonePlayer;
import dev.migzu.handyphone.server.SharedLinks;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Um {@link Player} do Paper visto pelo serviço do celular. Guarda os canais que o cliente anunciou (o
 * {@code getListeningPluginChannels()} do Bukkit copia um conjunto a cada chamada, e o tick chama {@link #canSend} muito).
 */
final class PaperPlayer implements PhonePlayer {
	final Player handle;
	private final Plugin plugin;
	/** Os canais que o cliente registrou (só a thread do servidor mexe). */
	private final Set<String> channels;

	PaperPlayer(Plugin plugin, Player handle) {
		this.plugin = plugin;
		this.handle = handle;
		this.channels = new HashSet<>(handle.getListeningPluginChannels());
	}

	void channelRegistered(String channel) {
		channels.add(channel);
	}

	void channelUnregistered(String channel) {
		channels.remove(channel);
	}

	@Override
	public UUID getUUID() {
		return handle.getUniqueId();
	}

	@Override
	public String name() {
		return handle.getName();
	}

	@Override
	public boolean canSend(PacketType<?> type) {
		if (usesSharedChannel()) {
			return SharedLinks.knows(handle.getUniqueId(), type);
		}
		return channels.contains(type.id());
	}

	@Override
	public boolean usesSharedChannel() {
		return channels.contains(SharedChannel.TO_CLIENT_ID);
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		ByteArrayBuf buf = new ByteArrayBuf();
		if (usesSharedChannel()) {
			SharedChannel.write(buf, payload);
			handle.sendPluginMessage(plugin, SharedChannel.TO_CLIENT_ID, buf.toByteArray());
		} else if (payload.type() != SharedChannel.Hello.TYPE) {
			payload.write(buf);
			handle.sendPluginMessage(plugin, payload.type().id(), buf.toByteArray());
		}
	}

	@Override
	public void disconnect(Msg reason) {
		handle.kick(PaperText.component(reason));
	}

	@Override
	public String dimension() {
		return handle.getWorld().getKey().toString();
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
		return (int) Math.floor(handle.getX());
	}

	@Override
	public int blockY() {
		return (int) Math.floor(handle.getY());
	}

	@Override
	public int blockZ() {
		return (int) Math.floor(handle.getZ());
	}

	@Override
	public boolean isSpectator() {
		return handle.getGameMode() == GameMode.SPECTATOR;
	}

	/**
	 * O tempo do mundo onde o jogador está, só lido (1.7, app Clima): o celular nunca muda o clima. O Bukkit não diz o que cai do céu de cada
	 * bioma: vai pela temperatura do bloco (a do jogo, com a altura), como o jogo decide neve; acima de 1 são os biomas secos do vanilla (deserto,
	 * savana, badlands, temperatura 2), onde não chove.
	 */
	@Override
	@SuppressWarnings("deprecation")
	public dev.migzu.handyphone.server.WeatherSnapshot weather() {
		org.bukkit.World world = handle.getWorld();
		double temp = handle.getLocation().getBlock().getTemperature();
		int precip = temp > 1.0 ? PhonePayloads.PRECIP_NONE : temp < 0.15 ? PhonePayloads.PRECIP_SNOW : PhonePayloads.PRECIP_RAIN;
		return new dev.migzu.handyphone.server.WeatherSnapshot(world.hasSkyLight() && !world.hasCeiling(),
			!Boolean.FALSE.equals(world.getGameRuleValue(org.bukkit.GameRules.ADVANCE_WEATHER)), world.hasStorm(), world.isThundering(),
			world.getClearWeatherDuration(), world.getWeatherDuration(), world.getThunderDuration(), world.getFullTime(),
			!Boolean.FALSE.equals(world.getGameRuleValue(org.bukkit.GameRules.ADVANCE_TIME)), precip);
	}

	@Override
	public boolean isAdmin() {
		return handle.hasPermission(PaperCommands.PERMISSION);
	}
}
