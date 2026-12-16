package dev.migzu.handyphone.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.common.extensions.ICommonPacketListener;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Os dois canais (1.8.1, issue #3): num servidor que não é NeoForge, o cliente NeoForge anuncia os canais opcionais que recebe (no
 * {@code c:register} de um servidor Fabric e no {@code minecraft:register} do fim da configuração, que é o que o Paper conta, no máximo 128
 * por conexão). Aqui os canais antigos do celular (um por tipo) saem desses anúncios quando o servidor já anunciou o {@code handyphone:c2s}
 * (servidor 1.8.1) ou nenhum canal antigo: vai só o {@code handyphone:s2c}. Servidor 1.8.0 (só os antigos) continua recebendo os antigos,
 * como antes (o Fabric 1.8.0 só olha os canais no JOIN). Se um servidor anunciar os antigos depois, o {@code HandyPhoneNeoClient} os anuncia
 * à mão. Entre NeoForge e NeoForge a negociação é outra e nada muda.
 */
@Mixin(value = NetworkRegistry.class, remap = false)
public abstract class CommonPlayChannelsMixin {
	@WrapOperation(method = {"onCommonRegister", "onConfigurationFinished"},
		at = @At(value = "INVOKE", target = "Lnet/neoforged/neoforge/network/registration/NetworkRegistry;getCommonPlayChannels(Lnet/minecraft/network/protocol/PacketFlow;)Ljava/util/Set;"))
	private static Set<Identifier> handyphone$dropLegacyChannels(PacketFlow flow, Operation<Set<Identifier>> original,
		@Local(argsOnly = true) ICommonPacketListener listener) {
		Set<Identifier> channels = original.call(flow);
		if (flow != PacketFlow.CLIENTBOUND || !dropLegacy(listener)) {
			return channels;
		}
		Set<Identifier> filtered = new HashSet<>(channels);
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			filtered.remove(id(type.path()));
		}
		return filtered;
	}

	private static boolean dropLegacy(ICommonPacketListener listener) {
		return has(listener, SharedChannel.TO_SERVER_PATH) || !has(listener, SharedChannel.LEGACY_SERVER_MARK.path());
	}

	private static boolean has(ICommonPacketListener listener, String path) {
		return NetworkRegistry.hasChannel(listener.getConnection(), ConnectionProtocol.PLAY, id(path));
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(PacketType.NAMESPACE, path);
	}
}
