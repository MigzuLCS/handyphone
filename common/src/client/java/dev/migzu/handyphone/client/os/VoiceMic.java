package dev.migzu.handyphone.client.os;

/**
 * O microfone das mensagens de voz (1.7). O som vem do Simple Voice Chat do lado do jogo (o evento do microfone, PCM mono 48 kHz em
 * quadros de 20 ms, só enquanto ele transmite: ativação por voz ou a tecla de falar); aqui só se junta. Chamado de duas threads (a do
 * microfone do SVC e a do celular), por isso tudo é sincronizado. Sem o SVC no cliente, nada chega e o botão fica apagado.
 */
public final class VoiceMic {
	/** O que o lado do jogo diz do Simple Voice Chat do cliente. */
	public record Status(boolean present, boolean muted, boolean disabled, boolean pushToTalk) {
	}

	private static final Status NONE = new Status(false, false, false, false);
	private static volatile Status status = NONE;
	/** Onde ler o estado na hora (o SVC do cliente), ou null: vale o {@link #status} fixo. */
	private static volatile java.util.function.Supplier<Status> source;
	/** Gravando, quem estiver perto ouve (Ajustes > Privacidade); senão a voz não sai pela proximidade nem pela ligação. */
	private static volatile boolean publicMode;

	private static final Object LOCK = new Object();
	private static boolean recording;
	private static short[] buffer = new short[0];
	private static int length;
	private static int maxSamples;
	private static long startNanos;
	private static boolean anyAudio;
	/** Nível de cada trecho de 100 ms (0..1), para a onda ao vivo. */
	private static final float[] levels = new float[1200];
	private static int levelCount;
	private static double levelSum;
	private static int levelSamples;

	private VoiceMic() {
	}

	/** O lado do jogo avisa o estado do SVC (a cada tick, barato). */
	public static void setStatus(Status s) {
		source = null;
		status = s == null ? NONE : s;
	}

	/** O lado do jogo dá uma fonte lida na hora (mudo, desligado, tecla de falar mudam a qualquer momento); null = sem SVC. */
	public static void setStatusSource(java.util.function.Supplier<Status> s) {
		source = s;
	}

	public static Status status() {
		java.util.function.Supplier<Status> s = source;
		if (s != null) {
			try {
				Status now = s.get();
				return now == null ? NONE : now;
			} catch (RuntimeException | LinkageError e) {
				return NONE;
			}
		}
		return status;
	}

	static void setPublic(boolean on) {
		publicMode = on;
	}

	/**
	 * Um quadro do microfone (thread do SVC).
	 *
	 * @return true se o quadro deve ser cancelado (gravando em modo privado: ninguém ouve pela proximidade nem pela ligação)
	 */
	public static boolean onMicrophone(short[] pcm) {
		if (pcm == null) {
			return false;
		}
		synchronized (LOCK) {
			if (!recording) {
				return false;
			}
			// A ativação por voz não manda o silêncio: o tempo que passou sem som vira silêncio, para a fala não grudar.
			long expected = (System.nanoTime() - startNanos) * 48 / 1_000_000L - pcm.length;
			if (expected - length > 1920) {
				pad((int) Math.min(expected, maxSamples) - length);
			}
			int n = Math.min(pcm.length, maxSamples - length);
			if (n > 0) {
				ensure(length + n);
				System.arraycopy(pcm, 0, buffer, length, n);
				length += n;
				for (int i = 0; i < n; i++) {
					levelSum += (double) pcm[i] * pcm[i];
				}
				levelSamples += n;
				anyAudio = true;
				flushLevels(false);
			}
			return !publicMode;
		}
	}

	private static void pad(int n) {
		if (n <= 0) {
			return;
		}
		ensure(length + n);
		java.util.Arrays.fill(buffer, length, length + n, (short) 0);
		length += n;
		while (n > 0) {
			int step = Math.min(n, 4800 - levelSamples);
			levelSamples += step;
			n -= step;
			flushLevels(false);
		}
	}

	/** Fecha um trecho de 100 ms da onda ao vivo quando ele enche. */
	private static void flushLevels(boolean all) {
		if (levelSamples >= 4800 || all && levelSamples > 0) {
			double rms = Math.sqrt(levelSum / levelSamples);
			if (levelCount < levels.length) {
				levels[levelCount++] = (float) Math.min(1, Math.sqrt(rms / 8000.0));
			}
			levelSum = 0;
			levelSamples = 0;
		}
	}

	private static void ensure(int size) {
		if (size > buffer.length) {
			buffer = java.util.Arrays.copyOf(buffer, Math.min(maxSamples, Math.max(size, buffer.length * 2)));
		}
	}

	static void start(int maxSeconds) {
		synchronized (LOCK) {
			recording = true;
			maxSamples = Math.max(1, maxSeconds) * 48_000;
			buffer = new short[48_000 * 5];
			length = 0;
			anyAudio = false;
			levelCount = 0;
			levelSum = 0;
			levelSamples = 0;
			startNanos = System.nanoTime();
		}
	}

	/** Para e devolve o som (com o silêncio do fim, até o momento de parar); null se não estava gravando. */
	static short[] stop() {
		synchronized (LOCK) {
			if (!recording) {
				return null;
			}
			recording = false;
			long elapsed = Math.min((System.nanoTime() - startNanos) * 48 / 1_000_000L, maxSamples);
			if (anyAudio && elapsed > length) {
				pad((int) elapsed - length);
			}
			short[] out = java.util.Arrays.copyOf(buffer, length);
			buffer = new short[0];
			length = 0;
			return out;
		}
	}

	static void cancel() {
		synchronized (LOCK) {
			recording = false;
			buffer = new short[0];
			length = 0;
		}
	}

	static boolean recording() {
		synchronized (LOCK) {
			return recording;
		}
	}

	/** Já chegou algum som do microfone nesta gravação? */
	static boolean anyAudio() {
		synchronized (LOCK) {
			return anyAudio;
		}
	}

	/** Os níveis dos últimos {@code n} trechos de 100 ms (0..1), do mais antigo ao mais novo. */
	static float[] recentLevels(int n) {
		synchronized (LOCK) {
			float[] out = new float[n];
			int from = Math.max(0, levelCount - n);
			System.arraycopy(levels, from, out, n - (levelCount - from), levelCount - from);
			return out;
		}
	}

	/** Para os testes: começa sem nada. */
	static void resetForTests() {
		cancel();
		source = null;
		status = NONE;
		publicMode = false;
	}
}
