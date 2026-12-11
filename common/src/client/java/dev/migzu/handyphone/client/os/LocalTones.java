package dev.migzu.handyphone.client.os;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

/**
 * Toques deste computador (1.7): arquivos OGG ou WAV que o jogador põe em {@code <jogo>/handyphone/ringtones/} e escolhe como toque de
 * ligação, som de mensagem ou toque de um contato. <b>Nada aqui vai ao servidor</b> (decisão do Migzu: só quem recebe ouve o próprio
 * toque, então não há o que mandar, e poupa espaço no servidor).
 *
 * <p>A pasta é tratada como suspeita, como a das fotos locais ({@link LocalPhotos}): só nomes simples ({@link #validName}), nada fora
 * da pasta nem atalhos/links, arquivos acima de {@link #MAX_BYTES} são ignorados, no máximo {@link #MAX_FILES} na lista, e o som
 * decodificado é cortado em {@link #MAX_SECONDS}. O OGG é decodificado pelo próprio jogo ({@link Decoder}, instalado pela cola); o WAV,
 * pelo Java.
 */
public final class LocalTones {
	/** Prefixo de um toque deste computador nos ajustes ({@code file:<nome>}). */
	public static final String PREFIX = "file:";
	public static final long MAX_BYTES = 3L * 1024 * 1024;
	public static final int MAX_SECONDS = 40;
	public static final int MAX_FILES = 100;
	/** Letras e números de qualquer idioma, espaço e pontuação simples; termina em .ogg ou .wav; nada de separadores nem ".." no começo. */
	private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} _.()'&,!+\\-]{0,59}\\.(?i:ogg|wav)");

	/** Som decodificado: amostras de 16 bits intercaladas. */
	public record Pcm(short[] samples, int channels, int rate) {
		public long durationMs() {
			return samples.length / Math.max(1, channels) * 1000L / Math.max(1, rate);
		}
	}

	/** Decodifica um OGG (a cola usa o decodificador do jogo). */
	public interface Decoder {
		Pcm decode(InputStream ogg, int maxSamples) throws Exception;
	}

	private volatile Path root;
	private volatile Decoder decoder;

	public void setRoot(Path root) {
		this.root = root;
	}

	public Path root() {
		return root;
	}

	public void setDecoder(Decoder decoder) {
		this.decoder = decoder;
	}

	public static boolean validName(String name) {
		return name != null && NAME.matcher(name).matches() && !name.contains("..");
	}

	/** O nome mostrado: sem a extensão. */
	public static String label(String name) {
		int dot = name.lastIndexOf('.');
		return dot > 0 ? name.substring(0, dot) : name;
	}

	/** Os arquivos aceitos da pasta, em ordem alfabética (toca no disco: fora da thread de desenho). */
	public List<String> list() {
		Path dir = root;
		List<String> out = new ArrayList<>();
		if (dir == null || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			return out;
		}
		try (Stream<Path> files = Files.list(dir)) {
			files.limit(5_000).forEach(p -> {
				String name = p.getFileName().toString();
				if (out.size() < MAX_FILES && validName(name) && fileOk(p)) {
					out.add(name);
				}
			});
		} catch (IOException | RuntimeException e) {
			return out;
		}
		out.sort(String.CASE_INSENSITIVE_ORDER);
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
	Path file(String name) {
		Path dir = root;
		// A própria pasta não pode ter virado um link (como em list()).
		if (dir == null || !validName(name) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			return null;
		}
		Path p = dir.resolve(name).normalize();
		return p.getParent() != null && p.getParent().equals(dir.normalize()) && fileOk(p) ? p : null;
	}

	/** Lê e decodifica um toque (devagar: fora da thread de desenho e da do jogo). Lança se o arquivo não serve. */
	public Pcm decode(String name) throws Exception {
		Path p = file(name);
		if (p == null) {
			throw new IOException("Not an accepted tone file: " + name);
		}
		// Sem seguir link e nunca mais que o limite na memória (o arquivo pode ter crescido depois da conferência).
		byte[] bytes;
		try (java.io.InputStream in = Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS)) {
			bytes = in.readNBytes((int) MAX_BYTES + 1);
		}
		if (bytes.length > MAX_BYTES) {
			throw new IOException("Tone file too big");
		}
		Pcm pcm;
		if (name.toLowerCase(Locale.ROOT).endsWith(".wav")) {
			pcm = decodeWav(bytes);
		} else {
			Decoder d = decoder;
			if (d == null) {
				throw new IOException("No OGG decoder");
			}
			pcm = d.decode(new ByteArrayInputStream(bytes), MAX_SECONDS * 48_000 * 2);
		}
		return checked(pcm);
	}

	/** Confere o que o decodificador devolveu e corta no tempo máximo. */
	static Pcm checked(Pcm pcm) throws IOException {
		if (pcm == null || pcm.channels() < 1 || pcm.channels() > 2 || pcm.rate() < 8_000 || pcm.rate() > 96_000 || pcm.samples().length == 0) {
			throw new IOException("Unsupported tone format");
		}
		int max = MAX_SECONDS * pcm.rate() * pcm.channels();
		if (pcm.samples().length > max) {
			return new Pcm(java.util.Arrays.copyOf(pcm.samples(), max), pcm.channels(), pcm.rate());
		}
		int whole = pcm.samples().length - pcm.samples().length % pcm.channels();
		return whole == pcm.samples().length ? pcm : new Pcm(java.util.Arrays.copyOf(pcm.samples(), whole), pcm.channels(), pcm.rate());
	}

	/** WAV pelo próprio Java: convertido para 16 bits com sinal, little-endian, até o tempo máximo. */
	static Pcm decodeWav(byte[] bytes) throws Exception {
		try (AudioInputStream in = AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes))) {
			AudioFormat src = in.getFormat();
			int channels = src.getChannels();
			float rate = src.getSampleRate();
			if (channels < 1 || channels > 2 || rate < 8_000 || rate > 96_000) {
				throw new IOException("Unsupported WAV format");
			}
			AudioFormat target = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, 16, channels, channels * 2, rate, false);
			try (AudioInputStream pcm = AudioSystem.getAudioInputStream(target, in)) {
				int maxBytes = MAX_SECONDS * (int) rate * channels * 2;
				byte[] raw = pcm.readNBytes(maxBytes);
				short[] samples = new short[raw.length / 2];
				for (int i = 0; i < samples.length; i++) {
					samples[i] = (short) ((raw[2 * i] & 0xFF) | (raw[2 * i + 1] << 8));
				}
				return new Pcm(samples, channels, Math.round(rate));
			}
		}
	}
}
