package dev.migzu.handyphone.net;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Os dois canais do celular (1.8.1, issue #3): {@code handyphone:s2c} (tudo para o cliente) e {@code handyphone:c2s} (tudo para o
 * servidor), no lugar de um canal por tipo de pacote.
 *
 * <p>Por quê: o Paper aceita no máximo 128 canais de plugin por conexão ({@code PluginMessageBridgeImpl.addChannel}), contados no
 * {@code minecraft:register} que o cliente manda. Um canal por tipo eram 45 (Fabric) a 103 (Forge); com um modpack ao lado o jogador era
 * expulso ao entrar ("Invalid custom payload payload!").
 *
 * <p>Quadro: um VarInt {@code id} e os campos do pacote. {@code id} 0 = {@link Hello}; {@code id} k = o tipo na posição k-1 de
 * {@link PhonePayloads#TO_CLIENT} (canal s2c) ou {@link PhonePayloads#TO_SERVER} (canal c2s). <b>A ordem dessas listas virou protocolo:</b>
 * tipo novo vai no fim, nunca no meio. Um {@code id} que este lado não conhece (o outro lado é mais novo) é lido e descartado, sem
 * desconectar.
 *
 * <p>Compatibilidade: os canais antigos continuam registrados nos dois lados. O modo novo só vale quando os dois lados têm os dois canais
 * e trocaram o {@link Hello}: o cliente o manda quando vê o {@code c2s} do servidor, o servidor responde com o dele e só então roda o
 * {@code onJoin}. Antes disso, e com qualquer lado 1.8.0, tudo segue pelos canais antigos.
 */
public final class SharedChannel {
	public static final String TO_CLIENT_PATH = "s2c";
	public static final String TO_SERVER_PATH = "c2s";
	public static final String TO_CLIENT_ID = PacketType.NAMESPACE + ":" + TO_CLIENT_PATH;
	public static final String TO_SERVER_ID = PacketType.NAMESPACE + ":" + TO_SERVER_PATH;
	/** O tipo antigo que marca "servidor HandyPhone até a 1.8.0" (o primeiro de {@code TO_SERVER}). */
	public static final PacketType<?> LEGACY_SERVER_MARK = PhonePayloads.TO_SERVER.get(0);
	/** O tipo antigo que marca "cliente HandyPhone até a 1.8.0" (o {@code sync_v3}, como o Paper sempre usou). */
	public static final PacketType<?> LEGACY_CLIENT_MARK = PhonePayloads.Sync.TYPE;
	/** Teto aceito numa contagem do {@link Hello} (bem acima de qualquer lista real). */
	static final int MAX_COUNT = 4096;

	private static final Map<PacketType<?>, Integer> CLIENT_INDEX = index(PhonePayloads.TO_CLIENT);
	private static final Map<PacketType<?>, Integer> SERVER_INDEX = index(PhonePayloads.TO_SERVER);

	private SharedChannel() {
	}

	private static Map<PacketType<?>, Integer> index(List<PacketType<?>> list) {
		Map<PacketType<?>, Integer> map = new IdentityHashMap<>();
		for (int i = 0; i < list.size(); i++) {
			map.put(list.get(i), i);
		}
		return map;
	}

	/**
	 * Quantos tipos cada lado conhece em cada direção. O cliente manda o dele ao ver o canal {@code c2s} do servidor; o servidor responde
	 * uma vez com o dele.
	 */
	public record Hello(int toClient, int toServer) implements PhonePayloads.Payload {
		public static final PacketType<Hello> TYPE = PacketType.of("hello", Hello::new);

		private Hello(PhoneBuf buf) {
			this(readCount(buf), readCount(buf));
		}

		private static int readCount(PhoneBuf buf) {
			int n = buf.readVarInt();
			if (n < 0 || n > MAX_COUNT) {
				throw new IllegalArgumentException("Bad HandyPhone hello count: " + n);
			}
			return n;
		}

		@Override
		public void write(PhoneBuf buf) {
			buf.writeVarInt(toClient);
			buf.writeVarInt(toServer);
		}

		@Override
		public PacketType<Hello> type() {
			return TYPE;
		}

		/** O outro lado entende este tipo? (Só os tipos das duas listas; o {@link Hello} sempre.) */
		public boolean knows(PacketType<?> type) {
			Integer i = CLIENT_INDEX.get(type);
			if (i != null) {
				return i < toClient;
			}
			i = SERVER_INDEX.get(type);
			if (i != null) {
				return i < toServer;
			}
			return type == TYPE;
		}
	}

	/** O {@link Hello} deste lado (as listas deste jar). */
	public static Hello localHello() {
		return new Hello(PhonePayloads.TO_CLIENT.size(), PhonePayloads.TO_SERVER.size());
	}

	/** O tipo vai para o cliente? */
	public static boolean toClient(PacketType<?> type) {
		return CLIENT_INDEX.containsKey(type);
	}

	/** Escreve um pacote no quadro do canal compartilhado (o {@link Hello} vale nos dois canais). */
	public static void write(PhoneBuf buf, PhonePayloads.Payload payload) {
		PacketType<?> type = payload.type();
		int id;
		if (type == Hello.TYPE) {
			id = 0;
		} else {
			Integer i = CLIENT_INDEX.get(type);
			if (i == null) {
				i = SERVER_INDEX.get(type);
			}
			if (i == null) {
				throw new IllegalArgumentException("Not a HandyPhone packet type: " + type);
			}
			id = i + 1;
		}
		buf.writeVarInt(id);
		payload.write(buf);
	}

	/**
	 * Lê um quadro do canal compartilhado. {@code toClient} = canal {@code s2c}. Devolve {@code null} para um tipo que este lado não
	 * conhece (o resto do quadro é descartado); pacote estragado lança exceção, como nos canais antigos.
	 */
	public static PhonePayloads.Payload read(PhoneBuf buf, boolean toClient) {
		int id = buf.readVarInt();
		if (id == 0) {
			return Hello.TYPE.read(buf);
		}
		List<PacketType<?>> list = toClient ? PhonePayloads.TO_CLIENT : PhonePayloads.TO_SERVER;
		if (id < 0 || id > list.size()) {
			int left = buf.readableBytes();
			if (left > 0) {
				buf.readBytes(new byte[left]);
			}
			return null;
		}
		return list.get(id - 1).read(buf);
	}
}
