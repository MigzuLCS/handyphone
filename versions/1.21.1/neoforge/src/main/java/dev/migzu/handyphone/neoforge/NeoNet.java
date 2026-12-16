package dev.migzu.handyphone.neoforge;

import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import dev.migzu.handyphone.server.PhonePlayer;
import dev.migzu.handyphone.server.PhoneService;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Registra os pacotes do celular no NeoForge: o mesmo id de canal ({@code handyphone:<path>}) e o mesmo codec do {@code common}
 * (os bytes são os do Fabric). Todos são opcionais: quem entra sem o mod entra normalmente (e não ganha número, como no Fabric).
 */
public final class NeoNet {
	/** Versão da rede do NeoForge. Fica sempre "1": mudança de pacote troca o id do pacote ({@code sync_v3}), como no Fabric. */
	private static final String VERSION = "1";

	/**
	 * Quem recebe os pacotes do servidor no cliente. O {@code HandyPhoneNeoClient} troca isto ao iniciar; no servidor dedicado fica
	 * vazio (e nenhuma classe do cliente é carregada).
	 */
	public static volatile Consumer<PhonePayloads.Payload> clientReceiver = payload -> {
	};

	/** Os dois canais novos (1.8.1, {@link SharedChannel}); os antigos, um por tipo, continuam registrados (todos opcionais). */
	public static final CustomPacketPayload.Type<NeoSharedPayload> SHARED_TO_CLIENT = new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(PacketType.NAMESPACE, SharedChannel.TO_CLIENT_PATH));
	public static final CustomPacketPayload.Type<NeoSharedPayload> SHARED_TO_SERVER = new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(PacketType.NAMESPACE, SharedChannel.TO_SERVER_PATH));

	private NeoNet() {
	}

	/** O tipo NeoForge de um pacote (guardado no próprio {@link PacketType} no registro). */
	@SuppressWarnings("unchecked")
	public static CustomPacketPayload.Type<NeoPayload> type(PacketType<?> type) {
		return (CustomPacketPayload.Type<NeoPayload>) type.platformHandle();
	}

	/** {@code RegisterPayloadHandlersEvent}, no barramento do mod, nos dois lados. */
	static void register(RegisterPayloadHandlersEvent event) {
		PayloadRegistrar toClient = event.registrar(VERSION).optional();
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			toClient.playToClient(bind(type), codec(type), NeoNet::onClient);
		}
		// Na thread de rede, como no Paper: o PhoneService.receive põe o pacote na fila da thread do servidor.
		PayloadRegistrar toServer = event.registrar(VERSION).optional().executesOn(HandlerThread.NETWORK);
		for (PacketType<?> type : PhonePayloads.TO_SERVER) {
			toServer.playToServer(bind(type), codec(type), NeoNet::onServer);
		}
		toClient.playToClient(SHARED_TO_CLIENT, sharedCodec(true), NeoNet::onClientShared);
		toServer.playToServer(SHARED_TO_SERVER, sharedCodec(false), NeoNet::onServerShared);
	}

	private static void onServerShared(NeoSharedPayload packet, IPayloadContext ctx) {
		if (!(ctx.player() instanceof ServerPlayer player) || packet.payload() == null) {
			return;
		}
		if (packet.payload() instanceof SharedChannel.Hello hello) {
			// O Hello e o onJoin na thread do servidor.
			ctx.enqueueWork(() -> {
				PhonePlayer phone = NeoPlatform.cached(player);
				if (PhoneService.onHello(phone, hello)) {
					PhoneService.onJoin(phone);
				}
			});
		} else {
			PhoneService.receive(NeoPlatform.wrap(player), packet.payload());
		}
	}

	private static void onClientShared(NeoSharedPayload packet, IPayloadContext ctx) {
		if (packet.payload() != null) {
			clientReceiver.accept(packet.payload());
		}
	}

	private static StreamCodec<RegistryFriendlyByteBuf, NeoSharedPayload> sharedCodec(boolean toClient) {
		return CustomPacketPayload.codec(
			(NeoSharedPayload packet, RegistryFriendlyByteBuf buf) -> SharedChannel.write(new NettyPhoneBuf(buf), packet.payload()),
			buf -> new NeoSharedPayload(SharedChannel.read(new NettyPhoneBuf(buf), toClient), toClient)
		);
	}

	private static void onServer(NeoPayload packet, IPayloadContext ctx) {
		if (ctx.player() instanceof ServerPlayer player) {
			PhoneService.receive(NeoPlatform.wrap(player), packet.payload());
		}
	}

	private static void onClient(NeoPayload packet, IPayloadContext ctx) {
		clientReceiver.accept(packet.payload());
	}

	private static CustomPacketPayload.Type<NeoPayload> bind(PacketType<?> type) {
		CustomPacketPayload.Type<NeoPayload> neo = new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(PacketType.NAMESPACE, type.path()));
		type.setPlatformHandle(neo);
		return neo;
	}

	private static StreamCodec<RegistryFriendlyByteBuf, NeoPayload> codec(PacketType<?> type) {
		return CustomPacketPayload.codec(
			(NeoPayload packet, RegistryFriendlyByteBuf buf) -> packet.payload().write(new NettyPhoneBuf(buf)),
			buf -> new NeoPayload(type.read(new NettyPhoneBuf(buf)))
		);
	}
}
