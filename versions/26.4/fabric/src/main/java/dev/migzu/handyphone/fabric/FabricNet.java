package dev.migzu.handyphone.fabric;

import dev.migzu.handyphone.HandyPhone;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import dev.migzu.handyphone.server.PhonePlayer;
import dev.migzu.handyphone.server.PhoneService;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Registra os pacotes do celular no Fabric: o mesmo id de canal e o codec do {@code common} sobre o buffer do jogo. */
public final class FabricNet {
	/** Os dois canais novos (1.8.1, {@link SharedChannel}); os antigos, um por tipo, continuam registrados. */
	public static final CustomPacketPayload.Type<FabricSharedPayload> SHARED_TO_CLIENT = new CustomPacketPayload.Type<>(HandyPhone.id(SharedChannel.TO_CLIENT_PATH));
	public static final CustomPacketPayload.Type<FabricSharedPayload> SHARED_TO_SERVER = new CustomPacketPayload.Type<>(HandyPhone.id(SharedChannel.TO_SERVER_PATH));

	private FabricNet() {
	}

	/** O tipo Fabric de um pacote (guardado no próprio {@link PacketType} no registro). */
	@SuppressWarnings("unchecked")
	public static CustomPacketPayload.Type<FabricPayload> type(PacketType<?> type) {
		return (CustomPacketPayload.Type<FabricPayload>) type.platformHandle();
	}

	/** Registra todos os pacotes; chamado nos dois lados na inicialização do mod (antes era {@code PhonePayloads.register}). */
	public static void register() {
		PayloadTypeRegistry<RegistryFriendlyByteBuf> toClient = PayloadTypeRegistry.clientboundPlay();
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			toClient.register(bind(type), codec(type));
		}
		PayloadTypeRegistry<RegistryFriendlyByteBuf> toServer = PayloadTypeRegistry.serverboundPlay();
		for (PacketType<?> type : PhonePayloads.TO_SERVER) {
			toServer.register(bind(type), codec(type));
		}
		toClient.register(SHARED_TO_CLIENT, sharedCodec(true));
		toServer.register(SHARED_TO_SERVER, sharedCodec(false));
	}

	/** Os receptores do servidor: todo pacote do celular vai para {@link PhoneService#receive}. */
	public static void registerServerReceivers() {
		for (PacketType<?> type : PhonePayloads.TO_SERVER) {
			ServerPlayNetworking.registerGlobalReceiver(type(type), (packet, ctx) -> PhoneService.receive(FabricPlatform.wrap(ctx.player()), packet.payload()));
		}
		ServerPlayNetworking.registerGlobalReceiver(SHARED_TO_SERVER, (packet, ctx) -> {
			PhonePayloads.Payload payload = packet.payload();
			if (payload instanceof SharedChannel.Hello hello) {
				PhonePlayer player = FabricPlatform.cached(ctx.player());
				if (PhoneService.onHello(player, hello)) {
					PhoneService.onJoin(player);
				}
			} else if (payload != null) {
				PhoneService.receive(FabricPlatform.wrap(ctx.player()), payload);
			}
		});
	}

	private static StreamCodec<RegistryFriendlyByteBuf, FabricSharedPayload> sharedCodec(boolean toClient) {
		return CustomPacketPayload.codec(
			(FabricSharedPayload packet, RegistryFriendlyByteBuf buf) -> SharedChannel.write(new NettyPhoneBuf(buf), packet.payload()),
			buf -> new FabricSharedPayload(SharedChannel.read(new NettyPhoneBuf(buf), toClient), toClient)
		);
	}

	private static CustomPacketPayload.Type<FabricPayload> bind(PacketType<?> type) {
		CustomPacketPayload.Type<FabricPayload> fabric = new CustomPacketPayload.Type<>(HandyPhone.id(type.path()));
		type.setPlatformHandle(fabric);
		return fabric;
	}

	private static StreamCodec<RegistryFriendlyByteBuf, FabricPayload> codec(PacketType<?> type) {
		return CustomPacketPayload.codec(
			(FabricPayload packet, RegistryFriendlyByteBuf buf) -> packet.payload().write(new NettyPhoneBuf(buf)),
			buf -> new FabricPayload(type.read(new NettyPhoneBuf(buf)))
		);
	}
}
