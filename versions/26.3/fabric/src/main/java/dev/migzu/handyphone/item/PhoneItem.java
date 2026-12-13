package dev.migzu.handyphone.item;

import net.minecraft.world.item.Item;

/**
 * O item do celular continua registrado só pela compatibilidade com a 1.7 (ver {@code HandyPhone.PHONE}); desde a 1.8 não aparece
 * na aba criativa e não serve para nada (todo jogador tem celular, puxado pela tecla). Sai de vez na 2.0.
 */
public class PhoneItem extends Item {
	public PhoneItem(Properties properties) {
		super(properties);
	}
}
