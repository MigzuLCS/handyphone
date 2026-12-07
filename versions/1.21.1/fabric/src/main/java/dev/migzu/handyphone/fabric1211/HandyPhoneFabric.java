package dev.migzu.handyphone.fabric1211;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.i18n.LangFile;
import dev.migzu.handyphone.server.PhoneCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Port Fabric 1.21.1 (docs/planos/fabric-1.20.1-1.21.1.md): o mesmo serviço do {@code common}, ligado ao jogo pelas classes deste pacote. Sem o
 * item {@code handyphone:phone} (como no NeoForge e no Forge: não serve para nada e barraria quem entra sem o mod).
 */
public final class HandyPhoneFabric implements ModInitializer {
	@Override
	public void onInitialize() {
		// Os idiomas do jar, como o carregador os vê (o servidor junta os nomes reservados de todos).
		LangFile.setBundledLister(HandyPhoneFabric::bundledLanguages);
		FabricNet.register();
		FabricServer.register();
		PhoneCommands.register();
		HandyPhoneCore.LOGGER.info("HandyPhone loaded (Fabric 1.21.1)");
	}

	private static List<String> bundledLanguages() {
		try {
			return LangFile.list(FabricLoader.getInstance().getModContainer(HandyPhoneCore.MOD_ID).orElseThrow().findPath("assets/handyphone/lang").orElseThrow());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
