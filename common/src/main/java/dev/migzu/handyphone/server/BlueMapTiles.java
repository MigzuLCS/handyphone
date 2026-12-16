package dev.migzu.handyphone.server;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

/**
 * Lê os tiles "lowres" que o BlueMap já gravou e os remonta no formato do squaremap (1.8.1); o HandyPhone <b>não renderiza terreno</b>.
 * Medição e formato: {@code docs/planos/bluemap-medicao.md}.
 *
 * <p>Formato do BlueMap (igual do 5.3 ao 5.31, {@code LowresTile}): em {@code <maps>/<mapa>/tiles/<lod>/x<..>/z<..>.png}, PNG de (T+1) x 2(T+1),
 * T = {@code lowres.tileSize} (500). Metade de cima: cor da coluna (alpha 0 = não renderizado). Metade de baixo: altura em 16 bits com sinal
 * em {@code B + G*256}. LOD n: cada pixel = {@code lodFactor^(n-1)} blocos (1, 5, 25). A célula (cx, cz) começa no bloco (cx*T*p, cz*T*p).
 *
 * <p>O tile pedido (512x512, {@code 1 << (MAX_ZOOM - zoom)} blocos por pixel) usa o LOD de pixel mais próximo, com média quando reduz e
 * vizinho mais próximo quando amplia. O BlueMap não grava sombra: o relevo é calculado aqui, da altura, na grade do próprio LOD (sem listras
 * quando a saída amplia o LOD 2).
 *
 * <p><b>Segurança</b> (as regras do {@link MapTiles}): o cliente só manda números; a pasta do mapa vem do BlueMap ou da config, o caminho é
 * montado aqui e conferido para não sair dela, sem seguir links; o PNG de origem tem tamanho máximo e o cabeçalho é conferido (largura e
 * altura exatas) <b>antes</b> de decodificar; no máximo {@link #MAX_CELLS} células por pedido. Arquivo ilegível (o BlueMap antigo não grava de
 * forma atômica) vira "sem célula": um buraco passageiro, nunca um erro.
 */
public final class BlueMapTiles implements TileSource {
	/** Zoom máximo fixo (o squaremap também usa 3 por padrão): zoom 3 = 1 bloco por pixel, zoom 0 = 8. */
	public static final int MAX_ZOOM = 3;
	/** Teto de células lidas para um tile; com o LOD mais próximo o pior caso dos padrões é 9. */
	static final int MAX_CELLS = 16;
	/** PNG de origem maior que isto é recusado (um lowres de 501x1002 cheio fica em 100–170 KB). */
	static final long MAX_CELL_FILE = 4L * 1024 * 1024;
	private static final long INFO_TTL_MS = 30_000;
	private static final long OUT_CACHE_BYTES = 16L * 1024 * 1024;
	private static final long CELL_CACHE_BYTES = 24L * 1024 * 1024;
	private static final long CELL_IDLE_MS = 60_000;
	/** Marca no carimbo: um carimbo do BlueMap nunca é igual a um do squaremap. */
	private static final long STAMP_SALT = 0x426C75654D6170L;

	/** Configuração lowres de um mapa ({@code settings.json}). */
	record Lowres(int tileSize, int lodFactor, int lodCount) {
		static final Lowres DEFAULT = new Lowres(500, 5, 3);

		/** Blocos por pixel do LOD. */
		int blocksPerPixel(int lod) {
			int p = 1;
			for (int i = 1; i < lod; i++) {
				p *= lodFactor;
			}
			return p;
		}

		/** O LOD cujo pixel está mais perto (em escala logarítmica) de {@code bpp}; no empate, o mais fino. */
		int nearestLod(int bpp) {
			int best = 1;
			double bestDist = Double.MAX_VALUE;
			for (int lod = 1; lod <= lodCount; lod++) {
				double dist = Math.abs(Math.log((double) bpp / blocksPerPixel(lod)));
				if (dist < bestDist - 1e-9) {
					best = lod;
					bestDist = dist;
				}
			}
			return best;
		}
	}

	private record MapState(Path dir, Lowres lowres, MapTiles.Info info, long expires) {
	}

	private record OutTile(long stamp, byte[] bytes) {
	}

	/** Uma célula decodificada: cor ARGB e altura, (T+1) x (T+1). */
	private record Cell(long modified, long size, int[] color, short[] height) {
		long bytes() {
			return color.length * 4L + height.length * 2L + 64;
		}
	}

	private final Function<String, Path> mapDir;
	private final BooleanSupplier installed;
	private final LongSupplier clock;
	private final Map<String, MapState> states = new LinkedHashMap<>();
	private final Map<String, OutTile> out = new LinkedHashMap<>(16, 0.75f, true);
	private final Map<Path, Cell> cells = new LinkedHashMap<>(16, 0.75f, true);
	private long outBytes, cellBytes, lastRead;
	/** Contadores para os testes. */
	int decodes, renders;

	/**
	 * @param mapDir    dimensão → pasta do mapa do BlueMap ({@code <maps>/<id>}), ou null se nenhum mapa serve; pode ser lenta (API do BlueMap),
	 *                  é chamada só quando o {@link #info} vence (30 s)
	 * @param installed o BlueMap está pronto?
	 */
	public BlueMapTiles(Function<String, Path> mapDir, BooleanSupplier installed) {
		this(mapDir, installed, System::currentTimeMillis);
	}

	BlueMapTiles(Function<String, Path> mapDir, BooleanSupplier installed, LongSupplier clock) {
		this.mapDir = mapDir;
		this.installed = installed;
		this.clock = clock;
	}

	@Override
	public boolean installed() {
		return installed.getAsBoolean();
	}

	@Override
	public MapTiles.Info info(String dimension) {
		return state(dimension).info;
	}

	private MapState state(String dimension) {
		long now = clock.getAsLong();
		synchronized (this) {
			MapState cached = states.get(dimension);
			if (cached != null && cached.expires > now) {
				return cached;
			}
		}
		MapState state = scan(dimension, now + INFO_TTL_MS);
		synchronized (this) {
			states.put(dimension, state);
			while (states.size() > 32) {
				states.remove(states.keySet().iterator().next());
			}
		}
		return state;
	}

	private MapState scan(String dimension, long expires) {
		MapState none = new MapState(null, null, new MapTiles.Info(false, -1, MapTiles.SOURCE_BLUEMAP), expires);
		if (dimension == null || dimension.isEmpty() || dimension.length() > 100 || !installed()) {
			return none;
		}
		Path dir;
		try {
			dir = mapDir.apply(dimension);
		} catch (RuntimeException e) {
			return none;
		}
		if (dir == null) {
			return none;
		}
		try {
			dir = dir.toAbsolutePath().normalize();
			if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
				return none;
			}
			Lowres lowres = readSettings(dir);
			if (lowres == null || !hasEntries(dir.resolve("tiles").resolve("1"))) {
				return none;
			}
			return new MapState(dir, lowres, new MapTiles.Info(true, MAX_ZOOM, MapTiles.SOURCE_BLUEMAP), expires);
		} catch (RuntimeException e) {
			return none;
		}
	}

	private static boolean hasEntries(Path dir) {
		if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			return false;
		}
		try (Stream<Path> children = Files.list(dir)) {
			return children.findAny().isPresent();
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/** {@code lowres} do {@code settings.json} do mapa; sem o arquivo, os padrões; valores fora da faixa = mapa recusado (nada de adivinhar). */
	static Lowres readSettings(Path dir) {
		Path file = dir.resolve("settings.json");
		try {
			BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!attrs.isRegularFile() || attrs.size() > 1024 * 1024) {
				return null;
			}
			JsonElement root = JsonParser.parseString(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
			JsonObject lowres = root.isJsonObject() && root.getAsJsonObject().get("lowres") instanceof JsonObject o ? o : null;
			if (lowres == null) {
				return Lowres.DEFAULT;
			}
			int tile = tileSizeOf(lowres.get("tileSize")), factor = intOr(lowres, "lodFactor", 5), count = intOr(lowres, "lodCount", 3);
			if (tile < 32 || tile > 1024 || factor < 2 || factor > 16 || count < 1 || count > 6) {
				return null;
			}
			Lowres parsed = new Lowres(tile, factor, count);
			// Um tile do celular que precisasse de mais de MAX_CELLS células nunca sairia: o mapa pareceria disponível e ficaria vazio
			// (e o "auto" não passaria para o squaremap). Recusado aqui, o mapa fica indisponível.
			return worstCells(parsed) <= MAX_CELLS ? parsed : null;
		} catch (java.nio.file.NoSuchFileException e) {
			return Lowres.DEFAULT;
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	/** O maior número de células que um tile do celular pede com estes valores, em todos os zooms (alinhamentos variados). */
	static int worstCells(Lowres lowres) {
		int worst = 0;
		for (int zoom = 0; zoom <= MAX_ZOOM; zoom++) {
			for (int x = -7; x <= 7; x++) {
				worst = Math.max(worst, plan(lowres, zoom, x, x * 3 + 1).count());
			}
		}
		return worst;
	}

	/** {@code tileSize}: o BlueMap grava {@code [500, 500]} (x, z); só tiles quadrados servem. Número solto também vale. */
	private static int tileSizeOf(JsonElement e) {
		try {
			if (e == null) {
				return 500;
			}
			if (e.isJsonArray() && e.getAsJsonArray().size() == 2) {
				int x = e.getAsJsonArray().get(0).getAsInt(), z = e.getAsJsonArray().get(1).getAsInt();
				return x == z ? x : -1;
			}
			return e.isJsonPrimitive() ? e.getAsInt() : -1;
		} catch (RuntimeException ex) {
			return -1;
		}
	}

	private static int intOr(JsonObject o, String key, int fallback) {
		JsonElement e = o.get(key);
		try {
			return e != null && e.isJsonPrimitive() ? e.getAsInt() : fallback;
		} catch (RuntimeException ex) {
			return -1;
		}
	}

	/** Número do mapa ordenado pelo BlueMap ({@code sorting} do {@code settings.json}); sem o campo, 0. */
	static int sortingOf(Path dir) {
		try {
			Path file = dir.resolve("settings.json");
			BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!attrs.isRegularFile() || attrs.size() > 1024 * 1024) {
				return 0;
			}
			JsonElement root = JsonParser.parseString(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
			JsonElement sorting = root.isJsonObject() ? root.getAsJsonObject().get("sorting") : null;
			return sorting != null && sorting.isJsonPrimitive() ? sorting.getAsInt() : 0;
		} catch (IOException | RuntimeException e) {
			return 0;
		}
	}

	@Override
	public synchronized void forget() {
		states.clear();
		out.clear();
		cells.clear();
		outBytes = cellBytes = 0;
	}

	@Override
	public synchronized void releaseIdle() {
		if (!cells.isEmpty() && clock.getAsLong() - lastRead > CELL_IDLE_MS) {
			cells.clear();
			cellBytes = 0;
		}
	}

	/** {@code <lod>/x<..>/z<..>.png}: uma pasta por dígito, o último dígito vira o arquivo ({@code FileGridStorage.getItemPath} do BlueMap). */
	static Path itemPath(Path tiles, int lod, int x, int z) {
		String enc = "x" + x + "z" + z;
		List<String> parts = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		for (int i = 0; i < enc.length(); i++) {
			char c = enc.charAt(i);
			cur.append(c);
			if (c >= '0' && c <= '9') {
				parts.add(cur.toString());
				cur.setLength(0);
			}
		}
		parts.set(parts.size() - 1, parts.get(parts.size() - 1) + ".png");
		Path p = tiles.resolve(Integer.toString(lod));
		for (String s : parts) {
			p = p.resolve(s);
		}
		return p;
	}

	/** As células que um tile toca, já com a borda de um pixel do relevo. */
	record Plan(int lod, int srcBpp, int ratio, int cx0, int cz0, int cx1, int cz1) {
		int count() {
			return (cx1 - cx0 + 1) * (cz1 - cz0 + 1);
		}
	}

	static Plan plan(Lowres lowres, int zoom, int x, int z) {
		int bpp = 1 << (MAX_ZOOM - zoom);
		int lod = lowres.nearestLod(bpp);
		int srcBpp = lowres.blocksPerPixel(lod);
		int ratio = Math.max(1, Math.round((float) bpp / srcBpp));
		long originX = (long) x * MapTiles.TILE_SIZE * bpp, originZ = (long) z * MapTiles.TILE_SIZE * bpp;
		long t = lowres.tileSize;
		// Amostras de -1 (a vizinha do relevo) até a última; mais um pixel de origem para o vizinho de noroeste do relevo.
		long sx0 = Math.floorDiv(originX - bpp, srcBpp) - 1, sz0 = Math.floorDiv(originZ - bpp, srcBpp) - 1;
		long sx1 = Math.floorDiv(originX + (long) (MapTiles.TILE_SIZE - 1) * bpp, srcBpp) + ratio - 1;
		long sz1 = Math.floorDiv(originZ + (long) (MapTiles.TILE_SIZE - 1) * bpp, srcBpp) + ratio - 1;
		return new Plan(lod, srcBpp, ratio, (int) Math.floorDiv(sx0, t), (int) Math.floorDiv(sz0, t), (int) Math.floorDiv(sx1, t), (int) Math.floorDiv(sz1, t));
	}

	@Override
	public MapTiles.Tile read(String dimension, int zoom, int x, int z, long have) {
		MapState state = state(dimension);
		if (!state.info.available() || state.dir == null || !MapTiles.inRange(MAX_ZOOM, zoom, x, z)) {
			return null;
		}
		Lowres lowres = state.lowres;
		Plan plan = plan(lowres, zoom, x, z);
		if (plan.count() > MAX_CELLS) {
			return null;
		}
		Path tiles = state.dir.resolve("tiles");
		// Carimbo só com o que o disco diz (sem decodificar): toda célula tocada, inclusive as que faltam (uma célula nova muda o carimbo).
		long stamp = STAMP_SALT * 31 + plan.lod;
		Map<Long, Path> files = new LinkedHashMap<>();
		Map<Path, long[]> stats = new LinkedHashMap<>();
		boolean anyFile = false;
		for (int cz = plan.cz0; cz <= plan.cz1; cz++) {
			for (int cx = plan.cx0; cx <= plan.cx1; cx++) {
				Path file = itemPath(tiles, plan.lod, cx, cz).normalize();
				long modified = 0, size = -1;
				if (file.startsWith(tiles)) {
					try {
						BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
						if (attrs.isRegularFile() && attrs.size() <= MAX_CELL_FILE) {
							modified = attrs.lastModifiedTime().toMillis();
							size = attrs.size();
							anyFile = true;
							files.put(cellKey(cx, cz), file);
							stats.put(file, new long[] {modified, size});
						}
					} catch (IOException | RuntimeException e) {
						// sem a célula
					}
				}
				stamp = stamp * 31 + modified;
				stamp = stamp * 31 + size;
			}
		}
		if (stamp == 0) {
			stamp = 1;
		}
		if (!anyFile) {
			return null;
		}
		if (have != 0 && have == stamp) {
			return new MapTiles.Tile(stamp, null);
		}
		String key = state.dir + "|" + zoom + "/" + x + "_" + z;
		synchronized (this) {
			lastRead = clock.getAsLong();
			OutTile hit = out.get(key);
			if (hit != null && hit.stamp == stamp) {
				return hit.bytes != null ? new MapTiles.Tile(stamp, hit.bytes) : null;
			}
		}
		Map<Long, Cell> loaded = new LinkedHashMap<>();
		for (Map.Entry<Long, Path> e : files.entrySet()) {
			long[] st = stats.get(e.getValue());
			Cell cell = cell(tiles, e.getValue(), st[0], st[1], lowres.tileSize);
			if (cell != null) {
				loaded.put(e.getKey(), cell);
			}
		}
		byte[] bytes = loaded.isEmpty() ? null : render(loaded, lowres.tileSize, plan, zoom, x, z);
		synchronized (this) {
			OutTile old = out.put(key, new OutTile(stamp, bytes));
			outBytes += (bytes != null ? bytes.length : 0) - (old != null && old.bytes != null ? old.bytes.length : 0);
			var it = out.entrySet().iterator();
			while (outBytes > OUT_CACHE_BYTES && it.hasNext()) {
				OutTile gone = it.next().getValue();
				outBytes -= gone.bytes != null ? gone.bytes.length : 0;
				it.remove();
			}
		}
		return bytes != null ? new MapTiles.Tile(stamp, bytes) : null;
	}

	private static long cellKey(int cx, int cz) {
		return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
	}

	/** A célula decodificada (do cache, se o arquivo não mudou), ou null se ilegível ou com o tamanho errado. */
	private Cell cell(Path tiles, Path file, long modified, long size, int tileSize) {
		synchronized (this) {
			Cell hit = cells.get(file);
			if (hit != null && hit.modified == modified && hit.size == size) {
				return hit;
			}
		}
		Cell cell = linkFree(tiles, file) ? decode(file, tileSize, modified, size) : null;
		if (cell == null) {
			return null;
		}
		synchronized (this) {
			decodes++;
			Cell old = cells.put(file, cell);
			cellBytes += cell.bytes() - (old != null ? old.bytes() : 0);
			var it = cells.entrySet().iterator();
			while (cellBytes > CELL_CACHE_BYTES && cells.size() > 1 && it.hasNext()) {
				Map.Entry<Path, Cell> eldest = it.next();
				if (eldest.getKey().equals(file)) {
					continue;
				}
				cellBytes -= eldest.getValue().bytes();
				it.remove();
			}
		}
		return cell;
	}

	/** Nenhuma pasta entre {@code tiles} e o arquivo é um link (o {@code NOFOLLOW_LINKS} só vale para o último nome). */
	static boolean linkFree(Path tiles, Path file) {
		for (Path p = file.getParent(); p != null && !p.equals(tiles); p = p.getParent()) {
			if (Files.isSymbolicLink(p)) {
				return false;
			}
		}
		return true;
	}

	/** Lê no máximo {@code max + 1} bytes, sem seguir link no último nome (o tamanho do disco pode ter mudado desde a conferência). */
	private static byte[] readBounded(Path file, long max) throws IOException {
		try (java.io.InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buf = new byte[16384];
			int n;
			while ((n = in.read(buf)) > 0) {
				out.write(buf, 0, n);
				if (out.size() > max) {
					break;
				}
			}
			return out.toByteArray();
		}
	}

	static Cell decode(Path file, int tileSize, long modified, long size) {
		try {
			byte[] bytes = readBounded(file, MAX_CELL_FILE);
			int w = tileSize + 1;
			if (bytes.length > MAX_CELL_FILE || !pngSize(bytes, w, 2 * w)) {
				return null;
			}
			BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
			if (img == null || img.getWidth() != w || img.getHeight() != 2 * w) {
				return null;
			}
			int[] argb = img.getRGB(0, 0, w, 2 * w, null, 0, w);
			int[] color = new int[w * w];
			short[] height = new short[w * w];
			System.arraycopy(argb, 0, color, 0, w * w);
			for (int i = 0; i < w * w; i++) {
				height[i] = (short) (argb[w * w + i] & 0xFFFF);
			}
			return new Cell(modified, size, color, height);
		} catch (IOException | RuntimeException | OutOfMemoryError e) {
			return null;
		}
	}

	/** Assinatura de PNG e IHDR com exatamente essa largura e altura (nada de "bomba" de imagem). */
	static boolean pngSize(byte[] b, int width, int height) {
		if (b.length < 33 || (b[0] & 0xFF) != 0x89 || b[1] != 'P' || b[2] != 'N' || b[3] != 'G' || b[4] != 0x0D || b[5] != 0x0A || b[6] != 0x1A || b[7] != 0x0A) {
			return false;
		}
		if (b[12] != 'I' || b[13] != 'H' || b[14] != 'D' || b[15] != 'R') {
			return false;
		}
		return u32(b, 16) == width && u32(b, 20) == height;
	}

	private static long u32(byte[] b, int at) {
		return ((b[at] & 0xFFL) << 24) | ((b[at + 1] & 0xFFL) << 16) | ((b[at + 2] & 0xFFL) << 8) | (b[at + 3] & 0xFFL);
	}

	/** Monta o PNG de 512x512; null se nada da área foi renderizado. */
	private byte[] render(Map<Long, Cell> loaded, int tileSize, Plan plan, int zoom, int x, int z) {
		synchronized (this) {
			renders++;
		}
		final int size = MapTiles.TILE_SIZE;
		int bpp = 1 << (MAX_ZOOM - zoom), srcBpp = plan.srcBpp, ratio = plan.ratio;
		long originX = (long) x * size * bpp, originZ = (long) z * size * bpp;
		int[] argb = new int[size * size];
		boolean any = false;
		Sampler s = new Sampler(loaded, tileSize);
		for (int pz = 0; pz < size; pz++) {
			long sz = Math.floorDiv(originZ + (long) pz * bpp, srcBpp);
			for (int px = 0; px < size; px++) {
				long sx = Math.floorDiv(originX + (long) px * bpp, srcBpp);
				int a = 0, n = 0;
				double r = 0, g = 0, b = 0;
				for (int dz = 0; dz < ratio; dz++) {
					for (int dx = 0; dx < ratio; dx++) {
						n++;
						int p = s.color(sx + dx, sz + dz);
						int pa = p >>> 24;
						if (pa == 0) {
							continue;
						}
						double k = s.shade(sx + dx, sz + dz, srcBpp);
						a += pa;
						r += ((p >> 16) & 255) * k * pa;
						g += ((p >> 8) & 255) * k * pa;
						b += (p & 255) * k * pa;
					}
				}
				if (a > 0) {
					any = true;
					argb[pz * size + px] = (Math.min(255, a / n) << 24) | (clamp(r / a) << 16) | (clamp(g / a) << 8) | clamp(b / a);
				}
			}
		}
		if (!any) {
			return null;
		}
		try {
			BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
			img.setRGB(0, 0, size, size, argb, 0, size);
			ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * 1024);
			ImageIO.write(img, "png", bytes);
			byte[] result = bytes.toByteArray();
			return result.length <= MapTiles.MAX_TILE_BYTES ? result : null;
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	private static int clamp(double v) {
		return v <= 0 ? 0 : v >= 255 ? 255 : (int) v;
	}

	/** Leitura de pixels de origem (cor e altura) atravessando as células. */
	private static final class Sampler {
		private final Map<Long, Cell> cells;
		private final int tile;
		private long lastKey = Long.MIN_VALUE;
		private Cell last;

		Sampler(Map<Long, Cell> cells, int tile) {
			this.cells = cells;
			this.tile = tile;
		}

		private Cell at(long sx, long sz) {
			long key = cellKey((int) Math.floorDiv(sx, (long) tile), (int) Math.floorDiv(sz, (long) tile));
			if (key != lastKey) {
				lastKey = key;
				last = cells.get(key);
			}
			return last;
		}

		private int index(long sx, long sz) {
			return (int) (Math.floorMod(sz, (long) tile) * (tile + 1) + Math.floorMod(sx, (long) tile));
		}

		int color(long sx, long sz) {
			Cell c = at(sx, sz);
			return c == null ? 0 : c.color[index(sx, sz)];
		}

		/** Altura, ou {@code Integer.MIN_VALUE} se o pixel não foi renderizado. */
		int height(long sx, long sz) {
			Cell c = at(sx, sz);
			if (c == null) {
				return Integer.MIN_VALUE;
			}
			int i = index(sx, sz);
			return (c.color[i] >>> 24) == 0 ? Integer.MIN_VALUE : c.height[i];
		}

		/** Relevo: luz de noroeste, pela diferença de altura para o pixel de noroeste, por bloco (igual em todo LOD). */
		double shade(long sx, long sz, int srcBpp) {
			int h0 = height(sx, sz), h1 = height(sx - 1, sz - 1);
			if (h0 == Integer.MIN_VALUE || h1 == Integer.MIN_VALUE) {
				return 1;
			}
			return Math.max(0.65, Math.min(1.25, 1 + 0.12 * (h0 - h1) / (double) srcBpp));
		}
	}
}
