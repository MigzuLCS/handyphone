package dev.migzu.handyphone.client;

import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Os pacotes do celular no lado do cliente, sem nada do carregador: quem trata cada tipo vindo do servidor e o envio pelo
 * {@link ClientPlatform}. O carregador entrega cada pacote recebido a {@link #dispatch}, na thread do jogo.
 */
public final class ClientNet {
	private static final Map<PacketType<?>, Consumer<PhonePayloads.Payload>> HANDLERS = new HashMap<>();

	private ClientNet() {
	}

	/** Registra quem trata um pacote vindo do servidor (chamado na thread do jogo). */
	@SuppressWarnings("unchecked")
	public static <T extends PhonePayloads.Payload> void receive(PacketType<T> type, Consumer<T> handler) {
		HANDLERS.put(type, payload -> handler.accept((T) payload));
	}

	/** Um pacote chegou do servidor (na thread do jogo). */
	public static void dispatch(PhonePayloads.Payload payload) {
		Consumer<PhonePayloads.Payload> handler = HANDLERS.get(payload.type());
		if (handler != null) {
			handler.accept(payload);
		}
	}

	/** O servidor entende este pacote? */
	public static boolean canSend(PacketType<?> type) {
		return HandyPhoneMc.platform().canSend(type);
	}

	public static void send(PhonePayloads.Payload payload) {
		HandyPhoneMc.platform().send(payload);
	}
}
