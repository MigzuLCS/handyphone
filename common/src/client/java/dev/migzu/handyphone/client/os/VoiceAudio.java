package dev.migzu.handyphone.client.os;

/**
 * O som de uma mensagem de voz tocando (1.7), do ponto de vista do {@link PhoneOS}: o lado do jogo toca o PCM pelo motor de som (como o
 * dos clipes). O PhoneOS já entrega o som decodificado e, em 1,5x ou 2x, já acelerado.
 */
public interface VoiceAudio {
	/** Toca PCM mono a 48 kHz desde o começo (o que tocava antes para). */
	void play(short[] pcm);

	void stop();

	/** Quanto do som entregue já se ouviu (ms), ou −1 se ainda não começou ou não há som tocando. */
	long positionMs();

	/** Sem jogo (testes): sem som; o tempo anda pelo relógio do celular. */
	VoiceAudio NONE = new VoiceAudio() {
		@Override
		public void play(short[] pcm) {
		}

		@Override
		public void stop() {
		}

		@Override
		public long positionMs() {
			return -1;
		}
	};
}
