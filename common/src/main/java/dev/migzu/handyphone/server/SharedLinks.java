package dev.migzu.handyphone.server;

import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.SharedChannel;
import dev.migzu.handyphone.net.SharedChannel.Hello;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * O lado do servidor dos dois canais ({@link SharedChannel}, 1.8.1): o {@link Hello} de cada jogador que fala por eles. Um jogador cujo
 * cliente anunciou {@code handyphone:s2c} ({@link PhonePlayer#usesSharedChannel}) só recebe algo depois do Hello, e o {@code onJoin} dele
 * espera o Hello (ver {@link PhoneService#onJoin}). Quem anuncia só os canais antigos segue como na 1.8.0.
 *
 * <p>Thread-safe: o Hello pode chegar na thread de rede (NeoForge, Forge); o resto lê de qualquer thread.
 */
public final class SharedLinks {
	private static final Map<UUID, Hello> HELLOS = new ConcurrentHashMap<>();
	/** Quem já passou pelo {@code onJoin} pelo canal novo nesta conexão (para o JOIN do jogo e o Hello não o rodarem duas vezes). */
	private static final Set<UUID> JOINED = ConcurrentHashMap.newKeySet();

	private SharedLinks() {
	}

	/**
	 * Guarda o Hello do cliente. Devolve {@code true} só no primeiro da conexão; então quem chama responde com
	 * {@link SharedChannel#localHello()} e roda o {@code onJoin}. Hellos repetidos só atualizam as contagens (sem resposta: nada de eco).
	 */
	public static boolean accept(UUID player, Hello hello) {
		return HELLOS.put(player, hello) == null;
	}

	/** O Hello do cliente, ou {@code null} se ainda não chegou. */
	public static Hello hello(UUID player) {
		return HELLOS.get(player);
	}

	/** O cliente (que fala pelos canais novos) entende este tipo? */
	public static boolean knows(UUID player, PacketType<?> type) {
		Hello hello = HELLOS.get(player);
		return hello != null && hello.knows(type);
	}

	/** Marca o {@code onJoin} pelo canal novo; {@code false} se já tinha rodado nesta conexão. */
	static boolean markJoined(UUID player) {
		return JOINED.add(player);
	}

	/** O jogador saiu: esquece o Hello. */
	public static void forget(UUID player) {
		HELLOS.remove(player);
		JOINED.remove(player);
	}

	/** O servidor parou. */
	public static void forgetAll() {
		HELLOS.clear();
		JOINED.clear();
	}
}
