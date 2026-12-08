package dev.migzu.handyphone.client.phone;

import dev.migzu.handyphone.HandyPhoneCore;
import java.util.List;

/**
 * MEDIÇÃO 1.21.11: o 1.21.11 usa GLFW (não SDL), que só cola texto, e o jogo liga o java.awt.headless: sem Ctrl+V de imagem, como no
 * versions/1.21.1/mc. Arrastar o arquivo continua.
 */
final class ClipboardImage {
	private ClipboardImage() {
	}

	/** Sempre null no 1.21.11 (sem leitura de imagem da área de transferência). */
	static byte[] read() {
		return null;
	}

	static List<String> mimeTypes() {
		return List.of();
	}

	static byte[] withBitmapFileHeader(byte[] dib) {
		if (dib.length >= 2 && dib[0] == 'B' && dib[1] == 'M') {
			return dib;
		}
		if (dib.length < 40) {
			return dib;
		}
		int headerSize = (dib[0] & 0xFF) | ((dib[1] & 0xFF) << 8) | ((dib[2] & 0xFF) << 16) | ((dib[3] & 0xFF) << 24);
		int bitCount = (dib[14] & 0xFF) | ((dib[15] & 0xFF) << 8);
		int compression = (dib[16] & 0xFF) | ((dib[17] & 0xFF) << 8) | ((dib[18] & 0xFF) << 16) | ((dib[19] & 0xFF) << 24);
		int colorsUsed = (dib[32] & 0xFF) | ((dib[33] & 0xFF) << 8) | ((dib[34] & 0xFF) << 16) | ((dib[35] & 0xFF) << 24);
		if (headerSize < 40 || headerSize > 200) {
			return dib;
		}
		int palette = bitCount <= 8 ? (colorsUsed != 0 ? colorsUsed : 1 << bitCount) * 4 : colorsUsed * 4;
		// Com compressão BITFIELDS e cabeçalho simples, as três máscaras vêm logo depois dele.
		int masks = compression == 3 && headerSize == 40 ? 12 : 0;
		int offset = 14 + headerSize + masks + Math.max(0, palette);
		byte[] file = new byte[14 + dib.length];
		file[0] = 'B';
		file[1] = 'M';
		putInt(file, 2, file.length);
		putInt(file, 10, offset);
		System.arraycopy(dib, 0, file, 14, dib.length);
		return file;
	}

	private static void putInt(byte[] target, int at, int value) {
		target[at] = (byte) value;
		target[at + 1] = (byte) (value >> 8);
		target[at + 2] = (byte) (value >> 16);
		target[at + 3] = (byte) (value >> 24);
	}
}
