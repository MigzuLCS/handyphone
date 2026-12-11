package dev.migzu.handyphone.paper;

import dev.migzu.handyphone.HandyPhoneCore;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Login de plugins como o AuthMe (1.7.0, achado no servidor da Kuvshinka): em servidor offline, quem entra com o nome de outro jogador só
 * vira ele depois do {@code /login}. Até lá o celular não existe para ele: o {@code onJoin} espera, os pacotes dele são descartados e o
 * servidor o trata como offline (ligação = toque falso, mensagem fica para depois). Sem o AuthMe, todo mundo passa.
 * A API é lida por reflexão: o plugin não depende do AuthMe para compilar nem para subir.
 * <p>
 * <b>Falha fechada:</b> com o AuthMe ligado, qualquer dúvida (API ilegível, {@code getInstance()} nulo, exceção na pergunta) = "não logou".
 * A busca da API se repete a cada pergunta enquanto não der certo (o AuthMe pode terminar de subir depois do primeiro jogador).
 */
final class AuthGate {
	private static final String API_CLASS = "fr.xephi.authme.api.v3.AuthMeApi";
	/** Entre uma tentativa de achar a API e outra, enquanto ela não dá certo (os pacotes do jogador batem aqui o tempo todo). */
	static final long RETRY_NANOS = 2_000_000_000L;

	private static final Gate GATE = new Gate(() -> Hook.resolve(API_CLASS, Player.class), System::nanoTime);

	private AuthGate() {
	}

	/** A pergunta "este jogador já fez login?" já resolvida (a API do AuthMe e o método). */
	static final class Hook {
		private final Object api;
		private final Method method;

		private Hook(Object api, Method method) {
			this.api = api;
			this.method = method;
		}

		/** Acha a API pelo nome da classe; lança se a classe, o método ou a instância não estiverem lá (instância nula inclusive). */
		static Hook resolve(String className, Class<?> playerType) throws ReflectiveOperationException {
			Class<?> type = Class.forName(className);
			Method getInstance = type.getMethod("getInstance");
			if (!Modifier.isStatic(getInstance.getModifiers())) {
				throw new NoSuchMethodException("getInstance is not static");
			}
			Object api = getInstance.invoke(null);
			if (api == null) {
				throw new IllegalStateException("getInstance() returned null (AuthMe not ready yet?)");
			}
			Method method = type.getMethod("isAuthenticated", playerType);
			if (method.getReturnType() != boolean.class && method.getReturnType() != Boolean.class) {
				throw new NoSuchMethodException("isAuthenticated doesn't return a boolean");
			}
			return new Hook(api, method);
		}

		/** Só {@code true} se a API respondeu "sim"; qualquer falha = {@code false}. */
		boolean authenticated(Object player) {
			try {
				return Boolean.TRUE.equals(method.invoke(api, player));
			} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				return false;
			}
		}
	}

	/** Como achar a API (separado para o teste trocar por uma falsa). */
	interface Resolver {
		Hook resolve() throws ReflectiveOperationException;
	}

	/** A decisão, sem o Bukkit: o teste a exercita com um achador falso e um relógio falso. */
	static final class Gate {
		private final Resolver resolver;
		private final java.util.function.LongSupplier nanos;
		private volatile Hook hook;
		private volatile long retryAt;
		private volatile boolean warned;

		Gate(Resolver resolver, java.util.function.LongSupplier nanos) {
			this.resolver = resolver;
			this.nanos = nanos;
		}

		/** {@code authMeEnabled} falso = sem login para esperar (todo mundo passa); ligado, só passa quem a API confirma. */
		boolean ok(boolean authMeEnabled, Object player) {
			if (!authMeEnabled) {
				hook = null;
				warned = false;
				retryAt = 0;
				return true;
			}
			Hook current = hook;
			if (current == null) {
				long now = nanos.getAsLong();
				if (retryAt != 0 && now - retryAt < 0) {
					return false;
				}
				try {
					current = resolver.resolve();
					hook = current;
					warned = false;
					retryAt = 0;
					HandyPhoneCore.LOGGER.info("HandyPhone: AuthMe found; phones wait for the player to log in");
				} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
					retryAt = now + RETRY_NANOS;
					if (!warned) {
						warned = true;
						HandyPhoneCore.LOGGER.warn("HandyPhone: AuthMe is installed but its API couldn't be read; phones stay locked until it can (retrying)", e);
					}
					return false;
				}
			}
			return current.authenticated(player);
		}

		void reset() {
			hook = null;
			warned = false;
			retryAt = 0;
		}
	}

	static boolean ok(Player player) {
		if (player == null) {
			return false;
		}
		return GATE.ok(Bukkit.getPluginManager().isPluginEnabled("AuthMe"), player);
	}

	/** O plugin recarregou (ou o AuthMe entrou depois): procura de novo. */
	static void reset() {
		GATE.reset();
	}
}
