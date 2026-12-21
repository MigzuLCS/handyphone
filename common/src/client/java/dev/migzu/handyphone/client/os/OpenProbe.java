package dev.migzu.handyphone.client.os;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Medição da puxada do celular (1.8.2, item 1 do plano: "travada ao abrir o celular"). Desligada por padrão; liga com
 * {@code -Dhpdev.openprobe=true} ou {@link #enable()} (roteiros de teste). Depois de cada puxada, por 4 s: o intervalo entre quadros e o
 * tempo de cada trecho medido ({@link #begin}/{@link #end}), com um resumo no log. Custo desligado: uma leitura de campo.
 */
public final class OpenProbe {
	private static final Logger LOG = LoggerFactory.getLogger("HandyPhone");
	private static volatile boolean on = Boolean.getBoolean("hpdev.openprobe");
	private static final long WINDOW = 4_000_000_000L;

	private static int opens;
	private static long openNanos, lastFrame;
	private static boolean active;
	private static final double[] before = new double[120];
	private static int beforeCount;
	private static final List<double[]> frames = new ArrayList<>();
	private static final List<String> events = new ArrayList<>();
	private static final Map<String, double[]> totals = new LinkedHashMap<>();

	private OpenProbe() {
	}

	public static void enable() {
		on = true;
	}

	public static boolean on() {
		return on;
	}

	/** O celular foi puxado (thread do cliente). */
	public static synchronized void opened() {
		if (!on) {
			return;
		}
		opens++;
		openNanos = System.nanoTime();
		active = true;
		frames.clear();
		events.clear();
		totals.clear();
	}

	/** Começo de um quadro (thread de render). */
	public static synchronized void frame() {
		if (!on) {
			return;
		}
		long now = System.nanoTime();
		if (lastFrame != 0) {
			double ms = (now - lastFrame) / 1e6;
			if (active) {
				frames.add(new double[] {(now - openNanos) / 1e6, ms});
			} else {
				before[beforeCount++ % before.length] = ms;
			}
		}
		lastFrame = now;
		if (active && now - openNanos > WINDOW) {
			active = false;
			report();
		}
	}

	public static long begin() {
		return on ? System.nanoTime() : 0;
	}

	/** Fim de um trecho começado em {@link #begin} (qualquer thread). */
	public static void end(String name, long t0) {
		if (t0 == 0) {
			return;
		}
		long now = System.nanoTime();
		synchronized (OpenProbe.class) {
			if (!active) {
				return;
			}
			double ms = (now - t0) / 1e6;
			double[] t = totals.computeIfAbsent(name, k -> new double[3]);
			t[0] += ms;
			t[1] = Math.max(t[1], ms);
			t[2]++;
			if (ms >= 10) {
				events.add(String.format("%s %.1f ms (at +%.0f ms, %s)", name, ms, (t0 - openNanos) / 1e6, Thread.currentThread().getName()));
			}
		}
	}

	private static void report() {
		int n = Math.min(beforeCount, before.length);
		double[] b = java.util.Arrays.copyOf(before, n);
		java.util.Arrays.sort(b);
		double median = n == 0 ? 0 : b[n / 2];
		double worst = 0, sum = 0;
		int slow = 0;
		StringBuilder top = new StringBuilder();
		List<double[]> sorted = new ArrayList<>(frames);
		sorted.sort((x, y) -> Double.compare(y[1], x[1]));
		for (double[] f : frames) {
			worst = Math.max(worst, f[1]);
			sum += f[1];
			if (f[1] > Math.max(33, median * 3)) {
				slow++;
			}
		}
		for (int i = 0; i < Math.min(6, sorted.size()); i++) {
			top.append(String.format(" %.1f@+%.0f", sorted.get(i)[1], sorted.get(i)[0]));
		}
		StringBuilder secs = new StringBuilder();
		totals.forEach((k, t) -> secs.append(String.format("\n  %s: total %.1f ms, max %.1f ms, x%d", k, t[0], t[1], (int) t[2])));
		LOG.info("[openprobe] open #{}: {} frames in {} ms, median before {} ms, worst {} ms, slow frames {}; worst frames (ms@+ms):{}{}\n  events: {}",
			opens, frames.size(), String.format("%.0f", sum), String.format("%.1f", median), String.format("%.1f", worst), slow, top, secs, events);
		beforeCount = 0;
	}
}
