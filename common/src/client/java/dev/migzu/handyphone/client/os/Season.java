package dev.migzu.handyphone.client.os;

import java.time.LocalDate;

/**
 * Época do ano no computador do jogador (1.5): o enfeite de Natal só aparece em dezembro e some sozinho em janeiro, sem atualizar o
 * mod. A propriedade de sistema {@code handyphone.season} força: {@code christmas} (ver o enfeite fora de dezembro) ou {@code off}
 * (os testes usam {@code off}, para as capturas e as comparações de pixel não mudarem em dezembro).
 */
final class Season {
	private Season() {
	}

	static final String PROPERTY = "handyphone.season";

	/** A regra pura: dezembro inteiro, de 1/12 a 31/12. */
	static boolean isChristmas(LocalDate date) {
		return date.getMonthValue() == 12;
	}

	/** Hoje, com a propriedade de sistema por cima. */
	static boolean christmasNow() {
		String forced = System.getProperty(PROPERTY, "");
		if (forced.equals("christmas")) {
			return true;
		}
		if (forced.equals("off")) {
			return false;
		}
		return isChristmas(LocalDate.now());
	}
}
