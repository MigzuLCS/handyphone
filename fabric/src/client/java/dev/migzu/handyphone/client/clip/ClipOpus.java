package dev.migzu.handyphone.client.clip;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Codifica o som de um clipe em Opus (Concentus, BSD): 48 kHz estéreo, 64 kbit/s, quadros de 20 ms (~1% de um núcleo no teste técnico). */
final class ClipOpus {
	static final int FRAME = 960, CHANNELS = 2, BITRATE = 64_000;

	private ClipOpus() {
	}

	record Encoded(List<byte[]> packets, int preSkip) {
	}

	/**
	 * @param pcm intercalado, estéreo, 48 kHz
	 * @param durationMs duração do vídeo: o som cobre ela inteira (mais o atraso inicial do codificador, o pré-skip)
	 */
	static Encoded encode(short[] pcm, int durationMs) throws Exception {
		OpusEncoder encoder = new OpusEncoder(ClipAudioMix.RATE, CHANNELS, OpusApplication.OPUS_APPLICATION_AUDIO);
		encoder.setBitrate(BITRATE);
		encoder.setComplexity(5);
		int preSkip = encoder.getLookahead();
		long needed = (long) durationMs * ClipAudioMix.RATE / 1000 + preSkip;
		int packets = (int) ((needed + FRAME - 1) / FRAME);
		List<byte[]> out = new ArrayList<>(packets);
		short[] frame = new short[FRAME * CHANNELS];
		byte[] buffer = new byte[1500];
		int framesIn = pcm.length / CHANNELS;
		for (int p = 0; p < packets; p++) {
			Arrays.fill(frame, (short) 0);
			int start = p * FRAME;
			int count = Math.max(0, Math.min(FRAME, framesIn - start));
			if (count > 0) {
				System.arraycopy(pcm, start * CHANNELS, frame, 0, count * CHANNELS);
			}
			int n = encoder.encode(frame, 0, FRAME, buffer, 0, buffer.length);
			out.add(Arrays.copyOf(buffer, n));
		}
		return new Encoded(out, preSkip);
	}
}
