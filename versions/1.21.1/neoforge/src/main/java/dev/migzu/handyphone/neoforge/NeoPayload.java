package dev.migzu.handyphone.neoforge;

import dev.migzu.handyphone.net.PhonePayloads;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Um pacote do celular ({@code common}) visto pelo NeoForge: só embrulha o pacote; o tipo é o que {@link NeoNet} guardou ao registrar. */
public record NeoPayload(PhonePayloads.Payload payload) implements CustomPacketPayload {
	@Override
	public Type<NeoPayload> type() {
		return NeoNet.type(payload.type());
	}
}
