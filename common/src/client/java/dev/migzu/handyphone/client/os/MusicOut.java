package dev.migzu.handyphone.client.os;

import java.util.List;

/**
 * A saída de som do app Música (1.7), instalada pela cola ({@link PhoneOS#setMusicOut}): toca um disco do jogo ou um OGG da pasta pelo
 * motor de som do jogo, só para o próprio jogador. Chamada na thread do jogo (o {@link PhoneOS#musicTick} e o app, que pede pela trava
 * do celular e não espera nada pesado: abrir o arquivo e decodificar é da cola, fora da thread de desenho).
 */
public interface MusicOut {
	/** Os discos do jogo desta versão, na ordem do jogo. */
	List<MusicTrack> discs();

	/** Começa a tocar {@code track} a partir de {@code startMs} (para o que tocava antes). */
	void play(MusicTrack track, long startMs);

	void pause();

	void resume();

	void stop();

	/** Onde está a música tocando (ou pausada), em ms. */
	long positionMs();

	/**
	 * Verdadeiro uma vez quando a música chegou ao fim de verdade (o som acabou). Parar por outro motivo (o jogo recarregou os sons, saiu
	 * do mundo) não conta: aí {@link #lost()}.
	 */
	boolean finished();

	/** O som sumiu sem chegar ao fim (recarga de recursos, saída do mundo, arquivo ilegível): o celular para, sem pular de faixa. */
	boolean lost();

	/** Volume do app, 0 a 1 (por cima do volume da categoria "Discos" do jogo). */
	void setVolume(float volume);

	MusicOut NONE = new MusicOut() {
		@Override
		public List<MusicTrack> discs() {
			return List.of();
		}

		@Override
		public void play(MusicTrack track, long startMs) {
		}

		@Override
		public void pause() {
		}

		@Override
		public void resume() {
		}

		@Override
		public void stop() {
		}

		@Override
		public long positionMs() {
			return 0;
		}

		@Override
		public boolean finished() {
			return false;
		}

		@Override
		public boolean lost() {
			return false;
		}

		@Override
		public void setVolume(float volume) {
		}
	};
}
