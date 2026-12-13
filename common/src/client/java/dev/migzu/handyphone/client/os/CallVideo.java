package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.photo.PhotoCodec;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * O vídeo da videochamada (1.8) no celular: decodifica os quadros que chegam (só o mais novo de cada pessoa; os atrasados são
 * jogados fora) e monta TODOS os vídeos à vista, o dos outros e o próprio, numa imagem só (o "atlas"), na thread {@code HandyPhone-Video}.
 * A tela da ligação diz onde fica cada quadro ({@link #layout}); o atlas sai pelo vidro como o clipe ({@link PhoneOS.VideoSurface}), numa
 * textura só, subida no máximo {@link #MAX_FPS} vezes por segundo, qualquer que seja o número de pessoas (a medição mostrou que subir 7
 * texturas separadas custava ~10x mais na thread de render).
 *
 * <p>Os bytes vêm de outro jogador pelo servidor: decodificados com as defesas de sempre ({@link PhotoCodec#decodeStored}). Nada do
 * Minecraft aqui.
 */
public final class CallVideo {
	/** Composições por segundo no máximo (o vídeo mais rápido manda 15). */
	static final int MAX_FPS = 15;
	/** Pixels do atlas por ponto da face (240 px de largura para os ~190 pontos da tela: um quadro de 240x135 sai 1:1). */
	static final float ATLAS_SCALE = 1.26f;
	/** Id do vídeo da chamada no vidro: nunca o de um clipe (ids de clipe são positivos). */
	static final long SURFACE_ID = -8;

	/** Um quadro na tela da ligação: de quem (vazio = o próprio), onde (pixels do atlas) e se é espelhado. */
	record Tile(String number, int x, int y, int w, int h, boolean mirror) {
	}

	private final Object lock = new Object();
	private final Map<String, byte[]> pendingJpeg = new HashMap<>();
	private final Map<String, BufferedImage> decoded = new HashMap<>();
	private BufferedImage self;
	private boolean selfNew;
	private List<Tile> tiles = List.of();
	private int atlasW, atlasH;
	private boolean layoutChanged;
	private volatile BufferedImage atlas;
	private Thread worker;
	private boolean running;
	/** Medição: quadros decodificados, composições e o tempo delas. */
	public volatile long decodes, decodeNanos, composes, composeNanos, droppedLate;

	/** Um quadro de outra pessoa chegou (thread do jogo; nada pesado aqui). */
	public void offer(String number, byte[] jpeg) {
		synchronized (lock) {
			if (pendingJpeg.put(number, jpeg) != null) {
				droppedLate++;
			}
			ensureWorker();
			lock.notifyAll();
		}
	}

	/** O próprio quadro da câmera (para o quadrinho), já no tamanho que vai para os outros. O chamador não mexe mais na imagem. */
	public void offerSelf(BufferedImage frame) {
		synchronized (lock) {
			self = frame;
			selfNew = true;
			ensureWorker();
			lock.notifyAll();
		}
	}

	/** Onde cada quadro fica no atlas, e o tamanho dele (chamado pela tela da ligação a cada desenho; só muda algo se mudou). */
	void layout(int w, int h, List<Tile> next) {
		synchronized (lock) {
			if (w != atlasW || h != atlasH || !next.equals(tiles)) {
				atlasW = w;
				atlasH = h;
				tiles = List.copyOf(next);
				layoutChanged = true;
				ensureWorker();
				lock.notifyAll();
			}
		}
	}

	/** O atlas mais recente (uma imagem nova a cada composição: quem lê compara pela identidade), ou null. */
	BufferedImage atlas() {
		return atlas;
	}

	/** Já há quadro de {@code number}? (vazio = o próprio) */
	boolean hasFrame(String number) {
		synchronized (lock) {
			return number.isEmpty() ? self != null : decoded.containsKey(number);
		}
	}

	/** Larga o vídeo de quem não está mais com a câmera ligada. */
	void retain(java.util.Set<String> numbers, boolean keepSelf) {
		synchronized (lock) {
			decoded.keySet().retainAll(numbers);
			pendingJpeg.keySet().retainAll(numbers);
			if (!keepSelf) {
				self = null;
			}
			layoutChanged = true;
			lock.notifyAll();
		}
	}

	/** Fim da chamada: tudo some e a thread para. */
	void clear() {
		synchronized (lock) {
			pendingJpeg.clear();
			decoded.clear();
			self = null;
			tiles = List.of();
			atlas = null;
			running = false;
			lock.notifyAll();
		}
	}

	private void ensureWorker() {
		if (running && worker != null && worker.isAlive()) {
			return;
		}
		running = true;
		worker = new Thread(this::loop, "HandyPhone-Video");
		worker.setDaemon(true);
		worker.start();
	}

	private void loop() {
		long lastCompose = 0;
		long idleSince = System.nanoTime();
		try {
			while (true) {
				Map<String, byte[]> jobs;
				BufferedImage selfFrame;
				List<Tile> layout;
				int w, h;
				boolean changed;
				synchronized (lock) {
					while (running && pendingJpeg.isEmpty() && !selfNew && !layoutChanged) {
						lock.wait(500);
						if (System.nanoTime() - idleSince > 5_000_000_000L) {
							// Cinco segundos sem nada: a thread sai (volta no próximo quadro).
							running = false;
						}
					}
					if (!running) {
						return;
					}
					jobs = new HashMap<>(pendingJpeg);
					pendingJpeg.clear();
					selfFrame = self;
					changed = selfNew || layoutChanged || !jobs.isEmpty();
					selfNew = false;
					layoutChanged = false;
					layout = tiles;
					w = atlasW;
					h = atlasH;
				}
				idleSince = System.nanoTime();
				for (Map.Entry<String, byte[]> job : jobs.entrySet()) {
					long t0 = System.nanoTime();
					try {
						BufferedImage img = PhotoCodec.decodeStored(job.getValue());
						synchronized (lock) {
							decoded.put(job.getKey(), img);
						}
						decodes++;
					} catch (PhotoCodec.PhotoException | RuntimeException e) {
						// Quadro estragado: fica o anterior.
					}
					decodeNanos += System.nanoTime() - t0;
				}
				if (!changed || w <= 0 || h <= 0) {
					continue;
				}
				// No máximo MAX_FPS composições por segundo: o que chegar no intervalo entra na próxima.
				long wait = lastCompose + 1_000_000_000L / MAX_FPS - System.nanoTime();
				if (wait > 0) {
					Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
				}
				long t0 = System.nanoTime();
				Map<String, BufferedImage> frames;
				synchronized (lock) {
					frames = new HashMap<>(decoded);
					selfFrame = self;
				}
				atlas = compose(w, h, layout, frames, selfFrame);
				lastCompose = System.nanoTime();
				composeNanos += lastCompose - t0;
				composes++;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			synchronized (lock) {
				running = false;
			}
		}
	}

	/** Desenha os quadros no atlas (cobrindo cada lugar, cortando o centro); lugar sem quadro fica escuro (a tela escreve por cima). */
	static BufferedImage compose(int w, int h, List<Tile> layout, Map<String, BufferedImage> frames, BufferedImage self) {
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setColor(new Color(0x101317));
		g.fillRect(0, 0, w, h);
		for (Tile tile : layout) {
			BufferedImage frame = tile.number().isEmpty() ? self : frames.get(tile.number());
			if (frame == null) {
				g.setColor(new Color(0x1E232B));
				g.fillRect(tile.x(), tile.y(), tile.w(), tile.h());
				continue;
			}
			float scale = Math.max((float) tile.w() / frame.getWidth(), (float) tile.h() / frame.getHeight());
			int sw = Math.round(tile.w() / scale), sh = Math.round(tile.h() / scale);
			int sx = (frame.getWidth() - sw) / 2, sy = (frame.getHeight() - sh) / 2;
			if (tile.mirror()) {
				g.drawImage(frame, tile.x() + tile.w(), tile.y(), tile.x(), tile.y() + tile.h(), sx, sy, sx + sw, sy + sh, null);
			} else {
				g.drawImage(frame, tile.x(), tile.y(), tile.x() + tile.w(), tile.y() + tile.h(), sx, sy, sx + sw, sy + sh, null);
			}
		}
		g.dispose();
		return out;
	}

	/**
	 * Onde ficam os vídeos dos outros numa área de {@code w}x{@code h} pixels: um sozinho ocupa tudo; dois, um em cima do outro; de três
	 * a quatro, 2x2; cinco ou seis, 2x3; sete ou oito, 2x4. Espaço de {@code gap} pixels entre eles.
	 */
	static List<int[]> grid(int count, int w, int h, int gap) {
		List<int[]> out = new ArrayList<>();
		if (count <= 0) {
			return out;
		}
		int cols = count <= 2 ? 1 : 2;
		int rows = (count + cols - 1) / cols;
		int cw = (w - gap * (cols - 1)) / cols, ch = (h - gap * (rows - 1)) / rows;
		for (int i = 0; i < count; i++) {
			int r = i / cols, c = i % cols;
			int x = c * (cw + gap), y = r * (ch + gap);
			// Última linha com um só, no meio.
			if (cols == 2 && r == rows - 1 && count % 2 == 1) {
				x = (w - cw) / 2;
			}
			out.add(new int[] {x, y, cw, ch});
		}
		return out;
	}
}
