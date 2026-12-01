package dev.migzu.handyphone.client.os;

import java.awt.image.BufferedImage;
import java.util.function.Consumer;

/**
 * A câmera do aparelho, do ponto de vista do {@link PhoneOS}: um visor e o disparo.
 * Quem implementa (do lado do jogo) captura o que o jogador vê no mundo, sem a
 * interface e sem o celular na frente. O PhoneOS não conhece o Minecraft.
 *
 * <p>Todos os quadros têm a proporção {@link #ASPECT_W}:{@link #ASPECT_H}, a mesma da
 * foto que sai: o que aparece no visor é exatamente o que fica na foto.
 */
public interface PhoneCamera {
	int ASPECT_W = 4, ASPECT_H = 3;

	/** Último quadro do visor, ou null se ainda não chegou nenhum (ou a câmera está desligada). */
	BufferedImage preview();

	/** Liga ou desliga o visor ao vivo; desligado, a captura não custa nada. */
	void setPreviewActive(boolean active);

	/**
	 * Pede uma foto. O resultado volta por {@code result} em qualquer thread: a imagem
	 * em tamanho real da janela, ou null se não foi possível capturar.
	 */
	void shoot(Consumer<BufferedImage> result);

	// ------------------------------------------------------------------ vídeo (1.6)

	/** Proporção do clipe de vídeo (o visor no modo Vídeo usa esta, e o clipe sai sempre 320x180). */
	int VIDEO_W = 16, VIDEO_H = 9;

	/** Visor no modo Vídeo: os quadros do visor passam a ter a proporção do clipe ({@link #VIDEO_W}:{@link #VIDEO_H}). */
	default void setPreviewVideo(boolean video) {
	}

	/** Esta câmera grava vídeo? (Sem jogo por trás, não.) */
	default boolean canRecord() {
		return false;
	}

	/** Começa a gravar um clipe (imagem e som). */
	default void startRecording() {
	}

	/** O clipe chegou perto do teto de bytes: quem grava deve parar. */
	default boolean recordingFull() {
		return false;
	}

	/**
	 * Para de gravar. O resultado (o arquivo HPCLIP, ou null se não deu) volta por {@code result} em outra thread, depois de montar o som
	 * (alguns décimos de segundo).
	 */
	default void stopRecording(Consumer<byte[]> result) {
		result.accept(null);
	}

	/** Usado quando não há jogo por trás (testes fora do Minecraft): nunca tem imagem. */
	PhoneCamera NONE = new PhoneCamera() {
		@Override
		public BufferedImage preview() {
			return null;
		}

		@Override
		public void setPreviewActive(boolean active) {
		}

		@Override
		public void shoot(Consumer<BufferedImage> result) {
			result.accept(null);
		}
	};
}
