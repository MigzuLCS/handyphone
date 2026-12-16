package dev.migzu.handyphone.fabric1211;

import dev.migzu.handyphone.net.PhonePayloads;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Um quadro dos canais novos ({@code handyphone:s2c} / {@code handyphone:c2s}, 1.8.1, ver {@code SharedChannel}). {@code payload} é
 * {@code null} quando o outro lado mandou um tipo que este jar não conhece (é descartado).
 */
public record FabricSharedPayload(PhonePayloads.Payload payload, boolean toClient) implements CustomPacketPayload {
	@Override
	public Type<FabricSharedPayload> type() {
		return toClient ? FabricNet.SHARED_TO_CLIENT : FabricNet.SHARED_TO_SERVER;
	}
}
