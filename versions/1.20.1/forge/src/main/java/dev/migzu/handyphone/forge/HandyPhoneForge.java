package dev.migzu.handyphone.forge;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.i18n.LangFile;
import dev.migzu.handyphone.server.ForgeCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

/** Port Forge 1.20.1 (docs/planos/forge-1.20.1.md): o mesmo serviço do {@code common}, ligado ao jogo pelas classes deste pacote. */
@Mod(HandyPhoneCore.MOD_ID)
public final class HandyPhoneForge {
	public HandyPhoneForge() {
		// Os idiomas do jar, como o carregador os vê (o servidor junta os nomes reservados de todos).
		LangFile.setBundledLister(HandyPhoneForge::bundledLanguages);
		ForgeNet.register();
		ForgeServer.register(MinecraftForge.EVENT_BUS);
		MinecraftForge.EVENT_BUS.addListener(ForgeCommands::register);
		if (FMLEnvironment.dist.isClient()) {
			dev.migzu.handyphone.forge.client.HandyPhoneForgeClient.init(FMLJavaModLoadingContext.get().getModEventBus(), MinecraftForge.EVENT_BUS);
		}
		HandyPhoneCore.LOGGER.info("HandyPhone loaded (Forge)");
	}

	private static List<String> bundledLanguages() {
		try {
			return LangFile.list(ModList.get().getModFileById(HandyPhoneCore.MOD_ID).getFile().findResource("assets/handyphone/lang"));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
