package dev.migzu.handyphone.client.os;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * As músicas deste computador (1.7): arquivos OGG (Vorbis) em {@code <jogo>/handyphone/music/}. Nada vai ao servidor.
 *
 * <p>A pasta é tratada como suspeita, como a dos toques ({@link LocalTones}): só nomes simples, nada fora da pasta nem atalhos/links, no
 * máximo {@link #MAX_FILES} arquivos de até {@link #MAX_BYTES}. Das etiquetas só se leem TITLE e ARTIST (cortadas, sem caracteres
 * invisíveis); a duração vem da última página do OGG. Nada é decodificado aqui: o som é da cola, pelo decodificador do jogo.
 */
public final class LocalMusic {
	public static final long MAX_BYTES = 64L * 1024 * 1024;
	public static final int MAX_FILES = 500;
	/** Quanto do começo do arquivo se lê procurando as etiquetas (uma capa embutida enorme não faz ler o arquivo todo). */
	private static final int HEAD_BYTES = 256 * 1024;
	private static final int MAX_TAG = 80;
	/** Teto da duração lida do arquivo (um dia): um OGG adulterado não passa disso. */
	private static final long MAX_DURATION_MS = 24L * 60 * 60 * 1000;
	private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} _.()'&,!+\\-\\[\\]]{0,119}\\.(?i:ogg)");
	private static final int[] COLORS = {0xE57373, 0xF06292, 0xBA68C8, 0x7986CB, 0x4FC3F7, 0x4DB6AC, 0x81C784, 0xFFB74D, 0xA1887F, 0x90A4AE};

	private volatile Path root;

	public void setRoot(Path root) {
		this.root = root;
	}

	public Path root() {
		return root;
	}

	public static boolean validName(String name) {
		return name != null && NAME.matcher(name).matches() && !name.contains("..");
	}

	/** As músicas aceitas da pasta, em ordem alfabética do nome mostrado (toca no disco: fora da thread de desenho e da do jogo). */
	public List<MusicTrack> scan() {
		Path dir = root;
		List<MusicTrack> out = new ArrayList<>();
		if (dir == null || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			return out;
		}
		List<Path> files = new ArrayList<>();
		try (Stream<Path> list = Files.list(dir)) {
			list.limit(5_000).forEach(p -> {
				if (files.size() < MAX_FILES && validName(p.getFileName().toString()) && fileOk(p)) {
					files.add(p);
				}
			});
		} catch (IOException | RuntimeException e) {
			return out;
		}
		for (Path p : files) {
			MusicTrack t = read(p);
			if (t != null) {
				out.add(t);
			}
		}
		out.sort((a, b) -> a.title().compareToIgnoreCase(b.title()));
		return out;
	}

	private static boolean fileOk(Path p) {
		try {
			BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			return a.isRegularFile() && !a.isSymbolicLink() && a.size() > 0 && a.size() <= MAX_BYTES;
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/** O arquivo da pasta, conferido (nome, dentro da pasta, sem link, tamanho), ou null. */
	public Path file(String name) {
		Path dir = root;
		// A própria pasta não pode ter virado um link (como em list()).
		if (dir == null || !validName(name) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			return null;
		}
		Path p = dir.resolve(name).normalize();
		return p.getParent() != null && p.getParent().equals(dir.normalize()) && fileOk(p) ? p : null;
	}

	/** Abre o arquivo de uma música da pasta (para a cola tocar), ou lança se ele não serve mais. */
	public InputStream open(MusicTrack track) throws IOException {
		Path p = file(track.fileName());
		if (p == null) {
			throw new IOException("Not an accepted music file");
		}
		return Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS);
	}

	/** Lê as etiquetas e a duração; null se não é um OGG Vorbis. */
	static MusicTrack read(Path p) {
		String name = p.getFileName().toString();
		String title = name.substring(0, name.length() - 4), artist = "";
		long duration = 0;
		try (RandomAccessFile f = new RandomAccessFile(p.toFile(), "r")) {
			long size = f.length();
			byte[] head = new byte[(int) Math.min(size, HEAD_BYTES)];
			f.readFully(head);
			Tags tags = tags(head);
			if (tags == null) {
				return null;
			}
			if (!tags.title.isEmpty()) {
				title = tags.title;
			}
			artist = tags.artist;
			byte[] tail = new byte[(int) Math.min(size, 65_536)];
			f.seek(size - tail.length);
			f.readFully(tail);
			long granule = lastGranule(tail);
			if (granule > 0 && tags.rate > 0) {
				// Em duas partes: um OGG adulterado com a posição no teto de long não pode estourar a conta (duração negativa).
				duration = Math.min(MAX_DURATION_MS, granule / tags.rate * 1000L + granule % tags.rate * 1000L / tags.rate);
			}
		} catch (IOException | RuntimeException e) {
			return null;
		}
		return new MusicTrack("file:" + name, title, artist, duration, null, COLORS[Math.floorMod(name.hashCode(), COLORS.length)]);
	}

	record Tags(int rate, String title, String artist) {
	}

	/**
	 * Junta os dois primeiros pacotes do OGG (cabeçalho de identificação e de comentários do Vorbis) a partir das páginas. Null se não é
	 * Vorbis (Opus num OGG, por exemplo, o jogo não toca).
	 */
	static Tags tags(byte[] b) {
		List<byte[]> packets = new ArrayList<>();
		java.io.ByteArrayOutputStream cur = new java.io.ByteArrayOutputStream();
		int pos = 0;
		while (packets.size() < 2 && pos + 27 <= b.length) {
			if (b[pos] != 'O' || b[pos + 1] != 'g' || b[pos + 2] != 'g' || b[pos + 3] != 'S') {
				return packets.isEmpty() ? null : finish(packets);
			}
			int segments = b[pos + 26] & 0xFF;
			int data = pos + 27 + segments;
			if (data > b.length) {
				break;
			}
			int at = data;
			for (int i = 0; i < segments && packets.size() < 2; i++) {
				int len = b[pos + 27 + i] & 0xFF;
				if (at + len > b.length) {
					return finish(packets);
				}
				cur.write(b, at, len);
				at += len;
				if (len < 255) {
					packets.add(cur.toByteArray());
					cur.reset();
				}
			}
			int pageLen = 0;
			for (int i = 0; i < segments; i++) {
				pageLen += b[pos + 27 + i] & 0xFF;
			}
			pos = data + pageLen;
		}
		return finish(packets);
	}

	private static Tags finish(List<byte[]> packets) {
		if (packets.isEmpty()) {
			return null;
		}
		byte[] id = packets.get(0);
		if (id.length < 16 || id[0] != 1 || !"vorbis".equals(new String(id, 1, 6, StandardCharsets.US_ASCII))) {
			return null;
		}
		int rate = le32(id, 12);
		String title = "", artist = "";
		if (packets.size() > 1) {
			byte[] c = packets.get(1);
			if (c.length > 11 && c[0] == 3 && "vorbis".equals(new String(c, 1, 6, StandardCharsets.US_ASCII))) {
				int p = 7;
				long vendor = le32(c, p) & 0xFFFFFFFFL;
				p += 4 + (int) Math.min(vendor, c.length);
				if (p + 4 <= c.length) {
					long count = le32(c, p) & 0xFFFFFFFFL;
					p += 4;
					for (long i = 0; i < count && i < 1000 && p + 4 <= c.length; i++) {
						long len = le32(c, p) & 0xFFFFFFFFL;
						p += 4;
						if (len > c.length - p) {
							break;
						}
						int l = (int) len;
						int eq = -1;
						for (int k = 0; k < Math.min(l, 32); k++) {
							if (c[p + k] == '=') {
								eq = k;
								break;
							}
						}
						if (eq > 0) {
							String key = new String(c, p, eq, StandardCharsets.US_ASCII).toUpperCase(java.util.Locale.ROOT);
							if ((key.equals("TITLE") && title.isEmpty()) || (key.equals("ARTIST") && artist.isEmpty())) {
								String value = clean(new String(c, p + eq + 1, Math.min(l - eq - 1, 4 * MAX_TAG), StandardCharsets.UTF_8));
								if (key.equals("TITLE")) {
									title = value;
								} else {
									artist = value;
								}
							}
						}
						p += l;
					}
				}
			}
		}
		return new Tags(rate > 0 && rate <= 192_000 ? rate : 0, title, artist);
	}

	/** Sem caracteres de controle nem de formato (bidi, largura zero), espaços juntos, no máximo {@link #MAX_TAG} caracteres. */
	static String clean(String s) {
		StringBuilder out = new StringBuilder();
		s.codePoints().forEach(cp -> {
			int type = Character.getType(cp);
			if (type == Character.CONTROL || type == Character.FORMAT || type == Character.UNASSIGNED || type == Character.SURROGATE) {
				cp = ' ';
			}
			if (cp == ' ' && (out.length() == 0 || out.charAt(out.length() - 1) == ' ')) {
				return;
			}
			out.appendCodePoint(cp);
		});
		String t = out.toString().trim();
		return t.codePointCount(0, t.length()) > MAX_TAG ? t.substring(0, t.offsetByCodePoints(0, MAX_TAG)) : t;
	}

	/** A posição (em amostras) da última página do OGG nos bytes do fim do arquivo, ou 0. */
	static long lastGranule(byte[] tail) {
		for (int i = tail.length - 27; i >= 0; i--) {
			if (tail[i] == 'O' && tail[i + 1] == 'g' && tail[i + 2] == 'g' && tail[i + 3] == 'S' && tail[i + 4] == 0) {
				long g = 0;
				for (int k = 7; k >= 0; k--) {
					g = (g << 8) | (tail[i + 6 + k] & 0xFF);
				}
				return g > 0 ? g : 0;
			}
		}
		return 0;
	}

	private static int le32(byte[] b, int p) {
		return (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8 | (b[p + 2] & 0xFF) << 16 | (b[p + 3] & 0xFF) << 24;
	}
}
