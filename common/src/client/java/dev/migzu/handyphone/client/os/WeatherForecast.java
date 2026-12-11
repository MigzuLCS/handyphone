package dev.migzu.handyphone.client.os;

import java.util.SplittableRandom;

/**
 * A previsão do app Clima (1.7), calculada no celular a partir dos relógios do clima do jogo (o servidor só os lê, nunca muda o clima).
 *
 * <p>O jogo sorteia cada período na hora em que o anterior acaba (Minecraft, {@code ServerLevel.advanceWeatherCycle}): tempo seco de 12.000 a
 * 180.000 tiques, chuva de 12.000 a 24.000, sem trovoada de 12.000 a 180.000 e trovoada de 3.600 a 15.600 (sorteios uniformes; a trovoada tem
 * relógio próprio e só aparece quando coincide com a chuva). Então só a próxima mudança é certa; o resto é chance. Aqui o futuro é simulado
 * {@link #RUNS} vezes com essas mesmas regras, tique a tique em saltos, e a chance de cada momento é a fração das simulações em que chove
 * (ou troveja) nele. A semente é fixa: o mesmo retrato dá sempre a mesma previsão (nada pisca na tela).
 */
public final class WeatherForecast {
	public static final int RAIN_DELAY_MIN = 12_000, RAIN_DELAY_MAX = 180_000, RAIN_DURATION_MIN = 12_000, RAIN_DURATION_MAX = 24_000;
	public static final int THUNDER_DELAY_MIN = 12_000, THUNDER_DELAY_MAX = 180_000, THUNDER_DURATION_MIN = 3_600, THUNDER_DURATION_MAX = 15_600;
	/** Um dia do Minecraft em tiques; uma hora do Minecraft = 1000 tiques; um minuto real = 1200 tiques. */
	public static final int DAY = 24_000, HOUR = 1_000, REAL_MINUTE = 1_200;
	/** Quantos futuros são simulados. */
	static final int RUNS = 600;
	/** Até onde a previsão vai: 5 dias do jogo (100 minutos reais). */
	public static final int HORIZON = 5 * DAY;
	/** Tamanho de cada fatia da previsão (meia hora do jogo). */
	public static final int STEP = 500;

	/** Os relógios lidos do jogo. */
	public record State(boolean raining, boolean thundering, int clearTime, int rainTime, int thunderTime) {
	}

	/**
	 * O resultado: chance de chuva e de tempestade em cada fatia de {@link #STEP} tiques a partir de agora, e a próxima mudança (certa) do que se
	 * vê no céu: em quantos tiques e para o quê (-1 se não muda dentro do horizonte ou não dá para saber).
	 */
	public record Result(float[] rain, float[] storm, int nextChangeIn, int nextKind) {
		/** Chance de chuva {@code ticks} à frente (0 = agora). */
		public float rainAt(int ticks) {
			return at(rain, ticks);
		}

		public float stormAt(int ticks) {
			return at(storm, ticks);
		}

		/** A maior chance de chuva (ou tempestade) entre {@code from} e {@code to} tiques à frente. */
		public float maxRain(int from, int to) {
			return max(rain, from, to);
		}

		public float maxStorm(int from, int to) {
			return max(storm, from, to);
		}

		private static float at(float[] a, int ticks) {
			int i = Math.max(0, Math.min(a.length - 1, ticks / STEP));
			return a[i];
		}

		private static float max(float[] a, int from, int to) {
			float m = 0;
			for (int i = Math.max(0, from / STEP); i < a.length && i * STEP < to; i++) {
				m = Math.max(m, a[i]);
			}
			return m;
		}
	}

	/** O que o céu fica na próxima mudança. */
	public static final int KIND_CLEAR = 0, KIND_RAIN = 1, KIND_STORM = 2;

	private WeatherForecast() {
	}

	/** Um sorteio uniforme como o {@code UniformInt} do jogo (os dois extremos incluídos). */
	private static int uniform(SplittableRandom r, int min, int max) {
		return min + r.nextInt(max - min + 1);
	}

	/**
	 * Os instantes (em tiques a partir de agora) em que um relógio do clima troca de estado, até o horizonte. {@code on} e {@code timer} são o
	 * estado e o relógio quando ele volta a contar, {@code start} tiques à frente. Segue o jogo: relógio em 0 sorteia no tique seguinte (o
	 * período começa a contar dali), e a troca acontece quando ele chega a 0.
	 */
	private static int toggles(int[] out, SplittableRandom r, boolean on, int timer, long start, int onMin, int onMax, int offMin, int offMax) {
		int n = 0;
		long t = start;
		while (n < out.length) {
			if (timer <= 0) {
				t += 1;
				timer = on ? uniform(r, onMin, onMax) : uniform(r, offMin, offMax);
			}
			t += timer;
			timer = 0;
			if (t >= HORIZON) {
				break;
			}
			out[n++] = (int) t;
			on = !on;
		}
		return n;
	}

	/** Calcula a previsão (uns milissegundos; nunca na thread do jogo nem com a trava do celular). */
	public static Result compute(State s, long seed) {
		int slices = HORIZON / STEP;
		int[] rainCount = new int[slices], stormCount = new int[slices];
		SplittableRandom random = new SplittableRandom(seed);
		// Com o "tempo limpo" forçado, os dois ficam desligados até ele acabar; aí os relógios valem 1 (a chuva e a trovoada viram no tique
		// seguinte, como no jogo).
		boolean clearPhase = s.clearTime() > 0;
		long start = clearPhase ? s.clearTime() : 0;
		boolean rain0 = !clearPhase && s.raining(), thunder0 = !clearPhase && s.thundering();
		int rainTimer = clearPhase ? 1 : s.rainTime(), thunderTimer = clearPhase ? 1 : s.thunderTime();
		int[] rainT = new int[64], thunderT = new int[64];
		int firstChange = Integer.MAX_VALUE, firstKind = -1;
		boolean timeSure = true, kindSure = true, anyClear = false;
		for (int run = 0; run < RUNS; run++) {
			SplittableRandom r = random.split();
			int nr = toggles(rainT, r, rain0, rainTimer, start, RAIN_DURATION_MIN, RAIN_DURATION_MAX, RAIN_DELAY_MIN, RAIN_DELAY_MAX);
			int nt = toggles(thunderT, r, thunder0, thunderTimer, start, THUNDER_DURATION_MIN, THUNDER_DURATION_MAX, THUNDER_DELAY_MIN,
				THUNDER_DELAY_MAX);
			// Percorre as fatias acompanhando os dois estados.
			boolean rain = rain0, thunder = thunder0;
			int ir = 0, it = 0;
			boolean visibleNow = rain0, stormNow = rain0 && thunder0;
			int change = -1, kind = -1;
			for (int i = 0; i < slices; i++) {
				int t = i * STEP;
				while (ir < nr && rainT[ir] <= t) {
					rain = !rain;
					ir++;
				}
				while (it < nt && thunderT[it] <= t) {
					thunder = !thunder;
					it++;
				}
				boolean storm = rain && thunder;
				if (rain) {
					rainCount[i]++;
				}
				if (storm) {
					stormCount[i]++;
				}
			}
			// A primeira mudança do que se vê (chuva começa/para, tempestade começa/para), no tique exato.
			rain = rain0;
			thunder = thunder0;
			ir = 0;
			it = 0;
			while (ir < nr || it < nt) {
				int next = Math.min(ir < nr ? rainT[ir] : Integer.MAX_VALUE, it < nt ? thunderT[it] : Integer.MAX_VALUE);
				while (ir < nr && rainT[ir] == next) {
					rain = !rain;
					ir++;
				}
				while (it < nt && thunderT[it] == next) {
					thunder = !thunder;
					it++;
				}
				if (rain != visibleNow || (rain && thunder) != stormNow) {
					change = next;
					kind = !rain ? KIND_CLEAR : thunder ? KIND_STORM : KIND_RAIN;
					break;
				}
			}
			anyClear |= kind == KIND_CLEAR;
			if (run == 0) {
				firstChange = change;
				firstKind = kind;
			} else {
				timeSure &= change == firstChange;
				kindSure &= kind == firstKind;
			}
		}
		float[] rainP = new float[slices], stormP = new float[slices];
		for (int i = 0; i < slices; i++) {
			rainP[i] = rainCount[i] / (float) RUNS;
			stormP[i] = stormCount[i] / (float) RUNS;
		}
		// A hora da mudança é certa quando vem de um relógio já sorteado; se só a trovoada é incerta (chuva ou tempestade?), fica "chuva" e
		// a tela mostra a chance de tempestade naquele momento.
		int kind = !timeSure ? -1 : kindSure ? firstKind : anyClear ? -1 : KIND_RAIN;
		return new Result(rainP, stormP, timeSure && kind >= 0 ? firstChange : -1, kind);
	}
}
