package dev.migzu.handyphone.clip;

import dev.migzu.handyphone.photo.PhotoCodec;

/**
 * Confere um arquivo {@link HpClip} <b>pela estrutura</b>, só com o JDK: cabeçalho, índices sem buraco, sobreposição nem sobra, tempos
 * crescentes, cada quadro um JPEG baseline (a mesma varredura das fotos: {@code PhotoCodec.baselineJpegSize}) do tamanho declarado, e
 * pacotes Opus com TOC possível cuja soma bate com a duração. Não decodifica nada; o servidor, depois disto, decodifica cada quadro
 * (ver {@code PhoneService.processClip}) e quem assiste também se protege.
 *
 * <p>Toda conta de deslocamento é feita em {@code long} e as contagens são limitadas antes de qualquer laço. Qualquer arquivo recusado sai
 * como {@link ClipException}; nenhuma outra exceção escapa.
 */
public final class ClipValidator {
	/** Maior pacote Opus aceito (o padrão permite até 1275 bytes por quadro e até 120 ms por pacote; o celular manda ~160 B). */
	public static final int MAX_OPUS_PACKET = 4000;
	/** Folga entre a soma do som e a duração declarada. */
	public static final int AUDIO_SLACK_MS = 200;

	private ClipValidator() {
	}

	/** Recusa de um clipe; o texto é para o log do servidor (em inglês). */
	public static final class ClipException extends Exception {
		public ClipException(String reason) {
			super(reason, null, false, false);
		}
	}

	/** Confere o arquivo inteiro e devolve o que ele declara; {@link ClipException} se qualquer coisa não bate. */
	public static HpClip.Info validate(byte[] b) throws ClipException {
		try {
			return check(b);
		} catch (ClipException e) {
			throw e;
		} catch (RuntimeException e) {
			// Defesa em profundidade: um índice fora do lugar que escapou das contas acima vira recusa, nunca erro no servidor.
			throw new ClipException("malformed (" + e.getClass().getSimpleName() + ")");
		}
	}

	private static HpClip.Info check(byte[] b) throws ClipException {
		if (b == null || b.length < HpClip.HEADER_BYTES) {
			throw new ClipException("too short");
		}
		if (b.length > HpClip.MAX_BYTES) {
			throw new ClipException("too large: " + b.length);
		}
		for (int i = 0; i < 4; i++) {
			if (b[i] != HpClip.MAGIC[i]) {
				throw new ClipException("not an HPCLIP file");
			}
		}
		if (HpClip.u8(b, 4) != HpClip.VERSION) {
			throw new ClipException("unknown version " + HpClip.u8(b, 4));
		}
		if (HpClip.u8(b, 5) != HpClip.VIDEO_JPEG) {
			throw new ClipException("unknown video codec");
		}
		int audio = HpClip.u8(b, 6), channels = HpClip.u8(b, 7);
		int width = HpClip.u16(b, 8), height = HpClip.u16(b, 10), fps = HpClip.u8(b, 12), reserved = HpClip.u8(b, 13);
		int preSkip = HpClip.u16(b, 14);
		long duration = HpClip.u32(b, 16);
		int frames = HpClip.u16(b, 20), packets = HpClip.u16(b, 22);
		if (audio == HpClip.AUDIO_NONE) {
			if (channels != 0 || preSkip != 0 || packets != 0) {
				throw new ClipException("audio fields without audio");
			}
		} else if (audio == HpClip.AUDIO_OPUS) {
			if (channels < 1 || channels > 2 || preSkip > HpClip.MAX_PRESKIP || packets < 1 || packets > HpClip.MAX_PACKETS) {
				throw new ClipException("bad audio header");
			}
		} else {
			throw new ClipException("unknown audio codec");
		}
		if (width < HpClip.MIN_SIDE || width > HpClip.MAX_WIDTH || height < HpClip.MIN_SIDE || height > HpClip.MAX_HEIGHT
			|| (width & 1) != 0 || (height & 1) != 0) {
			throw new ClipException("bad size " + width + "x" + height);
		}
		if (fps < 1 || fps > HpClip.MAX_FPS || reserved != 0) {
			throw new ClipException("bad fps");
		}
		if (duration < 1 || duration > HpClip.MAX_DURATION_MS) {
			throw new ClipException("bad duration " + duration);
		}
		if (frames < 1 || frames > HpClip.MAX_FRAMES || frames > (long) fps * duration / 1000 + 2) {
			throw new ClipException("bad frame count " + frames);
		}
		long dataStart = HpClip.dataStart(frames, packets);
		if (dataStart > b.length) {
			throw new ClipException("index past the end");
		}
		long dataLength = b.length - dataStart;

		// Índice de vídeo: deslocamentos colados, tempos crescentes a partir de 0, todo quadro chave (JPEG), um quadro a cada <= 5 s.
		long expected = 0;
		long lastTime = -1;
		int minGap = Math.max(1, 500 / fps);
		int at = HpClip.HEADER_BYTES;
		for (int i = 0; i < frames; i++, at += HpClip.FRAME_ENTRY_BYTES) {
			long offset = HpClip.u32(b, at), size = HpClip.u32(b, at + 4), time = HpClip.u32(b, at + 8);
			int flags = HpClip.u8(b, at + 12);
			if (offset != expected || size < 4 || size > HpClip.MAX_FRAME_BYTES || size > dataLength - offset) {
				throw new ClipException("bad frame " + i + " offset/size");
			}
			if (flags != 1) {
				throw new ClipException("bad frame flags");
			}
			if (i == 0 ? time != 0 : time < lastTime + minGap || time - lastTime > HpClip.MAX_KEY_INTERVAL_MS) {
				throw new ClipException("bad frame " + i + " time");
			}
			if (time >= duration) {
				throw new ClipException("frame " + i + " after the end");
			}
			lastTime = time;
			expected += size;
		}
		if (duration - lastTime > HpClip.MAX_KEY_INTERVAL_MS + 1000L / fps) {
			throw new ClipException("last frame too far from the end");
		}
		// Índice de som.
		long audioStart = expected;
		for (int i = 0; i < packets; i++, at += HpClip.PACKET_ENTRY_BYTES) {
			long offset = HpClip.u32(b, at);
			int size = HpClip.u16(b, at + 4);
			if (offset != expected || size < 1 || size > MAX_OPUS_PACKET || size > dataLength - offset) {
				throw new ClipException("bad audio packet " + i + " offset/size");
			}
			expected += size;
		}
		if (expected != dataLength) {
			throw new ClipException("data length mismatch");
		}

		// Conteúdo dos quadros.
		at = HpClip.HEADER_BYTES;
		for (int i = 0; i < frames; i++, at += HpClip.FRAME_ENTRY_BYTES) {
			int offset = (int) (dataStart + HpClip.u32(b, at));
			int size = (int) HpClip.u32(b, at + 4);
			checkFrame(b, offset, size, width, height, i);
		}
		// Conteúdo do som.
		if (audio == HpClip.AUDIO_OPUS) {
			long samples = 0;
			int offset = (int) (dataStart + audioStart);
			for (int i = 0; i < packets; i++, at += HpClip.PACKET_ENTRY_BYTES) {
				int size = HpClip.u16(b, at + 4);
				samples += opusSamples(b, offset, size, channels, i);
				offset += size;
			}
			long audible = samples - preSkip;
			if (Math.abs(audible - duration * 48) > AUDIO_SLACK_MS * 48L) {
				throw new ClipException("audio length " + audible / 48 + " ms doesn't match " + duration + " ms");
			}
		}
		return new HpClip.Info(width, height, fps, (int) duration, frames, audio, channels, preSkip, packets);
	}

	// ------------------------------------------------------------------ JPEG

	private static void checkFrame(byte[] b, int from, int size, int width, int height, int index) throws ClipException {
		int[] real;
		try {
			real = PhotoCodec.baselineJpegSize(java.util.Arrays.copyOfRange(b, from, from + size));
		} catch (PhotoCodec.PhotoException e) {
			throw new ClipException("frame " + index + " is not a baseline JPEG");
		}
		if (real[0] != width || real[1] != height) {
			throw new ClipException("frame " + index + " is " + real[0] + "x" + real[1] + ", not " + width + "x" + height);
		}
	}

	// ------------------------------------------------------------------ Opus

	/** Amostras (a 48 kHz) de um pacote Opus, lidas do TOC (RFC 6716, 3.1); recusa o que o padrão não permite. */
	public static int opusSamples(byte[] b, int at, int size, int channels, int index) throws ClipException {
		int toc = b[at] & 0xFF;
		int config = toc >> 3;
		if (channels == 1 && (toc & 4) != 0) {
			throw new ClipException("stereo packet " + index + " in a mono clip");
		}
		int frameSamples;
		if (config < 12) {
			frameSamples = new int[] {480, 960, 1920, 2880}[config & 3];
		} else if (config < 16) {
			frameSamples = (config & 1) == 0 ? 480 : 960;
		} else {
			frameSamples = new int[] {120, 240, 480, 960}[config & 3];
		}
		int count;
		switch (toc & 3) {
			case 0 -> count = 1;
			case 1 -> {
				if ((size - 1) % 2 != 0) {
					throw new ClipException("bad two-frame packet " + index);
				}
				count = 2;
			}
			case 2 -> {
				if (size < 2) {
					throw new ClipException("short packet " + index);
				}
				int first = b[at + 1] & 0xFF, header = 1;
				if (first >= 252) {
					if (size < 3) {
						throw new ClipException("short packet " + index);
					}
					first += 4 * (b[at + 2] & 0xFF);
					header = 2;
				}
				if (first > size - 1 - header) {
					throw new ClipException("bad frame length in packet " + index);
				}
				count = 2;
			}
			default -> {
				if (size < 2) {
					throw new ClipException("short packet " + index);
				}
				count = b[at + 1] & 0x3F;
				if (count < 1) {
					throw new ClipException("no frames in packet " + index);
				}
			}
		}
		int samples = count * frameSamples;
		if (samples > 5760) {
			throw new ClipException("packet " + index + " longer than 120 ms");
		}
		return samples;
	}
}
