package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.clip.ClipValidator;
import dev.migzu.handyphone.clip.HpClip;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.w3c.dom.Node;

/**
 * Um GIF animado do computador vira um clipe sem som (1.6 D), no mesmo formato da Câmera: 20 quadros por segundo, um JPEG por quadro, no
 * formato do próprio GIF (sem barras; pedido do Migzu), cabendo em 320x320 (um GIF 16:9 sai 320x180 como os da Câmera, um quadrado
 * 320x320, um em pé 180x320); o player e o scroll.in seguem o formato do clipe. Branco onde o GIF é transparente. Os quadros são compostos aqui (posição, descarte "nenhum", "fundo" e "anterior"), porque o leitor do Java
 * entrega cada quadro solto. Atraso de 0 ou 1 centésimo vira 100 ms, como nos navegadores. Passando do limite de tempo do servidor, só o
 * começo entra.
 *
 * <p>O arquivo é tratado como hostil: tamanho do arquivo, da tela lógica e de cada quadro conferidos pelo cabeçalho antes de o leitor alocar
 * qualquer coisa, teto de quadros, prazo total, e o resultado passa no {@link ClipValidator} antes de qualquer envio. Roda fora da trava do
 * celular.
 */
final class GifClip {
	/** Caixa em que o clipe cabe (o lado maior vira 320). */
	static final int BOX = 320, FPS = 20, STEP_MS = 1000 / FPS;
	/** Maior lado e área da tela lógica (e de cada quadro) aceitos: o quadro composto fica na memória (4 MP = 16 MB, mais a cópia do "anterior"). */
	static final int MAX_SIDE = 4096;
	static final long MAX_PIXELS = 4_000_000L;
	/** Quadros do GIF lidos no máximo (um GIF com milhares de quadros minúsculos não prende a thread). */
	static final int MAX_SOURCE_FRAMES = 3000;
	/** Prazo para a conversão inteira (todas as tentativas de qualidade). */
	static final long DEADLINE_NANOS = 20_000_000_000L;
	/** Qualidades tentadas, da melhor para a menor, até caber; na menor, o que não couber é cortado no fim. */
	private static final float[] QUALITIES = {0.8f, 0.65f, 0.5f, 0.35f};
	/** Folga para o cabeçalho e o índice do clipe. */
	private static final int BUDGET = HpClip.MAX_BYTES - 64 * 1024;
	/** Um quadro parado mais que isto é repetido (o formato exige um quadro a cada 5 s no máximo). */
	private static final int REPEAT_MS = 4000;

	/** Um GIF convertido: o arquivo do clipe, o primeiro quadro (para a confirmação), a duração e se o GIF passou do limite (cortado). */
	record Result(byte[] clip, BufferedImage preview, int durationMs, boolean cut) {
	}

	/** O GIF não virou clipe; {@code key} é o motivo ({@code handyphone.gif.reason.*}). */
	static final class GifException extends Exception {
		final String key;

		GifException(String key) {
			super(key);
			this.key = key;
		}
	}

	private GifClip() {
	}

	/** Começa com a assinatura de GIF? */
	static boolean isGif(byte[] b) {
		return b != null && b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8' && (b[4] == '7' || b[4] == '9') && b[5] == 'a';
	}

	/** O arquivo começa com a assinatura de GIF? (lê só 6 bytes; erro = não) */
	static boolean isGif(Path file) {
		try (var in = Files.newInputStream(file)) {
			return isGif(in.readNBytes(6));
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/**
	 * Converte. Devolve null se o GIF tem um quadro só (é uma imagem parada: segue como foto).
	 *
	 * @param maxMs o limite de tempo do clipe (o do servidor)
	 */
	static Result convert(byte[] gif, int maxMs) throws GifException {
		long start = System.nanoTime();
		try {
			if (!isGif(gif) || gif.length < 13) {
				throw new GifException("handyphone.gif.reason.unreadable");
			}
			if (gif.length > dev.migzu.handyphone.photo.PhotoCodec.MAX_IMPORT_FILE_BYTES) {
				throw new GifException("handyphone.gif.reason.too_big");
			}
			int screenW = (gif[6] & 0xFF) | (gif[7] & 0xFF) << 8, screenH = (gif[8] & 0xFF) | (gif[9] & 0xFF) << 8;
			if (screenW < 1 || screenH < 1 || screenW > MAX_SIDE || screenH > MAX_SIDE || (long) screenW * screenH > MAX_PIXELS) {
				throw new GifException("handyphone.gif.reason.too_big");
			}
			int limit = Math.max(STEP_MS * 2, Math.min(maxMs, HpClip.MAX_DURATION_MS));
			for (float quality : QUALITIES) {
				boolean last = quality == QUALITIES[QUALITIES.length - 1];
				Result r = pass(gif, screenW, screenH, limit, quality, last, start);
				if (r == SINGLE) {
					return null;
				}
				if (r != null) {
					ClipValidator.validate(r.clip());
					return r;
				}
			}
			throw new GifException("handyphone.gif.reason.too_heavy");
		} catch (GifException e) {
			throw e;
		} catch (ClipValidator.ClipException e) {
			throw new GifException("handyphone.gif.reason.unreadable");
		} catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
			throw new GifException("handyphone.gif.reason.unreadable");
		}
	}

	private static final Result SINGLE = new Result(new byte[0], null, 0, false);

	/** Uma passada com uma qualidade: null se não coube (e não é a última), {@link #SINGLE} se o GIF tem um quadro só. */
	private static Result pass(byte[] gif, int screenW, int screenH, int limit, float quality, boolean last, long start)
		throws IOException, GifException {
		Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
		if (!readers.hasNext()) {
			throw new GifException("handyphone.gif.reason.unreadable");
		}
		ImageReader reader = readers.next();
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(gif))) {
			reader.setInput(in, false, false);
			ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(quality);

			BufferedImage canvas = new BufferedImage(screenW, screenH, BufferedImage.TYPE_INT_ARGB);
			BufferedImage previous = null;
			// O formato do GIF, cabendo em 320x320; lados pares e de pelo menos 16 (o formato do clipe exige).
			float scale = Math.min((float) BOX / screenW, (float) BOX / screenH);
			int fw = even(screenW * scale), fh = even(screenH * scale);
			int fx = 0, fy = 0;
			BufferedImage out = new BufferedImage(fw, fh, BufferedImage.TYPE_INT_RGB);

			List<HpClip.Frame> frames = new ArrayList<>();
			ByteArrayOutputStream bytes = new ByteArrayOutputStream(32 * 1024);
			BufferedImage preview = null;
			long total = 0;
			int time = 0, nextGrid = 0, lastEmit = -1;
			boolean cut = false, budgetCut = false;
			int index = 0;
			for (; index < MAX_SOURCE_FRAMES; index++) {
				if (System.nanoTime() - start > DEADLINE_NANOS) {
					throw new GifException("handyphone.gif.reason.too_slow");
				}
				if (time >= limit) {
					cut |= hasFrame(reader, index);
					break;
				}
				int w, h;
				Node meta;
				BufferedImage piece;
				try {
					w = reader.getWidth(index);
					h = reader.getHeight(index);
					if (w < 1 || h < 1 || w > MAX_SIDE || h > MAX_SIDE || (long) w * h > MAX_PIXELS) {
						throw new GifException("handyphone.gif.reason.too_big");
					}
					meta = tree(reader.getImageMetadata(index));
					piece = reader.read(index);
				} catch (IndexOutOfBoundsException e) {
					break;
				} catch (IOException e) {
					// Arquivo cortado no meio: fica o que deu para ler (o primeiro quadro tem de existir).
					if (index == 0) {
						throw e;
					}
					break;
				}
				Node descriptor = child(meta, "ImageDescriptor"), control = child(meta, "GraphicControlExtension");
				int left = intAttr(descriptor, "imageLeftPosition"), top = intAttr(descriptor, "imageTopPosition");
				String disposal = control == null ? "none" : attr(control, "disposalMethod");
				int delayCs = control == null ? 0 : intAttr(control, "delayTime");
				int delay = delayCs <= 1 ? 100 : delayCs * 10;
				if ("restoreToPrevious".equals(disposal)) {
					previous = copy(canvas, previous);
				}
				Graphics2D g = canvas.createGraphics();
				g.drawImage(piece, left, top, null);
				g.dispose();

				// Os instantes da grade de 50 ms em que este quadro aparece: um JPEG na primeira, repetido se ficar parado muito tempo.
				int end = Math.min(time + delay, limit);
				byte[] jpeg = null;
				while (nextGrid < end && !budgetCut) {
					if (jpeg == null) {
						Graphics2D o = out.createGraphics();
						o.setColor(Color.WHITE);
						o.fillRect(fx, fy, fw, fh);
						o.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
						o.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
						o.drawImage(downscale(canvas, fw, fh), fx, fy, fw, fh, null);
						o.dispose();
						if (preview == null) {
							preview = copy(out, null);
						}
						bytes.reset();
						try (MemoryCacheImageOutputStream io = new MemoryCacheImageOutputStream(bytes)) {
							writer.setOutput(io);
							writer.write(null, new IIOImage(out, null, null), param);
						}
						jpeg = bytes.toByteArray();
						if (jpeg.length > HpClip.MAX_FRAME_BYTES) {
							if (!last) {
								return null;
							}
							throw new GifException("handyphone.gif.reason.too_heavy");
						}
					}
					if (total + jpeg.length > BUDGET) {
						if (!last) {
							return null;
						}
						budgetCut = true;
						cut = true;
						break;
					}
					frames.add(new HpClip.Frame(jpeg, nextGrid, true));
					total += jpeg.length;
					lastEmit = nextGrid;
					// Parado: o próximo quadro (repetido) só daqui a REPEAT_MS, se o GIF ainda estiver neste quadro.
					int repeatAt = lastEmit + REPEAT_MS;
					int gridAfter = (end + STEP_MS - 1) / STEP_MS * STEP_MS;
					nextGrid = repeatAt < end ? repeatAt : Math.max(nextGrid + STEP_MS, gridAfter);
				}
				if (budgetCut) {
					time = lastEmit + STEP_MS;
					break;
				}
				if (time + delay > limit) {
					cut = true;
				}
				time += delay;
				// Descarte deste quadro, antes do próximo.
				if ("restoreToBackgroundColor".equals(disposal)) {
					Graphics2D c = canvas.createGraphics();
					c.setComposite(AlphaComposite.Clear);
					c.fillRect(left, top, w, h);
					c.dispose();
				} else if ("restoreToPrevious".equals(disposal) && previous != null) {
					copy(previous, canvas);
				}
			}
			if (index >= MAX_SOURCE_FRAMES && hasFrame(reader, index)) {
				cut = true;
			}
			// Um quadro só no GIF (mesmo parado por muito tempo, que repete o quadro no clipe) = imagem parada.
			if (index <= 1 && !cut) {
				return SINGLE;
			}
			if (frames.isEmpty()) {
				throw new GifException("handyphone.gif.reason.unreadable");
			}
			int duration = Math.max(lastEmit + STEP_MS, Math.min(time, limit));
			byte[] clip = HpClip.write(fw, fh, FPS, duration, frames, 0, 0, List.of());
			return new Result(clip, preview, duration, cut);
		} finally {
			reader.dispose();
			writer.dispose();
		}
	}

	private static int even(float side) {
		int v = Math.round(side / 2f) * 2;
		return Math.max(HpClip.MIN_SIDE, Math.min(BOX, v));
	}

	private static boolean hasFrame(ImageReader reader, int index) {
		try {
			reader.getWidth(index);
			return true;
		} catch (IOException | IndexOutOfBoundsException e) {
			return false;
		}
	}

	/** Reduz pela metade até chegar perto do tamanho final (uma redução direta de uma imagem grande sai serrilhada). */
	private static BufferedImage downscale(BufferedImage img, int w, int h) {
		BufferedImage cur = img;
		while (cur.getWidth() / 2 >= w && cur.getHeight() / 2 >= h) {
			BufferedImage half = new BufferedImage(Math.max(1, cur.getWidth() / 2), Math.max(1, cur.getHeight() / 2), BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = half.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(cur, 0, 0, half.getWidth(), half.getHeight(), null);
			g.dispose();
			cur = half;
		}
		return cur;
	}

	/** Copia {@code src} para {@code dst} (criado se null, do mesmo tamanho), substituindo tudo, transparência inclusive. */
	private static BufferedImage copy(BufferedImage src, BufferedImage dst) {
		if (dst == null || dst.getWidth() != src.getWidth() || dst.getHeight() != src.getHeight()) {
			dst = new BufferedImage(src.getWidth(), src.getHeight(), src.getType() == BufferedImage.TYPE_INT_RGB ? BufferedImage.TYPE_INT_RGB
				: BufferedImage.TYPE_INT_ARGB);
		}
		Graphics2D g = dst.createGraphics();
		g.setComposite(AlphaComposite.Src);
		g.drawImage(src, 0, 0, null);
		g.dispose();
		return dst;
	}

	private static Node tree(IIOMetadata meta) {
		return meta.getAsTree("javax_imageio_gif_image_1.0");
	}

	private static Node child(Node parent, String name) {
		for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
			if (name.equals(n.getNodeName())) {
				return n;
			}
		}
		return null;
	}

	private static String attr(Node node, String name) {
		Node a = node == null || node.getAttributes() == null ? null : node.getAttributes().getNamedItem(name);
		return a == null ? "" : a.getNodeValue();
	}

	private static int intAttr(Node node, String name) {
		try {
			return Integer.parseInt(attr(node, name));
		} catch (NumberFormatException e) {
			return 0;
		}
	}
}
