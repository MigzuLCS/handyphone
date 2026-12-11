package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.clip.HpVoice;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Mensagens de voz (1.7): o som em Opus (Concentus, BSD) e a onda, sem nada do jogo. Mono 48 kHz (o que o Simple Voice Chat entrega),
 * 24 kbit/s em modo voz, quadros de 20 ms: ~180 KB por minuto.
 */
public final class VoiceCodec {
	public static final int RATE = 48_000;
	/** Um quadro de 20 ms. */
	public static final int FRAME = 960;
	private static final int BITRATE = 24_000;

	private VoiceCodec() {
	}

	/** Codifica PCM mono a 48 kHz num arquivo HPVOICE (com a onda). A duração sai das amostras, não do relógio. */
	public static byte[] encode(short[] pcm) throws Exception {
		OpusEncoder encoder = new OpusEncoder(RATE, 1, OpusApplication.OPUS_APPLICATION_VOIP);
		encoder.setBitrate(BITRATE);
		encoder.setComplexity(5);
		int preSkip = encoder.getLookahead();
		int frames = Math.max(1, (pcm.length + FRAME - 1) / FRAME);
		// O codificador atrasa o som em preSkip amostras: um quadro de silêncio a mais no fim leva o último pedaço para dentro.
		int total = frames * FRAME + (preSkip > 0 ? FRAME : 0);
		short[] padded = java.util.Arrays.copyOf(pcm, total);
		List<byte[]> packets = new ArrayList<>();
		byte[] buffer = new byte[1275];
		for (int at = 0; at + FRAME <= padded.length; at += FRAME) {
			int n = encoder.encode(padded, at, FRAME, buffer, 0, buffer.length);
			packets.add(java.util.Arrays.copyOf(buffer, n));
		}
		int durationMs = (int) Math.max(1, Math.round(pcm.length / 48.0));
		// A soma dos pacotes menos o pré-skip tem de bater com a duração (± 200 ms): com o quadro extra, passa por no máximo 20 ms.
		return HpVoice.write(durationMs, preSkip, wave(pcm), packets);
	}

	/** Decodifica um arquivo já conferido ({@link HpVoice#validate}) em PCM mono, sem o pré-skip e cortado na duração. */
	public static short[] decode(byte[] file, HpVoice.Info info) throws Exception {
		OpusDecoder decoder = new OpusDecoder(RATE, 1);
		List<byte[]> packets = HpVoice.packets(file);
		// Do tamanho da duração conferida (o som bate com ela, ± 200 ms), nunca do que os pacotes pedem.
		int cap = (int) Math.min(Integer.MAX_VALUE - 16, ((long) info.durationMs() + 400) * 48 + info.preSkip() + 5760L);
		short[] all = new short[cap];
		int written = 0;
		for (byte[] p : packets) {
			if (written + 5760 > cap) {
				break;
			}
			written += decoder.decode(p, 0, p.length, all, written, 5760, false);
		}
		int skip = Math.min(written, info.preSkip());
		int end = Math.min(written, skip + info.durationMs() * 48);
		return java.util.Arrays.copyOfRange(all, skip, end);
	}

	/**
	 * A onda: {@link HpVoice#WAVE_BARS} barras (0..255) pela energia de cada trecho, normalizadas pela mais forte (uma gravação baixa
	 * também mostra forma), com um mínimo para o silêncio aparecer como um traço.
	 */
	public static byte[] wave(short[] pcm) {
		int bars = HpVoice.WAVE_BARS;
		double[] rms = new double[bars];
		double max = 0;
		for (int b = 0; b < bars; b++) {
			int from = (int) ((long) pcm.length * b / bars), to = (int) ((long) pcm.length * (b + 1) / bars);
			double sum = 0;
			for (int i = from; i < to; i++) {
				sum += (double) pcm[i] * pcm[i];
			}
			rms[b] = to > from ? Math.sqrt(sum / (to - from)) : 0;
			max = Math.max(max, rms[b]);
		}
		byte[] out = new byte[bars];
		for (int b = 0; b < bars; b++) {
			double v = max < 200 ? 0 : rms[b] / max;
			out[b] = (byte) Math.round(Math.max(0.08, Math.sqrt(v)) * 255);
		}
		return out;
	}

	/** Nível de um trecho (0..1), para a onda ao vivo enquanto grava. */
	public static float level(short[] pcm) {
		double sum = 0;
		for (short v : pcm) {
			sum += (double) v * v;
		}
		double rms = pcm.length == 0 ? 0 : Math.sqrt(sum / pcm.length);
		return (float) Math.min(1, Math.sqrt(rms / 8000.0));
	}

	/**
	 * Acelera o som para a velocidade pedida (1,5x, 2x) sem mudar o tom (sobreposição e soma de janelas, WSOLA simplificado): a voz fica
	 * mais rápida, não mais fina. {@code speed} 1 devolve o próprio som.
	 */
	public static short[] speedUp(short[] pcm, float speed) {
		if (speed <= 1.001f || pcm.length < 4096) {
			return speed <= 1.001f ? pcm : resample(pcm, speed);
		}
		int win = 1920, hop = win / 2, search = 480;
		int outLen = (int) (pcm.length / speed) + win;
		float[] out = new float[outLen];
		float[] weight = new float[outLen];
		float[] hann = new float[win];
		for (int i = 0; i < win; i++) {
			hann[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (win - 1)));
		}
		int prev = 0;
		for (int outAt = 0; ; outAt += hop) {
			int nominal = Math.round(outAt * speed);
			if (nominal + win + search >= pcm.length) {
				break;
			}
			// Procura, perto do ponto nominal, o trecho que mais se parece com a continuação do anterior (sem "eco").
			int best = nominal;
			if (outAt > 0) {
				double bestScore = -Double.MAX_VALUE;
				int target = prev + hop;
				for (int d = -search; d <= search; d += 8) {
					int c = nominal + d;
					if (c < 0 || c + hop > pcm.length || target + hop > pcm.length) {
						continue;
					}
					double score = 0;
					for (int i = 0; i < hop; i += 4) {
						score += (double) pcm[c + i] * pcm[target + i];
					}
					if (score > bestScore) {
						bestScore = score;
						best = c;
					}
				}
			}
			for (int i = 0; i < win && outAt + i < outLen && best + i < pcm.length; i++) {
				out[outAt + i] += pcm[best + i] * hann[i];
				weight[outAt + i] += hann[i];
			}
			prev = best;
		}
		int len = 0;
		for (int i = 0; i < outLen; i++) {
			if (weight[i] > 1e-3f) {
				len = i + 1;
			}
		}
		short[] result = new short[len];
		for (int i = 0; i < len; i++) {
			float v = weight[i] > 1e-3f ? out[i] / weight[i] : 0;
			result[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(v)));
		}
		return result;
	}

	/** Acelera mudando o tom (só para trechos curtos demais para a sobreposição). */
	static short[] resample(short[] pcm, float speed) {
		int len = (int) (pcm.length / speed);
		short[] out = new short[len];
		for (int i = 0; i < len; i++) {
			double src = i * speed;
			int a = (int) src;
			double f = src - a;
			int b = Math.min(pcm.length - 1, a + 1);
			out[i] = (short) Math.round(pcm[Math.min(a, pcm.length - 1)] * (1 - f) + pcm[b] * f);
		}
		return out;
	}
}
