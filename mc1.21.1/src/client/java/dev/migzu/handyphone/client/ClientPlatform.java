package dev.migzu.handyphone.client;

import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import java.nio.file.Path;

/**
 * O que o cliente do celular no Minecraft 1.21.1 ({@code mc1.21.1/}) precisa do carregador (NeoForge hoje; Fabric 1.21.1 depois): a pasta de
 * configuração, a versão do mod e a rede. Os eventos (tick, entrar, sair, pacote recebido, desenho do HUD) o carregador entrega chamando
 * {@link HandyPhoneMc}.
 */
public interface ClientPlatform {
	/** A pasta {@code config/} (onde fica {@code handyphone.json}). */
	Path configDir();

	/** A versão do mod, para o app Sobre. */
	String modVersion();

	/** O servidor anunciou este canal do celular? */
	boolean canSend(PacketType<?> type);

	/** Envia um pacote ao servidor (sem conferir {@link #canSend}). */
	void send(PhonePayloads.Payload payload);
}
