package dev.migzu.handyphone.server;

/**
 * De onde vêm os tiles do app Mapa (1.8.1): o squaremap ({@link MapTiles}), o BlueMap ({@link BlueMapTiles}) ou a escolha entre os dois
 * ({@link MapSources}, pela opção {@code mapSource}). Todas entregam o mesmo tile: PNG de 512x512, 1 pixel por bloco no zoom máximo,
 * {@code x = floorDiv(blocoX, 512 << (maxZoom - zoom))}. O celular não sabe qual fonte está em uso.
 */
public interface TileSource {
	/** O servidor tem como entregar algum mapa (o mod da fonte presente e pronto)? */
	boolean installed();

	/** Existe mapa renderizado para essa dimensão ({@code "minecraft:overworld"})? Roda na thread do servidor: só listagem e arquivos pequenos. */
	MapTiles.Info info(String dimension);

	/** O tile, com o carimbo da versão; bytes null quando é igual a {@code have}; null quando não existe. Roda na thread de disco. */
	MapTiles.Tile read(String dimension, int zoom, int x, int z, long have);

	/** A fonte que vai mesmo atender essa dimensão (o pedido aceito na thread do servidor é lido na de disco da mesma fonte). */
	default TileSource sourceFor(String dimension) {
		return this;
	}

	/** Esquece o que sabia (os testes mexem na pasta de tiles). */
	default void forget() {
	}

	/** Chamado de tempos em tempos: solta a memória que ficou parada. */
	default void releaseIdle() {
	}
}
