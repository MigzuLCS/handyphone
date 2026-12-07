package dev.migzu.handyphone.client.clip;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.clip.HpClip;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Codifica os quadros de um clipe, um JPEG por quadro (1.6 B; decisão do Migzu: limpo com movimento, ao contrário do H.264 do JCodec),
 * numa thread própria de prioridade mínima. A fila é curta: se a thread atrasar, o quadro novo é descartado (nunca trava o jogo). Os
 * quadros chegam em RGBA de baixo para cima, como a placa de vídeo os lê.
 */
final class ClipEncoder implements Runnable {
	/** Qualidade do JPEG (medido no jogo: ~2,1 MB por 10 s correndo e virando com shader, sem rastros nem manchas). */
	static final float QUALITY = 0.65f, MIN_QUALITY = 0.5f;
	/** Acima disto (média de ~1 s) a qualidade baixa um pouco, para um cenário muito pesado não terminar o clipe antes da hora. */
	static final int HIGH_BYTES_PER_SECOND = 300 * 1024;
	/** Passando disto, o codificador para de aceitar quadros (o clipe termina ali): nunca passa do teto do formato. */
	static final int STOP_BYTES = HpClip.MAX_BYTES - 200 * 1024;
	/** Fila e reserva de buffers: 3 quadros esperando no máximo. */
	private static final int QUEUE = 3;

	private record Raw(byte[] rgba, int timeMs) {
	}

	private static final Raw END = new Raw(new byte[0], -1);

	/** Tamanho do clipe (o que sai) e da leitura da placa (o que entra, um pouco maior se a janela não é 16:9: corta o centro). */
	final int width, height, fps;
	private final int sourceW, sourceH;
	private final ArrayBlockingQueue<Raw> queue = new ArrayBlockingQueue<>(QUEUE);
	private final ArrayBlockingQueue<byte[]> pool = new ArrayBlockingQueue<>(QUEUE + 2);
	private final Thread thread;
	private final List<HpClip.Frame> frames = new ArrayList<>();
	private volatile Throwable failure;
	private volatile boolean full;
	private int lastTimeMs = -1;
	private long totalBytes;
	private double averageBytes = -1;

	// Medição (lidos pelos testes de desempenho).
	volatile long encodeNanos, encoded, droppedQueue;
	volatile float qualityNow = QUALITY;

	ClipEncoder(int sourceW, int sourceH, int width, int height, int fps) {
		this.sourceW = sourceW;
		this.sourceH = sourceH;
		this.width = width;
		this.height = height;
		this.fps = fps;
		for (int i = 0; i < QUEUE + 2; i++) {
			pool.add(new byte[sourceW * sourceH * 4]);
		}
		thread = new Thread(this, "HandyPhone-Clip");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		thread.start();
	}

	/** Um buffer livre para copiar o quadro lido, ou null (todos em uso: o quadro é descartado). */
	byte[] borrow() {
		return pool.poll();
	}

	/** O clipe chegou perto do teto de bytes: a gravação deve parar. */
	boolean full() {
		return full;
	}

	/** Entrega um quadro (buffer de {@link #borrow}); false se a fila está cheia (o buffer volta para a reserva). */
	boolean offer(byte[] rgba, int timeMs) {
		if (full) {
			pool.offer(rgba);
			return false;
		}
		if (queue.offer(new Raw(rgba, timeMs))) {
			return true;
		}
		pool.offer(rgba);
		droppedQueue++;
		return false;
	}

	/** Termina: espera a fila esvaziar e devolve os quadros codificados (ou null se algo deu errado). */
	List<HpClip.Frame> finish() {
		try {
			// Se a thread já morreu com erro, ninguém esvazia a fila: esperar a vaga sem prazo travava o "parar" para sempre.
			if (failure == null && thread.isAlive() && queue.offer(END, 2, TimeUnit.SECONDS)) {
				thread.join(TimeUnit.SECONDS.toMillis(10));
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		if (thread.isAlive() || failure != null) {
			thread.interrupt();
			return null;
		}
		return frames;
	}

	@Override
	public void run() {
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		ImageWriteParam param = writer.getDefaultWriteParam();
		param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
		float quality = QUALITY;
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
		try {
			while (true) {
				Raw raw = queue.take();
				if (raw == END) {
					return;
				}
				java.util.function.Consumer<byte[]> sink = ClipCapture.rawSink;
				if (sink != null) {
					sink.accept(raw.rgba().clone());
				}
				long t0 = System.nanoTime();
				toRgb(raw.rgba(), pixels);
				pool.offer(raw.rgba());
				out.reset();
				param.setCompressionQuality(quality);
				try (MemoryCacheImageOutputStream io = new MemoryCacheImageOutputStream(out)) {
					writer.setOutput(io);
					writer.write(null, new IIOImage(image, null, null), param);
				}
				byte[] bytes = out.toByteArray();
				// Um quadro com o mesmo instante (o jogo travou e recuperou) é descartado: os tempos do clipe são crescentes.
				if (raw.timeMs() > lastTimeMs && !full) {
					frames.add(new HpClip.Frame(bytes, raw.timeMs(), true));
					lastTimeMs = raw.timeMs();
					totalBytes += bytes.length;
					full = totalBytes >= STOP_BYTES;
				}
				double high = (double) HIGH_BYTES_PER_SECOND / fps;
				averageBytes = averageBytes < 0 ? bytes.length : averageBytes * 0.95 + bytes.length * 0.05;
				if (averageBytes > high && quality > MIN_QUALITY) {
					quality = Math.max(MIN_QUALITY, quality - 0.01f);
				} else if (averageBytes < high * 0.8 && quality < QUALITY) {
					quality = Math.min(QUALITY, quality + 0.01f);
				}
				qualityNow = quality;
				encodeNanos += System.nanoTime() - t0;
				encoded++;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Throwable t) {
			failure = t;
			HandyPhoneCore.LOGGER.warn("HandyPhone: video clip encoding failed", t);
		} finally {
			writer.dispose();
		}
	}

	/** RGBA de baixo para cima -> RGB de cima para baixo, cortando o centro. */
	private void toRgb(byte[] rgba, int[] pixels) {
		int w = width, h = height, x0 = (sourceW - w) / 2, y0 = (sourceH - h) / 2;
		for (int row = 0; row < h; row++) {
			int src = ((sourceH - 1 - (y0 + row)) * sourceW + x0) * 4;
			int dst = row * w;
			for (int x = 0; x < w; x++, src += 4) {
				pixels[dst + x] = (rgba[src] & 0xFF) << 16 | (rgba[src + 1] & 0xFF) << 8 | rgba[src + 2] & 0xFF;
			}
		}
	}
}
