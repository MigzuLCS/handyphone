package dev.migzu.handyphone.server;

import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import java.util.UUID;

/**
 * Um jogador ligado, visto pelo serviço do celular. Nunca guarde uma instância: a plataforma pode trocá-la (respawn);
 * guarde o UUID e peça de novo com {@link PhonePlatform#player}. Os nomes seguem os do jogo ({@code getUUID},
 * {@code getX}...) para o código do serviço continuar o mesmo de antes da separação.
 */
public interface PhonePlayer {
	UUID getUUID();

	/** O nome de jogo (só para logs do servidor; nunca vai para outro jogador). */
	String name();

	/** O celular deste jogador entende este pacote (tem o mod e registrou o canal)? */
	boolean canSend(PacketType<?> type);

	/**
	 * O cliente anunciou o canal novo {@code handyphone:s2c} (1.8.1, {@link dev.migzu.handyphone.net.SharedChannel})? Então ele fala pelos
	 * dois canais: nada vai para ele antes do Hello, e o {@code onJoin} espera o Hello. Plataformas sem os canais novos: {@code false}.
	 */
	default boolean usesSharedChannel() {
		return false;
	}

	/** Envia um pacote (sem conferir {@link #canSend}). */
	void send(PhonePayloads.Payload payload);

	/** Desconecta com um texto traduzível. */
	void disconnect(Msg reason);

	/** O id da dimensão em que está ({@code "minecraft:overworld"}). */
	String dimension();

	double getX();

	double getY();

	double getZ();

	/** As coordenadas do bloco em que está (o {@code blockPosition()} do jogo). */
	int blockX();

	int blockY();

	int blockZ();

	boolean isSpectator();

	/** Tem a permissão de administrador do celular (Fabric: nível 3, como {@code /kick}; Paper: {@code handyphone.admin})? */
	/** O tempo do mundo onde ele está (1.7, app Clima), ou null se a plataforma não sabe ler. Só leitura. */
	default WeatherSnapshot weather() {
		return null;
	}

	default boolean isAdmin() {
		return false;
	}
}
