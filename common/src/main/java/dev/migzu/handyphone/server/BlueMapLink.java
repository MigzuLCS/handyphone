package dev.migzu.handyphone.server;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * A ÚNICA classe que toca a API do BlueMap (1.8.1), como o {@link SquaremapLink}. Por <b>reflexão</b>: a API não entra em
 * nenhum {@code build.gradle} e nenhuma classe do BlueMap é resolvida se ele não estiver instalado. Só cinco chamadas, estáveis da API
 * 2.x (BlueMap 5.3 a 5.31): {@code BlueMapAPI.getInstance()}, {@code getWebApp().getWebRoot()}, {@code getMaps()},
 * {@code BlueMapMap.getId()} e {@code getWorld().getId()} (o id do mundo é {@code <pasta>#<dimensão>}, {@code World.id} do BlueMap).
 * A API só serve para descobrir os mapas; os tiles são lidos do disco ({@link BlueMapTiles}).
 * Qualquer falha (BlueMap ainda subindo, versão diferente) vira "sem mapa", nunca um erro.
 */
final class BlueMapLink {
	/** Um mapa do BlueMap: o id dele e o id do mundo ({@code world#minecraft:overworld}). */
	record MapEntry(String mapId, String worldId) {
	}

	/** Os mapas e a pasta {@code <web>/maps}, ou null se o BlueMap não está pronto. */
	record Snapshot(Path mapsRoot, List<MapEntry> maps) {
	}

	private BlueMapLink() {
	}

	private static Class<?> api() throws ClassNotFoundException {
		return Class.forName("de.bluecolored.bluemap.api.BlueMapAPI", false, BlueMapLink.class.getClassLoader());
	}

	static Snapshot snapshot() {
		try {
			ClassLoader loader = BlueMapLink.class.getClassLoader();
			Class<?> apiClass = api();
			Object optional = apiClass.getMethod("getInstance").invoke(null);
			if (!(optional instanceof Optional<?> opt) || opt.isEmpty()) {
				return null;
			}
			Object instance = opt.get();
			Object webApp = apiClass.getMethod("getWebApp").invoke(instance);
			Class<?> webAppClass = Class.forName("de.bluecolored.bluemap.api.WebApp", false, loader);
			Object webRoot = webAppClass.getMethod("getWebRoot").invoke(webApp);
			if (!(webRoot instanceof Path root)) {
				return null;
			}
			Class<?> mapClass = Class.forName("de.bluecolored.bluemap.api.BlueMapMap", false, loader);
			Class<?> worldClass = Class.forName("de.bluecolored.bluemap.api.BlueMapWorld", false, loader);
			Method mapId = mapClass.getMethod("getId"), mapWorld = mapClass.getMethod("getWorld"), worldId = worldClass.getMethod("getId");
			Object maps = apiClass.getMethod("getMaps").invoke(instance);
			List<MapEntry> list = new ArrayList<>();
			if (maps instanceof Collection<?> collection) {
				for (Object map : collection) {
					try {
						Object id = mapId.invoke(map);
						Object world = mapWorld.invoke(map);
						Object wid = world != null ? worldId.invoke(world) : null;
						if (id instanceof String s && wid instanceof String w) {
							list.add(new MapEntry(s, w));
						}
					} catch (ReflectiveOperationException | RuntimeException e) {
						// um mapa estranho não derruba os outros
					}
				}
			}
			return new Snapshot(root.resolve("maps"), List.copyOf(list));
		} catch (Throwable t) {
			return null;
		}
	}
}
