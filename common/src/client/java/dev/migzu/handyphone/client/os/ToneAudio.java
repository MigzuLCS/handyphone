package dev.migzu.handyphone.client.os;

/**
 * Um toque deste computador tocando (1.7, {@link LocalTones}): o lado do jogo toca o PCM pelo motor de som, na categoria e no volume
 * dos outros sons do celular.
 */
public interface ToneAudio {
	/** Toca desde o começo (o que tocava antes para); {@code loop} = recomeça no fim até {@link #stop()} (o toque de uma ligação). */
	void play(LocalTones.Pcm pcm, boolean loop);

	void stop();

	/** Ainda está tocando (falso depois do fim de um toque sem laço). */
	boolean playing();

	/** Sem jogo (testes): sem som. */
	ToneAudio NONE = new ToneAudio() {
		@Override
		public void play(LocalTones.Pcm pcm, boolean loop) {
		}

		@Override
		public void stop() {
		}

		@Override
		public boolean playing() {
			return false;
		}
	};
}
