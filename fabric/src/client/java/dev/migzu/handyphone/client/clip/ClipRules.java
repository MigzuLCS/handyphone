package dev.migzu.handyphone.client.clip;

import dev.migzu.handyphone.net.PhonePayloads;
import java.util.List;

/**
 * O que o servidor diz sobre clipes ({@code clip_gallery}, 1.6): sem esse pacote (servidor antigo, ou sem servidor) não há modo Vídeo.
 * Lido de qualquer thread.
 */
public final class ClipRules {
	private static volatile PhonePayloads.ClipGallery current;

	private ClipRules() {
	}

	public static void apply(PhonePayloads.ClipGallery gallery) {
		current = gallery;
	}

	/** Ao sair do servidor. */
	public static void clear() {
		current = null;
	}

	/** O servidor aceita clipes? */
	public static boolean enabled() {
		PhonePayloads.ClipGallery g = current;
		return g != null && g.enabled();
	}

	/** Duração máxima, em segundos (0 = sem clipes). */
	public static int maxSeconds() {
		PhonePayloads.ClipGallery g = current;
		return g != null && g.enabled() ? g.maxSeconds() : 0;
	}

	/** O servidor deixa gravar vozes (conveniência: quem obedece é o celular). */
	public static boolean voice() {
		PhonePayloads.ClipGallery g = current;
		return g != null && g.voice();
	}

	public static boolean gifs() {
		PhonePayloads.ClipGallery g = current;
		return g != null && g.gifs();
	}

	public static List<PhonePayloads.ClipEntry> clips() {
		PhonePayloads.ClipGallery g = current;
		return g != null ? g.clips() : List.of();
	}
}
