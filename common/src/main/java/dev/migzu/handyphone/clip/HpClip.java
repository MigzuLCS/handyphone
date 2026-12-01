package dev.migzu.handyphone.clip;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * Formato <b>HPCLIP v1</b> (1.6): um clipe curto de vídeo com som Opus opcional, num arquivo só. O vídeo é <b>um JPEG baseline por
 * quadro</b> (decisão do Migzu em 2026-11-29: o H.264 do JCodec ficava quadriculado com movimento; JPEG por quadro, no mesmo tamanho, sai
 * limpo, e o JDK lê sozinho). Só JDK: o servidor, o plugin Paper e o celular usam a mesma classe; o servidor confere a estrutura
 * ({@link ClipValidator}) e decodifica cada quadro.
 *
 * <p>Tudo em <b>big-endian</b>, sem alinhamento. Três partes seguidas: cabeçalho, índices e dados.
 * <pre>
 * Cabeçalho (24 bytes)
 *   0  u8[4] magia "HPCL"
 *   4  u8    versão = 1
 *   5  u8    codec de vídeo: 2 = JPEG baseline por quadro (1 = H.264, reservado e recusado)
 *   6  u8    codec de som: 0 = sem som, 1 = Opus
 *   7  u8    canais do som: 0 (sem som), 1 ou 2
 *   8  u16   largura em pixels (par, 16..640)
 *  10  u16   altura em pixels (par, 16..360)
 *  12  u8    quadros por segundo nominais (1..30)
 *  13  u8    reservado = 0
 *  14  u16   pré-skip do Opus, em amostras a 48 kHz (0 sem som)
 *  16  u32   duração em milissegundos (1..15000)
 *  20  u16   número de quadros de vídeo (1..450)
 *  22  u16   número de pacotes de som (0..1500; 0 sem som)
 * Índice de vídeo: um registro de 13 bytes por quadro
 *   u32 deslocamento (dentro dos dados), u32 tamanho, u32 tempo em ms desde o começo, u8 sinais (bit 0 = quadro-chave: no JPEG, todos)
 * Índice de som: um registro de 6 bytes por pacote
 *   u32 deslocamento (dentro dos dados), u16 tamanho. O tempo não é guardado: sai do byte TOC de cada pacote Opus e não pode mentir.
 * Dados: os quadros (cada um um JPEG baseline inteiro, do tamanho declarado) e depois os
 *   pacotes Opus, na ordem do índice, colados, sem buraco, sem sobreposição e sem nada sobrando no fim.
 * </pre>
 */
public final class HpClip {
	public static final byte[] MAGIC = {'H', 'P', 'C', 'L'};
	public static final int VERSION = 1;
	public static final int VIDEO_H264 = 1, VIDEO_JPEG = 2;
	public static final int AUDIO_NONE = 0, AUDIO_OPUS = 1;
	public static final int HEADER_BYTES = 24;
	public static final int FRAME_ENTRY_BYTES = 13;
	public static final int PACKET_ENTRY_BYTES = 6;

	/** Tetos do formato (não da configuração do servidor, que pode ser menor: ver {@code maxClipSeconds}). */
	public static final int MAX_WIDTH = 640, MAX_HEIGHT = 360, MIN_SIDE = 16;
	public static final int MAX_FPS = 30;
	public static final int MAX_DURATION_MS = 15_000;
	public static final int MAX_FRAMES = MAX_FPS * MAX_DURATION_MS / 1000;
	public static final int MAX_PACKETS = 1500;
	public static final int MAX_PRESKIP = 6000;
	/** No máximo tantos ms entre dois quadros (e do último ao fim): um clipe não pode ser uma foto parada de 15 s com 1 quadro. */
	public static final int MAX_KEY_INTERVAL_MS = 5000;
	/**
	 * Maior arquivo aceito. Fica abaixo do balde de download do servidor (5 MB), senão o clipe nunca poderia ser baixado. Medido no jogo
	 * (320x180, 20 fps, JPEG q0,65, correndo e virando com shader): ~2,1 MB por 10 s, ~3,2 MB em 15 s; o celular para antes do teto.
	 */
	public static final int MAX_BYTES = 4 * 1024 * 1024;
	/** Maior quadro aceito (um JPEG de 320x180 tem uns 10 KB; 640x360 de muita textura, menos de 100 KB). */
	public static final int MAX_FRAME_BYTES = 128 * 1024;

	private HpClip() {
	}

	/** Um quadro de vídeo: o JPEG, o tempo desde o começo e se é quadro-chave (no JPEG, sempre). */
	public record Frame(byte[] data, int timeMs, boolean key) {
	}

	/** O que o cabeçalho e os índices dizem (o conferidor devolve isto quando o arquivo passa). */
	public record Info(int width, int height, int fps, int durationMs, int frames, int audioCodec, int channels, int preSkip, int packets) {
		public boolean hasAudio() {
			return audioCodec != AUDIO_NONE;
		}
	}

	/**
	 * Monta um arquivo HPCLIP. Não confere nada (quem grava é o celular; quem confere é o {@link ClipValidator}).
	 *
	 * @param packets pacotes Opus em ordem (lista vazia e {@code channels} 0 = sem som)
	 */
	public static byte[] write(int width, int height, int fps, int durationMs, List<Frame> frames, int channels, int preSkip, List<byte[]> packets) {
		boolean audio = !packets.isEmpty();
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			out.write(MAGIC);
			out.writeByte(VERSION);
			out.writeByte(VIDEO_JPEG);
			out.writeByte(audio ? AUDIO_OPUS : AUDIO_NONE);
			out.writeByte(audio ? channels : 0);
			out.writeShort(width);
			out.writeShort(height);
			out.writeByte(fps);
			out.writeByte(0);
			out.writeShort(audio ? preSkip : 0);
			out.writeInt(durationMs);
			out.writeShort(frames.size());
			out.writeShort(packets.size());
			long offset = 0;
			for (Frame frame : frames) {
				out.writeInt((int) offset);
				out.writeInt(frame.data().length);
				out.writeInt(frame.timeMs());
				out.writeByte(frame.key() ? 1 : 0);
				offset += frame.data().length;
			}
			for (byte[] packet : packets) {
				out.writeInt((int) offset);
				out.writeShort(packet.length);
				offset += packet.length;
			}
			for (Frame frame : frames) {
				out.write(frame.data());
			}
			for (byte[] packet : packets) {
				out.write(packet);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return bytes.toByteArray();
	}

	/** Onde está cada quadro e cada pacote de som num clipe já conferido (para tocar sem copiar o arquivo). */
	public record Index(Info info, int[] frameOffset, int[] frameSize, int[] frameTime, int[] packetOffset, int[] packetSize) {
		/** O quadro que deve estar na tela no instante {@code ms} (o último que começa até ali). */
		public int frameAt(long ms) {
			int lo = 0, hi = frameTime.length - 1;
			while (lo < hi) {
				int mid = (lo + hi + 1) >>> 1;
				if (frameTime[mid] <= ms) {
					lo = mid;
				} else {
					hi = mid - 1;
				}
			}
			return lo;
		}
	}

	/** Lê o índice de um clipe <b>já conferido</b> pelo {@link ClipValidator} (que devolve o {@code info}). */
	public static Index index(byte[] clip, Info info) {
		int frames = info.frames(), packets = info.packets();
		int start = (int) dataStart(frames, packets);
		int[] fo = new int[frames], fs = new int[frames], ft = new int[frames], po = new int[packets], ps = new int[packets];
		int at = HEADER_BYTES;
		for (int i = 0; i < frames; i++, at += FRAME_ENTRY_BYTES) {
			fo[i] = start + (int) u32(clip, at);
			fs[i] = (int) u32(clip, at + 4);
			ft[i] = (int) u32(clip, at + 8);
		}
		for (int i = 0; i < packets; i++, at += PACKET_ENTRY_BYTES) {
			po[i] = start + (int) u32(clip, at);
			ps[i] = u16(clip, at + 4);
		}
		return new Index(info, fo, fs, ft, po, ps);
	}

	/** Os bytes do quadro {@code index} de um clipe já conferido. */
	public static byte[] frame(byte[] clip, int index) {
		int frames = u16(clip, 20), packets = u16(clip, 22);
		int at = HEADER_BYTES + index * FRAME_ENTRY_BYTES;
		int from = (int) (dataStart(frames, packets) + u32(clip, at));
		return java.util.Arrays.copyOfRange(clip, from, from + (int) u32(clip, at + 4));
	}

	/** Onde começam os dados num arquivo com tantos quadros e pacotes. */
	public static long dataStart(int frames, int packets) {
		return HEADER_BYTES + (long) frames * FRAME_ENTRY_BYTES + (long) packets * PACKET_ENTRY_BYTES;
	}

	public static int u8(byte[] b, int at) {
		return b[at] & 0xFF;
	}

	public static int u16(byte[] b, int at) {
		return (b[at] & 0xFF) << 8 | b[at + 1] & 0xFF;
	}

	public static long u32(byte[] b, int at) {
		return ((long) (b[at] & 0xFF) << 24) | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF;
	}
}
