package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.net.PhonePayloads;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A parte da câmera da videochamada (1.8) que não depende do jogo: recebe o quadro cru lido da placa (RGBA, já reduzido), corta o centro no
 * tamanho que o servidor pediu e o codifica em JPEG numa thread própria ({@code HandyPhone-VideoCall}; só o quadro mais novo: se ela
 * atrasar, os do meio são pulados). A qualidade começa em 0,65 e desce se o quadro passar do teto de KB/s do servidor (ou do tamanho
 * máximo de um pacote). Cada versão do jogo só faz a leitura da placa e entrega aqui; o envio volta por {@link Sink}.
 */
public final class VideoCallEncoder {
	private static final Logger LOGGER = LoggerFactory.getLogger("HandyPhone");
	public static final float QUALITY = 0.65f, MIN_QUALITY = 0.3f;

	/** Chamado na thread do codificador com o JPEG pronto; quem implementa passa para a thread do jogo e manda. */
	public interface Sink {
		void send(long call, int seq, byte[] jpeg);
	}

	private final Sink sink;
	private final Object lock = new Object();
	private byte[] pending, spare;
	private int pendingW, pendingH, pendingOutW, pendingOutH;
	private boolean pendingBottomUp, pendingDoll;
	// O boneco mais novo (câmera da frente): RGBA com alfa, do tamanho do quadro, de baixo para cima.
	private byte[] doll;
	private int dollW, dollH;
	private long pendingCall;
	private Thread worker;
	private int seq;

	/** Lidos pelo codificador a cada quadro (o tick do cliente atualiza). */
	public volatile int fps = PhonePayloads.VIDEO_FPS, maxKBps = 160;
	public volatile PhoneOS os;

	// Medição.
	public volatile long encoded, encodeNanos, skipped;
	public volatile float qualityNow = QUALITY;

	public VideoCallEncoder(Sink sink) {
		this.sink = sink;
	}

	/** Um buffer para a próxima leitura (reaproveita o último que o codificador largou). */
	public byte[] buffer(int bytes) {
		synchronized (lock) {
			byte[] dst = spare != null && spare.length == bytes ? spare : new byte[bytes];
			spare = null;
			return dst;
		}
	}

	/**
	 * Um quadro lido: {@code rgba} tem {@code w}x{@code h} pixels (de baixo para cima se {@code bottomUp}, como o OpenGL lê); sai cortado no
	 * centro em {@code ow}x{@code oh} (exatamente: o servidor recusa quadro maior que o pedido).
	 */
	public void submit(byte[] rgba, int w, int h, int ow, int oh, boolean bottomUp, long call) {
		submit(rgba, w, h, ow, oh, bottomUp, call, false);
	}

	/**
	 * Como {@link #submit(byte[], int, int, int, int, boolean, long)}; com {@code withDoll}, o quadro vira o fundo borrado e o boneco mais
	 * novo ({@link #offerDoll}) vai por cima (a câmera da frente).
	 */
	public void submit(byte[] rgba, int w, int h, int ow, int oh, boolean bottomUp, long call, boolean withDoll) {
		synchronized (lock) {
			pendingDoll = withDoll;
			if (!withDoll) {
				// Câmera de trás: o boneco guardado envelhece; ao voltar para a frente, espera um novo (senão sairia a pose antiga).
				doll = null;
			}
			if (pending != null) {
				skipped++;
				spare = pending;
			}
			pending = rgba;
			pendingW = w;
			pendingH = h;
			pendingOutW = ow;
			pendingOutH = oh;
			pendingBottomUp = bottomUp;
			pendingCall = call;
			if (worker == null || !worker.isAlive()) {
				worker = new Thread(this::encodeLoop, "HandyPhone-VideoCall");
				worker.setDaemon(true);
				worker.start();
			}
			lock.notifyAll();
		}
	}

	/** O boneco desenhado fora da tela (RGBA com alfa pré-multiplicado, de baixo para cima, {@code w}x{@code h}); fica o mais novo. */
	public void offerDoll(byte[] rgba, int w, int h) {
		synchronized (lock) {
			doll = rgba;
			dollW = w;
			dollH = h;
		}
	}

	private void encodeLoop() {
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		ImageWriteParam param = writer.getDefaultWriteParam();
		param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
		ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
		float quality = QUALITY;
		double average = -1;
		try {
			while (true) {
				byte[] rgba;
				int w, h, ow, oh;
				boolean bottomUp, withDoll;
				byte[] dollNow;
				int dw, dh;
				long callId;
				synchronized (lock) {
					long deadline = System.nanoTime() + 5_000_000_000L;
					while (pending == null) {
						long left = deadline - System.nanoTime();
						if (left <= 0) {
							// Cinco segundos sem quadro: a thread sai (volta no próximo).
							worker = null;
							return;
						}
						lock.wait(Math.max(1, left / 1_000_000L));
					}
					rgba = pending;
					pending = null;
					w = pendingW;
					h = pendingH;
					ow = pendingOutW;
					oh = pendingOutH;
					bottomUp = pendingBottomUp;
					withDoll = pendingDoll;
					dollNow = doll;
					dw = dollW;
					dh = dollH;
					callId = pendingCall;
				}
				if (!withDoll || dollNow != null) {
					dollWaitSince = 0;
				} else if (dollWaitSince == 0 || System.nanoTime() - dollWaitSince < DOLL_WAIT_NANOS) {
					// O boneco ainda não chegou (primeiro quadro da câmera da frente; a leitura dele é um quadro atrasada): sem ele o
					// quadro sairia só com o fundo borrado. Pula este; se ele não vier em meio segundo, manda o fundo mesmo.
					if (dollWaitSince == 0) {
						dollWaitSince = System.nanoTime();
					}
					synchronized (lock) {
						if (spare == null) {
							spare = rgba;
						}
					}
					skipped++;
					continue;
				}
				long t0 = System.nanoTime();
				BufferedImage image = new BufferedImage(ow, oh, BufferedImage.TYPE_INT_RGB);
				toRgb(rgba, w, h, bottomUp, ((DataBufferInt) image.getRaster().getDataBuffer()).getData(), ow, oh);
				if (withDoll) {
					image = blur(image);
					if (dollNow != null) {
						overlayDoll(((DataBufferInt) image.getRaster().getDataBuffer()).getData(), ow, oh, dollNow, dw, dh);
					}
				}
				synchronized (lock) {
					if (spare == null) {
						spare = rgba;
					}
				}
				byte[] jpeg = null;
				for (float q = quality; q >= MIN_QUALITY - 1e-3f; q -= 0.15f) {
					out.reset();
					param.setCompressionQuality(q);
					try (MemoryCacheImageOutputStream io = new MemoryCacheImageOutputStream(out)) {
						writer.setOutput(io);
						writer.write(null, new IIOImage(image, null, null), param);
					}
					if (out.size() <= PhonePayloads.MAX_VIDEO_FRAME) {
						jpeg = out.toByteArray();
						break;
					}
				}
				encodeNanos += System.nanoTime() - t0;
				PhoneOS phone = os;
				if (phone != null) {
					phone.offerSelfVideo(image);
				}
				if (jpeg == null) {
					skipped++;
					continue;
				}
				encoded++;
				// Qualidade que cabe no teto do servidor (com folga de 15%).
				int rate = Math.max(1, fps);
				double budget = Math.max(16, maxKBps) * 1024.0 / rate * 0.85;
				average = average < 0 ? jpeg.length : average * 0.9 + jpeg.length * 0.1;
				if (average > budget && quality > MIN_QUALITY) {
					quality = Math.max(MIN_QUALITY, quality - 0.02f);
				} else if (average < budget * 0.75 && quality < QUALITY) {
					quality = Math.min(QUALITY, quality + 0.01f);
				}
				qualityNow = quality;
				sink.send(callId, ++seq, jpeg);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Throwable t) {
			LOGGER.warn("HandyPhone: video call encoding failed", t);
		} finally {
			writer.dispose();
			synchronized (lock) {
				if (worker == Thread.currentThread()) {
					worker = null;
				}
			}
		}
	}

	/** RGBA -> RGB de cima para baixo, cortando o centro em {@code ow}x{@code oh}. */
	static void toRgb(byte[] rgba, int sw, int sh, boolean bottomUp, int[] pixels, int ow, int oh) {
		int x0 = (sw - ow) / 2, y0 = (sh - oh) / 2;
		for (int row = 0; row < oh; row++) {
			int line = bottomUp ? sh - 1 - (y0 + row) : y0 + row;
			int src = (line * sw + x0) * 4;
			int dst = row * ow;
			for (int x = 0; x < ow; x++, src += 4) {
				pixels[dst + x] = (rgba[src] & 0xFF) << 16 | (rgba[src + 1] & 0xFF) << 8 | rgba[src + 2] & 0xFF;
			}
		}
	}

	/**
	 * Borrão leve do fundo do boneco: reduz a 1/{@value #BLUR_DIV} e amplia de volta, em dois passos (sem convolução por quadro). Era 1/8
	 * até 2026-12-12; o Migzu achou borrado demais (o fundo deve ser reconhecível, o boneco em destaque).
	 */
	static BufferedImage blur(BufferedImage src) {
		int w = src.getWidth(), h = src.getHeight();
		BufferedImage small = scaled(scaled(src, Math.max(2, w / 2), Math.max(2, h / 2)), Math.max(2, w / BLUR_DIV), Math.max(2, h / BLUR_DIV));
		return scaled(scaled(small, Math.max(2, w / 2), Math.max(2, h / 2)), w, h);
	}

	static final int BLUR_DIV = 4;
	static final long DOLL_WAIT_NANOS = 500_000_000L;
	/** Desde quando a câmera da frente espera o boneco (só na thread do codificador; 0 = não espera). */
	private long dollWaitSince;

	private static BufferedImage scaled(BufferedImage src, int w, int h) {
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = out.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(src, 0, 0, w, h, null);
		g.dispose();
		return out;
	}

	/** Põe o boneco (alfa pré-multiplicado, de baixo para cima) por cima do fundo, centrado; sem escala se os tamanhos batem. */
	static void overlayDoll(int[] pixels, int ow, int oh, byte[] doll, int dw, int dh) {
		int x0 = (ow - dw) / 2, y0 = (oh - dh) / 2;
		for (int row = 0; row < dh; row++) {
			int y = y0 + row;
			if (y < 0 || y >= oh) {
				continue;
			}
			int src = (dh - 1 - row) * dw * 4;
			for (int col = 0; col < dw; col++, src += 4) {
				int x = x0 + col;
				int a = doll[src + 3] & 0xFF;
				if (a == 0 || x < 0 || x >= ow) {
					continue;
				}
				int i = y * ow + x;
				int bg = pixels[i], inv = 255 - a;
				int r = Math.min(255, (doll[src] & 0xFF) + ((bg >> 16 & 0xFF) * inv + 127) / 255);
				int gr = Math.min(255, (doll[src + 1] & 0xFF) + ((bg >> 8 & 0xFF) * inv + 127) / 255);
				int b = Math.min(255, (doll[src + 2] & 0xFF) + ((bg & 0xFF) * inv + 127) / 255);
				pixels[i] = r << 16 | gr << 8 | b;
			}
		}
	}

	/** Tamanho da redução na placa: cobre {@code w}x{@code h} mantendo a proporção da janela ({@code [texW, texH]}). */
	public static int[] reducedSize(int sourceWidth, int sourceHeight, int w, int h) {
		float scale = Math.max((float) w / sourceWidth, (float) h / sourceHeight);
		return new int[] {Math.max(w, Math.round(sourceWidth * scale)), Math.max(h, Math.round(sourceHeight * scale))};
	}
}
