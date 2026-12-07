package dev.migzu.handyphone.neoforge;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.i18n.LangFile;
import dev.migzu.handyphone.server.NeoCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;

/** Port NeoForge 1.21.1 (docs/planos/neoforge-1.21.1.md): o mesmo serviço do {@code common}, ligado ao jogo pelas classes deste pacote. */
@Mod(HandyPhoneCore.MOD_ID)
public final class HandyPhoneNeoForge {
	public HandyPhoneNeoForge(IEventBus modBus) {
		// Os idiomas do jar, como o carregador os vê (o servidor junta os nomes reservados de todos).
		LangFile.setBundledLister(HandyPhoneNeoForge::bundledLanguages);
		modBus.addListener(NeoNet::register);
		NeoServer.register(NeoForge.EVENT_BUS);
		NeoForge.EVENT_BUS.addListener(NeoCommands::register);
		if (FMLEnvironment.dist.isClient()) {
			dev.migzu.handyphone.neoforge.client.HandyPhoneNeoClient.init(modBus, NeoForge.EVENT_BUS);
		}
		HandyPhoneCore.LOGGER.info("HandyPhone loaded (NeoForge)");
	}

	private static List<String> bundledLanguages() {
		try {
			return LangFile.list(ModList.get().getModFileById(HandyPhoneCore.MOD_ID).getFile().findResource("assets/handyphone/lang"));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
