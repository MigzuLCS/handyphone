package dev.migzu.handyphone.client.os;

import java.awt.image.BufferedImage;

/**
 * Uma música do app Música (1.7): um disco do jogo ({@link #disc}) ou um arquivo OGG da pasta {@code <jogo>/handyphone/music/}.
 *
 * @param id       chave estável: {@code disc:<id do som>} ou {@code file:<nome do arquivo>}
 * @param title    nome mostrado (o do disco, a etiqueta TITLE do arquivo, ou o nome do arquivo sem a extensão)
 * @param artist   autor (pode ser vazio)
 * @param durationMs duração, ou 0 se não se sabe
 * @param cover    capa (a textura do disco, dada pela cola), ou null: o app desenha uma capa com {@link #color}
 * @param color    cor da capa desenhada (RGB)
 */
public record MusicTrack(String id, String title, String artist, long durationMs, BufferedImage cover, int color) {
	public boolean disc() {
		return id.startsWith("disc:");
	}

	/** Nome do arquivo (só para as músicas da pasta). */
	public String fileName() {
		return id.startsWith("file:") ? id.substring(5) : "";
	}
}
