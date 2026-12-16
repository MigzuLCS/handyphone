package dev.migzu.handyphone.fabric1201;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import dev.migzu.handyphone.server.PhonePlayer;
import dev.migzu.handyphone.server.PhoneService;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * Os pacotes do celular no Fabric 1.20.1, no modelo antigo da Fabric API (um canal por pacote, bytes crus; ainda não há {@code CustomPacketPayload}):
 * o mesmo id de canal ({@code handyphone:<path>}) e os mesmos bytes do Fabric 26.3, do NeoForge, do Forge e do Paper. Todo canal é opcional: quem
 * entra sem o mod entra normalmente (e não ganha número). Como no {@code ForgeNet}, o pacote chega na thread de rede: é lido ali e passado ao
 * {@link PhoneService#receive}, que o põe na fila da thread do servidor; ilegível ou com bytes sobrando desconecta, como o jogo faz no Fabric novo.
 */
public final class FabricNet {
	/** Os dois canais novos (1.8.1, {@link SharedChannel}); os antigos, um por tipo, continuam registrados. */
	public static final ResourceLocation SHARED_TO_CLIENT = new ResourceLocation(PacketType.NAMESPACE, SharedChannel.TO_CLIENT_PATH);
	public static final ResourceLocation SHARED_TO_SERVER = new ResourceLocation(PacketType.NAMESPACE, SharedChannel.TO_SERVER_PATH);

	private FabricNet() {
	}

	/** O id do canal de um pacote (guardado no próprio {@link PacketType} no registro). */
	public static ResourceLocation id(PacketType<?> type) {
		return (ResourceLocation) type.platformHandle();
	}

	/** Guarda o id do canal em cada tipo; chamado nos dois lados na inicialização do mod, antes de qualquer envio. */
	public static void register() {
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			type.setPlatformHandle(new ResourceLocation(PacketType.NAMESPACE, type.path()));
		}
		for (PacketType<?> type : PhonePayloads.TO_SERVER) {
			type.setPlatformHandle(new ResourceLocation(PacketType.NAMESPACE, type.path()));
		}
	}

	/** Os receptores do servidor (na thread de rede): todo pacote do celular vai para {@link PhoneService#receive}. */
	public static void registerServerReceivers() {
		for (PacketType<?> type : PhonePayloads.TO_SERVER) {
			ServerPlayNetworking.registerGlobalReceiver(id(type), (server, player, handler, buf, sender) -> onServer(type, player, buf));
		}
		ServerPlayNetworking.registerGlobalReceiver(SHARED_TO_SERVER, (server, player, handler, buf, sender) -> onServerShared(player, buf));
	}

	private static void onServerShared(ServerPlayer player, FriendlyByteBuf buf) {
		PhonePayloads.Payload payload;
		try {
			payload = readShared(buf, false);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: {} sent an invalid {} packet ({}); disconnecting", player.getGameProfile().getName(), SharedChannel.TO_SERVER_ID, e.getMessage());
			player.getServer().execute(() -> player.connection.disconnect(Component.translatable("multiplayer.disconnect.invalid_packet")));
			return;
		}
		if (payload instanceof SharedChannel.Hello hello) {
			player.getServer().execute(() -> {
				PhonePlayer phone = FabricPlatform.cached(player);
				if (PhoneService.onHello(phone, hello)) {
					PhoneService.onJoin(phone);
				}
			});
		} else if (payload != null) {
			PhoneService.receive(FabricPlatform.wrap(player), payload);
		}
	}

	/** Lê um quadro dos canais novos inteiro ({@code null} = tipo que este jar não conhece); bytes sobrando são erro. */
	public static PhonePayloads.Payload readShared(FriendlyByteBuf buf, boolean toClient) {
		PhonePayloads.Payload payload = SharedChannel.read(new NettyPhoneBuf(buf), toClient);
		if (buf.readableBytes() != 0) {
			throw new IllegalStateException("Packet was larger than I expected, found " + buf.readableBytes() + " bytes extra");
		}
		return payload;
	}

	/** Os bytes de um quadro dos canais novos. */
	public static FriendlyByteBuf writeShared(PhonePayloads.Payload payload) {
		FriendlyByteBuf buf = PacketByteBufs.create();
		SharedChannel.write(new NettyPhoneBuf(buf), payload);
		return buf;
	}

	private static void onServer(PacketType<?> type, ServerPlayer player, FriendlyByteBuf buf) {
		PhonePayloads.Payload payload;
		try {
			payload = read(type, buf);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: {} sent an invalid {} packet ({}); disconnecting", player.getGameProfile().getName(), type.id(), e.getMessage());
			player.getServer().execute(() -> player.connection.disconnect(Component.translatable("multiplayer.disconnect.invalid_packet")));
			return;
		}
		PhoneService.receive(FabricPlatform.wrap(player), payload);
	}

	/** Lê o pacote inteiro; bytes sobrando são erro (o mesmo que o jogo faz com os pacotes dele). */
	public static PhonePayloads.Payload read(PacketType<?> type, FriendlyByteBuf buf) {
		PhonePayloads.Payload payload = type.read(new NettyPhoneBuf(buf));
		if (buf.readableBytes() != 0) {
			throw new IllegalStateException("Packet was larger than I expected, found " + buf.readableBytes() + " bytes extra");
		}
		return payload;
	}

	/** Os bytes de um pacote, prontos para o envio. */
	public static FriendlyByteBuf write(PhonePayloads.Payload payload) {
		FriendlyByteBuf buf = PacketByteBufs.create();
		payload.write(new NettyPhoneBuf(buf));
		return buf;
	}
}
