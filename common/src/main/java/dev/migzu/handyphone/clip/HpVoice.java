package dev.migzu.handyphone.clip;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Formato <b>HPVOICE v1</b> (1.7): uma mensagem de voz, num arquivo só: som Opus mono a 48 kHz e a <b>onda</b> já calculada pelo celular
 * que gravou (barras de 0 a 255; o servidor não decodifica Opus, então a onda é só desenho: não confiável, mas inofensiva). Só JDK: o
 * servidor, o plugin Paper e o celular usam a mesma classe; o servidor confere a estrutura ({@link #validate}).
 *
 * <p>Tudo em <b>big-endian</b>, sem alinhamento.
 * <pre>
 * Cabeçalho (16 bytes)
 *   0  u8[4] magia "HPVM"
 *   4  u8    versão = 1
 *   5  u8    canais = 1
 *   6  u16   pré-skip do Opus, em amostras a 48 kHz
 *   8  u32   duração em milissegundos (1..MAX_DURATION_MS)
 *  12  u16   número de pacotes Opus (1..MAX_PACKETS)
 *  14  u8    barras da onda = WAVE_BARS
 *  15  u8    reservado = 0
 * Onda: WAVE_BARS bytes (0..255)
 * Índice: um u16 por pacote, o tamanho (1..ClipValidator.MAX_OPUS_PACKET)
 * Dados: os pacotes Opus, na ordem do índice, colados, sem nada sobrando no fim. O tempo de cada pacote sai do byte TOC.
 * </pre>
 */
public final class HpVoice {
	public static final byte[] MAGIC = {'H', 'P', 'V', 'M'};
	public static final int VERSION = 1;
	public static final int HEADER_BYTES = 16;
	public static final int WAVE_BARS = 48;
	/** Teto do formato (o servidor tem o seu, menor: {@code maxVoiceSeconds}, até 120). */
	public static final int MAX_DURATION_MS = 120_000;
	/** 120 s em pacotes de 20 ms. */
	public static final int MAX_PACKETS = 6000;
	/** 120 s a ~48 kbit/s cabem com folga (o celular grava a 24 kbit/s: ~180 KB por minuto). */
	public static final int MAX_BYTES = 1024 * 1024;
	/** Folga entre a soma do som e a duração declarada. */
	public static final int SLACK_MS = 200;

	private HpVoice() {
	}

	/** O que um arquivo conferido declara. */
	public record Info(int durationMs, int packets, int preSkip, byte[] wave) {
	}

	/** Escreve um arquivo. {@code wave} com {@link #WAVE_BARS} valores (0..255); pacotes Opus mono. */
	public static byte[] write(int durationMs, int preSkip, byte[] wave, List<byte[]> packets) {
		if (wave.length != WAVE_BARS) {
			throw new IllegalArgumentException("wave must have " + WAVE_BARS + " bars");
		}
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			out.write(MAGIC);
			out.writeByte(VERSION);
			out.writeByte(1);
			out.writeShort(preSkip);
			out.writeInt(durationMs);
			out.writeShort(packets.size());
			out.writeByte(WAVE_BARS);
			out.writeByte(0);
			out.write(wave);
			for (byte[] p : packets) {
				out.writeShort(p.length);
			}
			for (byte[] p : packets) {
				out.write(p);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return bytes.toByteArray();
	}

	/** Os pacotes Opus de um arquivo já conferido. */
	public static List<byte[]> packets(byte[] b) {
		int count = HpClip.u16(b, 12);
		List<byte[]> list = new ArrayList<>(count);
		int index = HEADER_BYTES + WAVE_BARS;
		int offset = index + 2 * count;
		for (int i = 0; i < count; i++) {
			int size = HpClip.u16(b, index + 2 * i);
			list.add(java.util.Arrays.copyOfRange(b, offset, offset + size));
			offset += size;
		}
		return list;
	}

	/** Confere o arquivo inteiro e devolve o que ele declara; {@link ClipValidator.ClipException} se qualquer coisa não bate. */
	public static Info validate(byte[] b) throws ClipValidator.ClipException {
		try {
			return check(b);
		} catch (ClipValidator.ClipException e) {
			throw e;
		} catch (RuntimeException e) {
			throw new ClipValidator.ClipException("malformed (" + e.getClass().getSimpleName() + ")");
		}
	}

	private static Info check(byte[] b) throws ClipValidator.ClipException {
		if (b == null || b.length < HEADER_BYTES + WAVE_BARS) {
			throw new ClipValidator.ClipException("too short");
		}
		if (b.length > MAX_BYTES) {
			throw new ClipValidator.ClipException("too large: " + b.length);
		}
		for (int i = 0; i < 4; i++) {
			if (b[i] != MAGIC[i]) {
				throw new ClipValidator.ClipException("not an HPVOICE file");
			}
		}
		if (HpClip.u8(b, 4) != VERSION) {
			throw new ClipValidator.ClipException("unknown version " + HpClip.u8(b, 4));
		}
		if (HpClip.u8(b, 5) != 1) {
			throw new ClipValidator.ClipException("not mono");
		}
		int preSkip = HpClip.u16(b, 6);
		long duration = HpClip.u32(b, 8);
		int count = HpClip.u16(b, 12);
		if (HpClip.u8(b, 14) != WAVE_BARS || HpClip.u8(b, 15) != 0) {
			throw new ClipValidator.ClipException("bad wave header");
		}
		if (duration < 1 || duration > MAX_DURATION_MS) {
			throw new ClipValidator.ClipException("bad duration " + duration);
		}
		if (count < 1 || count > MAX_PACKETS) {
			throw new ClipValidator.ClipException("bad packet count " + count);
		}
		if (preSkip > 48_000) {
			throw new ClipValidator.ClipException("bad pre-skip " + preSkip);
		}
		int index = HEADER_BYTES + WAVE_BARS;
		long offset = index + 2L * count;
		if (offset > b.length) {
			throw new ClipValidator.ClipException("index past the end");
		}
		long samples = 0;
		for (int i = 0; i < count; i++) {
			int size = HpClip.u16(b, index + 2 * i);
			if (size < 1 || size > ClipValidator.MAX_OPUS_PACKET) {
				throw new ClipValidator.ClipException("bad packet size " + size + " at " + i);
			}
			if (offset + size > b.length) {
				throw new ClipValidator.ClipException("packet " + i + " past the end");
			}
			samples += ClipValidator.opusSamples(b, (int) offset, size, 1, i);
			offset += size;
		}
		if (offset != b.length) {
			throw new ClipValidator.ClipException("trailing bytes");
		}
		long audible = samples - preSkip;
		if (Math.abs(audible - duration * 48) > SLACK_MS * 48L) {
			throw new ClipValidator.ClipException("audio length " + audible / 48 + " ms doesn't match " + duration + " ms");
		}
		return new Info((int) duration, count, preSkip, java.util.Arrays.copyOfRange(b, HEADER_BYTES, HEADER_BYTES + WAVE_BARS));
	}
}
