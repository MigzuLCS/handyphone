package dev.migzu.handyphone.fabric.client;

import dev.migzu.handyphone.fabric.FabricNet;
import dev.migzu.handyphone.fabric.FabricPayload;
import dev.migzu.handyphone.fabric.FabricSharedPayload;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.client.networking.v1.ServerboundPlayChannelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Os pacotes do celular no lado do cliente Fabric: receber, conferir e enviar pelo tipo do {@code common}.
 *
 * <p><b>Dois canais (1.8.1, {@link SharedChannel}):</b> o cliente registra os canais antigos (um por tipo) e o {@code handyphone:s2c}.
 * Ao entrar (o JOIN do Fabric roda antes de o cliente anunciar os canais), se o servidor não é um HandyPhone 1.8.0 conhecido, os canais
 * antigos saem desta conexão e só o {@code s2c} é anunciado: é o que tira o celular do limite de 128 canais do Paper. Depois:
 * servidor com {@code c2s} = manda o Hello e usa os dois canais; servidor só com os antigos anunciados depois do JOIN =
 * os antigos voltam (o Fabric os anuncia na hora) e tudo segue como na 1.8.0. Servidor 1.8.0 (Fabric ou Paper) é conhecido antes do JOIN (troca de
 * canais na configuração) e fica com os antigos desde o começo.
 */
public final class FabricClientNet {
	private static final Map<PacketType<?>, BiConsumer<PhonePayloads.Payload, ClientPlayNetworking.Context>> HANDLERS = new IdentityHashMap<>();
	/** O Hello do servidor nesta conexão ({@code null} = ainda não, ou servidor 1.8.0). Só na thread do cliente. */
	private static SharedChannel.Hello serverHello;
	private static boolean helloSent;
	/** Os canais antigos foram tirados desta conexão (e ainda não voltaram). */
	private static boolean legacyDropped;

	private FabricClientNet() {
	}

	/** Registra quem trata um pacote vindo do servidor (na thread do jogo, como o {@code ClientPlayNetworking}). */
	@SuppressWarnings("unchecked")
	public static <T extends PhonePayloads.Payload> void receive(PacketType<T> type, BiConsumer<T, ClientPlayNetworking.Context> handler) {
		BiConsumer<PhonePayloads.Payload, ClientPlayNetworking.Context> h = (p, ctx) -> handler.accept((T) p, ctx);
		HANDLERS.put(type, h);
		ClientPlayNetworking.registerGlobalReceiver(FabricNet.type(type), (packet, ctx) -> h.accept(packet.payload(), ctx));
	}

	/** Liga os dois canais; chamado uma vez na inicialização do cliente, depois de registrar os receptores. */
	public static void init() {
		ClientPlayNetworking.registerGlobalReceiver(FabricNet.SHARED_TO_CLIENT, (packet, ctx) -> {
			PhonePayloads.Payload payload = packet.payload();
			if (payload instanceof SharedChannel.Hello hello) {
				serverHello = hello;
			} else if (payload != null) {
				BiConsumer<PhonePayloads.Payload, ClientPlayNetworking.Context> h = HANDLERS.get(payload.type());
				if (h != null) {
					h.accept(payload, ctx);
				}
			}
		});
		ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
			serverHello = null;
			helloSent = false;
			legacyDropped = false;
			if (ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER) || !ClientPlayNetworking.canSend(FabricNet.type(SharedChannel.LEGACY_SERVER_MARK))) {
				// Servidor 1.8.1 (tem o c2s; o Paper e o Fabric anunciam os canais na configuração, antes deste evento) ou ainda sem nenhum canal
				// do celular (sem o mod, ou um servidor que anuncie depois): só o s2c vai no anúncio que o Fabric manda logo depois deste evento.
				// Servidor 1.8.0 (só os antigos) fica com os antigos.
				for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
					ClientPlayNetworking.unregisterReceiver(FabricNet.type(type).id());
				}
				legacyDropped = true;
			}
			trySendHello();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
			serverHello = null;
			helloSent = false;
			legacyDropped = false;
		});
		ServerboundPlayChannelEvents.REGISTER.register((handler, sender, mc, channels) -> {
			if (channels.contains(FabricNet.SHARED_TO_SERVER.id())) {
				trySendHello();
			} else if (legacyDropped && channels.contains(FabricNet.type(SharedChannel.LEGACY_SERVER_MARK).id())
				&& !ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER)) {
				restoreLegacy();
			}
		});
	}

	private static void trySendHello() {
		if (!helloSent && ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER)) {
			helloSent = true;
			ClientPlayNetworking.send(new FabricSharedPayload(SharedChannel.localHello(), false));
		}
	}

	/** Servidor 1.8.0 sem os canais novos (Paper): os antigos voltam, com o {@code sync_v3} por último (o Paper 1.8.0 entra por ele). */
	private static void restoreLegacy() {
		legacyDropped = false;
		List<PacketType<?>> order = new ArrayList<>(PhonePayloads.TO_CLIENT);
		order.remove(SharedChannel.LEGACY_CLIENT_MARK);
		order.add(SharedChannel.LEGACY_CLIENT_MARK);
		for (PacketType<?> type : order) {
			BiConsumer<PhonePayloads.Payload, ClientPlayNetworking.Context> h = HANDLERS.get(type);
			if (h != null) {
				ClientPlayNetworking.registerReceiver(FabricNet.type(type), (packet, ctx) -> h.accept(packet.payload(), ctx));
			}
		}
	}

	/** O servidor fala pelos canais novos (e já respondeu o Hello)? */
	private static boolean shared() {
		return ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER);
	}

	/** O servidor entende este pacote? */
	public static boolean canSend(PacketType<?> type) {
		if (shared()) {
			SharedChannel.Hello hello = serverHello;
			return hello != null && hello.knows(type);
		}
		return ClientPlayNetworking.canSend(FabricNet.type(type));
	}

	public static void send(PhonePayloads.Payload payload) {
		if (shared()) {
			ClientPlayNetworking.send(new FabricSharedPayload(payload, false));
		} else {
			ClientPlayNetworking.send(new FabricPayload(payload));
		}
	}

	/** Para os testes: o estado da conexão, legível. */
	public static String debugState() {
		return "c2s=" + ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER) + ", send=" + ClientPlayNetworking.canSend(FabricNet.type(SharedChannel.LEGACY_SERVER_MARK))
			+ ", hello=" + serverHello + ", helloSent=" + helloSent + ", legacyDropped=" + legacyDropped;
	}

	/** Para os testes: a conexão está nos canais novos, com o Hello respondido? */
	public static boolean usingSharedChannel() {
		return shared() && serverHello != null;
	}

	/** Para os testes: os canais antigos foram tirados desta conexão? */
	public static boolean legacyDropped() {
		return legacyDropped;
	}
}
