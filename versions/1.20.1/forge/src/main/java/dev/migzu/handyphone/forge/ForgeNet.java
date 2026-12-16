package dev.migzu.handyphone.forge;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import dev.migzu.handyphone.server.PhonePlayer;
import dev.migzu.handyphone.server.PhoneService;
import io.netty.buffer.Unpooled;
import java.util.function.Consumer;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.event.EventNetworkChannel;

/**
 * Os pacotes do celular no Forge 1.20.1: um {@link EventNetworkChannel} por pacote, com o mesmo id de canal ({@code handyphone:<path>}) e os
 * mesmos bytes do Fabric (o {@code SimpleChannel} poria um byte de índice na frente). Todos são opcionais: o canal aceita qualquer versão do
 * outro lado, inclusive "ausente", então quem entra sem o mod entra normalmente (e não ganha número, como no Fabric).
 */
public final class ForgeNet {
	/** Versão da rede do Forge. Fica sempre "1": mudança de pacote troca o id do pacote ({@code sync_v3}), como no Fabric. */
	private static final String VERSION = "1";

	/**
	 * Quem recebe os pacotes do servidor no cliente, já na thread do cliente. O {@code HandyPhoneForgeClient} troca isto ao iniciar; no
	 * servidor dedicado fica vazio (e nenhuma classe do cliente é carregada).
	 */
	public static volatile Consumer<PhonePayloads.Payload> clientReceiver = payload -> {
	};

	/** Os dois canais novos (1.8.1, {@link SharedChannel}); os antigos, um por tipo, continuam registrados. */
	public static final ResourceLocation SHARED_TO_CLIENT = new ResourceLocation(PacketType.NAMESPACE, SharedChannel.TO_CLIENT_PATH);
	public static final ResourceLocation SHARED_TO_SERVER = new ResourceLocation(PacketType.NAMESPACE, SharedChannel.TO_SERVER_PATH);
	private static EventNetworkChannel sharedToClient;
	private static EventNetworkChannel sharedToServer;

	private ForgeNet() {
	}

	/** No construtor do mod, nos dois lados (o Forge negocia os canais na entrada, então eles precisam existir antes). */
	static void register() {
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			channel(type).addListener((NetworkEvent event) -> {
				if (event instanceof NetworkEvent.ServerCustomPayloadEvent) {
					onClient(type, event);
				}
			});
		}
		for (PacketType<?> type : PhonePayloads.TO_SERVER) {
			channel(type).addListener((NetworkEvent event) -> {
				if (event instanceof NetworkEvent.ClientCustomPayloadEvent) {
					onServer(type, event);
				}
			});
		}
		sharedToClient = channel(SHARED_TO_CLIENT);
		sharedToClient.addListener((NetworkEvent event) -> {
			if (event instanceof NetworkEvent.ServerCustomPayloadEvent) {
				onClientShared(event);
			}
		});
		sharedToServer = channel(SHARED_TO_SERVER);
		sharedToServer.addListener((NetworkEvent event) -> {
			if (event instanceof NetworkEvent.ClientCustomPayloadEvent) {
				onServerShared(event);
			}
		});
	}

	private static EventNetworkChannel channel(ResourceLocation id) {
		return NetworkRegistry.ChannelBuilder.named(id)
			.networkProtocolVersion(() -> VERSION)
			.clientAcceptedVersions(version -> true)
			.serverAcceptedVersions(version -> true)
			.eventNetworkChannel();
	}

	private static EventNetworkChannel channel(PacketType<?> type) {
		ResourceLocation id = new ResourceLocation(PacketType.NAMESPACE, type.path());
		EventNetworkChannel channel = channel(id);
		type.setPlatformHandle(new Handle(id, channel));
		return channel;
	}

	private static Handle handle(PacketType<?> type) {
		return (Handle) type.platformHandle();
	}

	/** O outro lado da conexão tem o canal deste pacote (o cliente com o mod, ou o servidor com o mod). */
	public static boolean canSend(Connection connection, PacketType<?> type) {
		return handle(type).channel().isRemotePresent(connection);
	}

	/** O outro lado tem os canais novos (o servidor ou o cliente 1.8.1+). */
	public static boolean sharedPresent(Connection connection, boolean toClient) {
		return (toClient ? sharedToClient : sharedToServer).isRemotePresent(connection);
	}

	static ClientboundCustomPayloadPacket toClientShared(PhonePayloads.Payload payload) {
		return new ClientboundCustomPayloadPacket(SHARED_TO_CLIENT, writeShared(payload));
	}

	public static ServerboundCustomPayloadPacket toServerShared(PhonePayloads.Payload payload) {
		return new ServerboundCustomPayloadPacket(SHARED_TO_SERVER, writeShared(payload));
	}

	private static FriendlyByteBuf writeShared(PhonePayloads.Payload payload) {
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		SharedChannel.write(new NettyPhoneBuf(buf), payload);
		return buf;
	}

	/** Um quadro dos canais novos inteiro ({@code null} = tipo que este jar não conhece); bytes sobrando são erro. */
	private static PhonePayloads.Payload readShared(FriendlyByteBuf buf, boolean toClient) {
		PhonePayloads.Payload payload = SharedChannel.read(new NettyPhoneBuf(buf), toClient);
		if (buf.readableBytes() != 0) {
			throw new IllegalStateException("Packet was larger than I expected, found " + buf.readableBytes() + " bytes extra");
		}
		return payload;
	}

	private static void onServerShared(NetworkEvent event) {
		NetworkEvent.Context ctx = event.getSource().get();
		ctx.setPacketHandled(true);
		ServerPlayer player = ctx.getSender();
		if (player == null) {
			return;
		}
		PhonePayloads.Payload payload;
		try {
			payload = readShared(event.getPayload(), false);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: {} sent an invalid {} packet ({}); disconnecting", player.getGameProfile().getName(), SharedChannel.TO_SERVER_ID, e.getMessage());
			ctx.enqueueWork(() -> player.connection.disconnect(Component.translatable("multiplayer.disconnect.invalid_packet")));
			return;
		}
		if (payload instanceof SharedChannel.Hello hello) {
			ctx.enqueueWork(() -> {
				PhonePlayer phone = ForgePlatform.cached(player);
				if (PhoneService.onHello(phone, hello)) {
					PhoneService.onJoin(phone);
				}
			});
		} else if (payload != null) {
			PhoneService.receive(ForgePlatform.wrap(player), payload);
		}
	}

	private static void onClientShared(NetworkEvent event) {
		NetworkEvent.Context ctx = event.getSource().get();
		ctx.setPacketHandled(true);
		PhonePayloads.Payload payload;
		try {
			payload = readShared(event.getPayload(), true);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: the server sent an invalid {} packet ({})", SharedChannel.TO_CLIENT_ID, e.getMessage());
			return;
		}
		if (payload != null) {
			ctx.enqueueWork(() -> clientReceiver.accept(payload));
		}
	}

	static ClientboundCustomPayloadPacket toClient(PhonePayloads.Payload payload) {
		return new ClientboundCustomPayloadPacket(handle(payload.type()).id(), write(payload));
	}

	public static ServerboundCustomPayloadPacket toServer(PhonePayloads.Payload payload) {
		return new ServerboundCustomPayloadPacket(handle(payload.type()).id(), write(payload));
	}

	private static FriendlyByteBuf write(PhonePayloads.Payload payload) {
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		payload.write(new NettyPhoneBuf(buf));
		return buf;
	}

	/**
	 * Chega na thread de rede (o Forge entrega antes de passar para a thread do servidor), como no Paper e no NeoForge: o
	 * {@code PhoneService.receive} põe o pacote na fila da thread do servidor. Pacote ilegível ou com bytes sobrando desconecta, como o jogo
	 * faz no Fabric.
	 */
	private static void onServer(PacketType<?> type, NetworkEvent event) {
		NetworkEvent.Context ctx = event.getSource().get();
		ctx.setPacketHandled(true);
		ServerPlayer player = ctx.getSender();
		if (player == null) {
			return;
		}
		PhonePayloads.Payload payload;
		try {
			payload = read(type, event.getPayload());
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: {} sent an invalid {} packet ({}); disconnecting", player.getGameProfile().getName(), type.id(), e.getMessage());
			ctx.enqueueWork(() -> player.connection.disconnect(Component.translatable("multiplayer.disconnect.invalid_packet")));
			return;
		}
		PhoneService.receive(ForgePlatform.wrap(player), payload);
	}

	/** Chega na thread de rede do cliente: lido ali, entregue na thread do cliente. Pacote ilegível do servidor é descartado. */
	private static void onClient(PacketType<?> type, NetworkEvent event) {
		NetworkEvent.Context ctx = event.getSource().get();
		ctx.setPacketHandled(true);
		PhonePayloads.Payload payload;
		try {
			payload = read(type, event.getPayload());
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: the server sent an invalid {} packet ({})", type.id(), e.getMessage());
			return;
		}
		ctx.enqueueWork(() -> clientReceiver.accept(payload));
	}

	private static PhonePayloads.Payload read(PacketType<?> type, FriendlyByteBuf buf) {
		PhonePayloads.Payload payload = type.read(new NettyPhoneBuf(buf));
		if (buf.readableBytes() != 0) {
			throw new IllegalStateException("Packet was larger than I expected, found " + buf.readableBytes() + " bytes extra");
		}
		return payload;
	}

	/** O que o {@link PacketType} guarda no Forge: o id do canal e o canal. */
	private record Handle(ResourceLocation id, EventNetworkChannel channel) {
	}
}
