package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.clip.HpClip;

/**
 * O som de um clipe tocando (1.6 C), do ponto de vista do {@link PhoneOS}: quem implementa (do lado do jogo) decodifica o Opus e toca pelo
 * motor de som do jogo. O PhoneOS não conhece o Minecraft.
 */
public interface ClipAudio {
	/** Começa a tocar o som do clipe a partir de {@code fromMs} (o que tocava antes para). */
	void play(byte[] clip, HpClip.Index index, long fromMs);

	/** Para o som. */
	void stop();

	/** Em que ponto do clipe (ms) está o som que se ouve agora, ou −1 se ainda não começou (ou não há som tocando). */
	long positionMs();

	/** Sem jogo por trás (testes): sem som; o vídeo anda pelo relógio do celular. */
	ClipAudio NONE = new ClipAudio() {
		@Override
		public void play(byte[] clip, HpClip.Index index, long fromMs) {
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
