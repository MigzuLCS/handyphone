package dev.migzu.handyphone.client.clip;

import dev.migzu.handyphone.client.os.PhoneData;
import dev.migzu.handyphone.client.phone.PhoneController;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * As vozes nos clipes (1.6 B, decisão do Migzu): o próprio microfone e a voz de quem está por perto, pelo Simple Voice Chat
 * ({@link ClipVoicePlugin}). Fica de fora a voz de uma ligação do HandyPhone (o SVC a entrega como som "estático", que nem é ouvido aqui)
 * e, durante uma ligação, o próprio microfone. Quem fala numa ligação perto de quem grava é ouvido pela proximidade (o SVC não cancela
 * essa voz) e entra como qualquer voz próxima: o que nunca entra é o áudio repassado pela ligação (revisão de segurança da 1.6, texto do
 * {@code _leia_me} e dos changelogs ajustado). Só grava se o servidor deixa ({@code clipVoiceRecording}). O SVC entrega o áudio já
 * decodificado (48 kHz, mono) numa thread dele: aqui só se copia para a lista.
 */
public final class ClipVoice {
	private ClipVoice() {
	}

	/**
	 * Um trecho de voz: quando chegou, as amostras, de quem ({@code speaker}: o canal do SVC, ou nulo para o próprio microfone), onde estava e
	 * o alcance da voz.
	 */
	record Chunk(long nanos, short[] pcm, boolean own, UUID speaker, double x, double y, double z, float distance) {
	}

	/** Teto de trechos guardados numa gravação (20 ms cada, várias pessoas): 15 s com 10 pessoas falando = 7500. */
	private static final int MAX_CHUNKS = 10_000;

	private static volatile List<Chunk> recording;
	/** A posição mais recente de cada jogador visível, atualizada a cada quadro gravado (o SVC só dá o UUID). */
	private static final Map<UUID, double[]> POSITIONS = new ConcurrentHashMap<>();

	static void start() {
		POSITIONS.clear();
		recording = ClipRules.voice() ? new ArrayList<>() : null;
	}

	static List<Chunk> stop() {
		List<Chunk> list = recording;
		recording = null;
		POSITIONS.clear();
		if (list == null) {
			return List.of();
		}
		synchronized (list) {
			return List.copyOf(list);
		}
	}

	static void position(UUID id, double x, double y, double z) {
		if (recording != null) {
			POSITIONS.put(id, new double[] {x, y, z});
		}
	}

	private static void add(Chunk chunk) {
		List<Chunk> list = recording;
		if (list != null) {
			synchronized (list) {
				if (list.size() < MAX_CHUNKS) {
					list.add(chunk);
				}
			}
		}
	}

	private static boolean inCall() {
		PhoneData.CallView call = PhoneController.INSTANCE.os.callView();
		return call != null && call.state() != PhoneData.CALL_NONE && call.state() != PhoneData.CALL_ENDED;
	}

	/** O próprio microfone (thread do SVC). */
	public static void onMicrophone(short[] pcm) {
		if (recording != null && pcm != null && !inCall()) {
			add(new Chunk(System.nanoTime(), pcm.clone(), true, null, 0, 0, 0, 0));
		}
	}

	/** A voz de um jogador por perto (thread do SVC). */
	public static void onEntity(UUID channel, UUID entity, short[] pcm, float distance) {
		double[] at = POSITIONS.get(entity);
		if (recording != null && pcm != null && at != null) {
			add(new Chunk(System.nanoTime(), pcm.clone(), false, channel, at[0], at[1], at[2], distance));
		}
	}

	/** Uma voz num ponto do mundo (thread do SVC). */
	public static void onLocational(UUID channel, double x, double y, double z, short[] pcm, float distance) {
		if (recording != null && pcm != null) {
			add(new Chunk(System.nanoTime(), pcm.clone(), false, channel, x, y, z, distance));
		}
	}
}
