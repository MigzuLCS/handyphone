package dev.migzu.handyphone.server;

import dev.migzu.handyphone.HandyPhoneCore;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * As duas fontes do app Mapa, escolhidas por dimensão pela opção {@code mapSource}: {@code auto} (o padrão) usa <b>o squaremap
 * primeiro</b> (1.8.2, decisão do Migzu: é melhor para o jeito como o Mapa é usado; na 1.8.1 era o BlueMap) e cai para o BlueMap quando o
 * squaremap não tem tiles para aquela dimensão; {@code bluemap} e {@code squaremap} usam só aquela.
 */
public final class MapSources implements TileSource {
	/** Id de mapa do BlueMap ({@code maps/<id>.conf}): letras, dígitos, {@code _} e {@code -}. */
	private static final Pattern MAP_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

	private final TileSource squaremap, bluemap;
	private final Supplier<String> mode;
	private boolean announced;

	public MapSources(TileSource squaremap, TileSource bluemap, Supplier<String> mode) {
		this.squaremap = squaremap;
		this.bluemap = bluemap;
		this.mode = mode;
	}

	/** Para o jogo: as fontes cujo mod está instalado (a plataforma responde), com a opção da config. */
	public static MapSources forGame(PhonePlatform platform) {
		MapTiles squaremap = MapTiles.forGame(platform.isModLoaded("squaremap"));
		TileSource bluemap = new BlueMapTiles(dimension -> null, () -> false);
		if (platform.isModLoaded("bluemap") || platform.isModLoaded("BlueMap")) {
			Path worldRoot;
			try {
				worldRoot = platform.worldRoot();
			} catch (RuntimeException e) {
				worldRoot = null;
			}
			String mainWorld = worldRoot != null && worldRoot.getFileName() != null ? worldRoot.getFileName().toString() : "";
			Resolver resolver = new Resolver(mainWorld);
			// A API por reflexão custa alguns microssegundos; "está pronto?" vale por 5 s (é perguntado a cada pedido de tile).
			long[] checkedAt = {0};
			boolean[] ready = {false};
			bluemap = new BlueMapTiles(resolver::resolve, () -> {
				long now = System.currentTimeMillis();
				synchronized (checkedAt) {
					if (now - checkedAt[0] > 5_000) {
						checkedAt[0] = now;
						ready[0] = BlueMapLink.snapshot() != null;
					}
					return ready[0];
				}
			});
		}
		return new MapSources(squaremap, bluemap, () -> PhoneService.config().mapSource);
	}

	private String mode() {
		String m = mode.get();
		return "bluemap".equals(m) || "squaremap".equals(m) ? m : "auto";
	}

	@Override
	public TileSource sourceFor(String dimension) {
		switch (mode()) {
			case "bluemap":
				return bluemap;
			case "squaremap":
				return squaremap;
			default:
				// O squaremap sem tiles da dimensão (não instalado, não renderizou) cede ao BlueMap; sem nenhum dos dois, segue o squaremap
				// (o aviso "sem mapa" do celular é o dele).
				if (squaremap.info(dimension).available()) {
					return squaremap;
				}
				return bluemap.info(dimension).available() ? bluemap : squaremap;
		}
	}

	@Override
	public boolean installed() {
		switch (mode()) {
			case "bluemap":
				return bluemap.installed();
			case "squaremap":
				return squaremap.installed();
			default:
				return bluemap.installed() || squaremap.installed();
		}
	}

	@Override
	public MapTiles.Info info(String dimension) {
		return sourceFor(dimension).info(dimension);
	}

	@Override
	public MapTiles.Tile read(String dimension, int zoom, int x, int z, long have) {
		return sourceFor(dimension).read(dimension, zoom, x, z, have);
	}

	@Override
	public void forget() {
		squaremap.forget();
		bluemap.forget();
	}

	@Override
	public void releaseIdle() {
		squaremap.releaseIdle();
		bluemap.releaseIdle();
		// Uma vez, quando o BlueMap fica pronto: o log diz ao dono qual mapa vale para o mundo principal (sem esperar alguém abrir o Mapa).
		if (!announced && !"squaremap".equals(mode()) && bluemap.installed()
			&& ("bluemap".equals(mode()) || !squaremap.info("minecraft:overworld").available())) {
			announced = true;
			bluemap.info("minecraft:overworld");
		}
	}

	/**
	 * Dimensão -> pasta do mapa do BlueMap. Na ordem: a opção {@code bluemapMaps} ({@code {"minecraft:the_nether": "world_the_nether"}});
	 * senão os mapas cujo mundo é {@code <pasta>#<dimensão>}; com vários mundos para a mesma dimensão (multimundo no Paper), o da pasta do
	 * mundo principal; com vários mapas do mesmo mundo (um de cavernas, por exemplo), o menor {@code sorting}, depois o id.
	 * Só contam mapas com pasta no disco (o armazenamento SQL não tem).
	 */
	static final class Resolver {
		private final String mainWorld;
		/** Último log por dimensão (só repete quando a escolha muda). */
		private final Map<String, String> lastLog = new java.util.HashMap<>();

		Resolver(String mainWorld) {
			this.mainWorld = mainWorld;
		}

		Path resolve(String dimension) {
			BlueMapLink.Snapshot snapshot = BlueMapLink.snapshot();
			if (snapshot == null) {
				return null;
			}
			Map<String, String> overrides = PhoneService.config().bluemapMaps;
			Path chosen = choose(dimension, snapshot.mapsRoot(), snapshot.maps(), overrides, mainWorld);
			String log = dimension + " -> " + (chosen != null ? chosen : "none") + " " + snapshot.maps();
			synchronized (this) {
				if (!log.equals(lastLog.get(dimension)) && (lastLog.containsKey(dimension) || lastLog.size() < 64)) {
					lastLog.put(dimension, log);
					HandyPhoneCore.LOGGER.info("HandyPhone: BlueMap map for {}: {} (BlueMap maps: {})", dimension,
						chosen != null ? chosen : "none, using squaremap if available", describe(snapshot.maps()));
				}
			}
			return chosen;
		}

		private static String describe(List<BlueMapLink.MapEntry> maps) {
			List<String> out = new ArrayList<>();
			for (BlueMapLink.MapEntry m : maps) {
				out.add(m.mapId() + "=" + m.worldId());
			}
			return String.join(", ", out);
		}
	}

	/** A parte pura do {@link Resolver} (testes). */
	static Path choose(String dimension, Path mapsRoot, List<BlueMapLink.MapEntry> maps, Map<String, String> overrides, String mainWorld) {
		if (mapsRoot == null || dimension == null) {
			return null;
		}
		Path root = mapsRoot.toAbsolutePath().normalize();
		String forced = overrides != null ? overrides.get(dimension) : null;
		if (forced != null) {
			return mapDir(root, forced);
		}
		String suffix = "#" + dimension;
		List<BlueMapLink.MapEntry> matches = new ArrayList<>();
		for (BlueMapLink.MapEntry m : maps) {
			if (m.worldId() != null && m.worldId().endsWith(suffix) && mapDir(root, m.mapId()) != null) {
				matches.add(m);
			}
		}
		long worlds = matches.stream().map(BlueMapLink.MapEntry::worldId).distinct().count();
		if (worlds > 1) {
			List<BlueMapLink.MapEntry> main = new ArrayList<>();
			for (BlueMapLink.MapEntry m : matches) {
				if (Objects.equals(worldFolderName(m.worldId(), suffix), mainWorld)) {
					main.add(m);
				}
			}
			if (main.stream().map(BlueMapLink.MapEntry::worldId).distinct().count() != 1) {
				// Vários mundos e nenhum (ou mais de um) é o principal: melhor sem mapa do que o mapa de outro mundo.
				return null;
			}
			matches = main;
		}
		// O "sorting" lido uma vez por mapa (dentro do comparador ele releria o settings.json a cada comparação).
		Map<String, Integer> sorting = new HashMap<>();
		for (BlueMapLink.MapEntry m : matches) {
			sorting.put(m.mapId(), BlueMapTiles.sortingOf(mapDir(root, m.mapId())));
		}
		return matches.stream()
			.min(Comparator.comparingInt((BlueMapLink.MapEntry m) -> sorting.get(m.mapId()))
				.thenComparing(BlueMapLink.MapEntry::mapId))
			.map(m -> mapDir(root, m.mapId()))
			.orElse(null);
	}

	/** A última pasta de ids como {@code world#minecraft:overworld} ({@code ./world}, {@code /srv/mc/world}). */
	private static String worldFolderName(String worldId, String suffix) {
		String folder = worldId.substring(0, worldId.length() - suffix.length()).replace('\\', '/');
		while (folder.endsWith("/")) {
			folder = folder.substring(0, folder.length() - 1);
		}
		int slash = folder.lastIndexOf('/');
		return slash >= 0 ? folder.substring(slash + 1) : folder;
	}

	/** {@code <maps>/<id>} se o id é válido e a pasta existe (sem links), senão null. */
	private static Path mapDir(Path root, String id) {
		if (id == null || !MAP_ID.matcher(id).matches()) {
			return null;
		}
		Path dir = root.resolve(id).normalize();
		return dir.startsWith(root) && !dir.equals(root) && Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) ? dir : null;
	}
}
