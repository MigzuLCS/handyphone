package dev.migzu.handyphone.fabric1201.client;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.ClientNet;
import dev.migzu.handyphone.client.ClientPlatform;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.phone.CallHud;
import dev.migzu.handyphone.client.phone.PhoneHintHud;
import dev.migzu.handyphone.client.phone.RouteBeam;
import dev.migzu.handyphone.client.phone.RouteHud;
import dev.migzu.handyphone.fabric1201.FabricNet;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.SharedChannel;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;

/**
 * A cola do cliente com o Fabric 1.20.1: o celular em si ({@code versions/1.20.1/mc/}, {@link HandyPhoneMc}) não conhece o carregador; aqui ficam a
 * tecla, o HUD, o feixe da rota, os eventos de tick, entrada e saída e a rede ({@link ClientPlatform}).
 */
public final class HandyPhoneFabricClient implements ClientModInitializer, ClientPlatform {
	/** O Hello do servidor nesta conexão (canais novos, 1.8.1); só na thread do cliente. */
	private static volatile SharedChannel.Hello serverHello;

	@Override
	public void onInitializeClient() {
		// O mais cedo possível: o jogo pode desenhar (e os mixins tocarem no celular) antes de terminar de subir.
		HandyPhoneMc.setPlatform(this);
		KeyBindingHelper.registerKeyBinding(HandyPhoneMc.EXPAND_KEY);
		KeyBindingHelper.registerKeyBinding(HandyPhoneMc.SOUND_MODE_KEY);
		// Na thread principal, com o jogo já montado (o PhoneController lê a pasta do jogo e as opções salvas).
		ClientLifecycleEvents.CLIENT_STARTED.register(client -> HandyPhoneMc.init());
		// Pacotes do servidor: chegam na thread de rede (Fabric API do 1.20.1), são lidos ali e entregues na thread do cliente. Pacote ilegível do
		// servidor é descartado, como no Forge.
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			ClientPlayNetworking.registerGlobalReceiver(FabricNet.id(type), (client, handler, buf, sender) -> {
				PhonePayloads.Payload payload;
				try {
					payload = FabricNet.read(type, buf);
				} catch (RuntimeException e) {
					HandyPhoneCore.LOGGER.warn("HandyPhone: the server sent an invalid {} packet ({})", type.id(), e.getMessage());
					return;
				}
				client.execute(() -> ClientNet.dispatch(payload));
			});
		}
		// Os dois canais (1.8.1, SharedChannel). No 1.20.1 não há Paper: o cliente segue anunciando os canais antigos também (sem limite a
		// fugir); o s2c só deixa um servidor 1.8.1 falar por ele.
		ClientPlayNetworking.registerGlobalReceiver(FabricNet.SHARED_TO_CLIENT, (client, handler, buf, sender) -> {
			PhonePayloads.Payload payload;
			try {
				payload = FabricNet.readShared(buf, true);
			} catch (RuntimeException e) {
				HandyPhoneCore.LOGGER.warn("HandyPhone: the server sent an invalid {} packet ({})", SharedChannel.TO_CLIENT_ID, e.getMessage());
				return;
			}
			if (payload == null) {
				return;
			}
			client.execute(() -> {
				if (payload instanceof SharedChannel.Hello hello) {
					serverHello = hello;
				} else {
					ClientNet.dispatch(payload);
				}
			});
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> serverHello = null);
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			HandyPhoneMc.clientTick(client);
			DevShots.tick(client);
		});
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			serverHello = null;
			if (ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER)) {
				ClientPlayNetworking.send(FabricNet.SHARED_TO_SERVER, FabricNet.writeShared(SharedChannel.localHello()));
			}
			HandyPhoneMc.onJoin();
			DevShots.start();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> HandyPhoneMc.onDisconnect());
		// O HUD fora do celular, por cima do do jogo, na ordem do NeoForge: seta da rota, ícone da ligação, dica dos controles.
		HudRenderCallback.EVENT.register((graphics, partialTick) -> {
			RouteHud.render(graphics, partialTick);
			CallHud.render(graphics, partialTick);
			PhoneHintHud.render(graphics, partialTick);
		});
		// O feixe da rota depois das entidades (a mesma pilha de poses com que o jogo desenha o sinalizador), relativo à câmera.
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
			RouteBeam.render(context.matrixStack(), buffers, context.camera().getPosition(), context.tickDelta());
			buffers.endBatch();
		});
	}

	@Override
	public Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public String modVersion() {
		return FabricLoader.getInstance().getModContainer(HandyPhoneCore.MOD_ID).map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
	}

	@Override
	public boolean canSend(PacketType<?> type) {
		if (ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER)) {
			SharedChannel.Hello hello = serverHello;
			return hello != null && hello.knows(type);
		}
		return ClientPlayNetworking.canSend(FabricNet.id(type));
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		if (ClientPlayNetworking.canSend(FabricNet.SHARED_TO_SERVER)) {
			ClientPlayNetworking.send(FabricNet.SHARED_TO_SERVER, FabricNet.writeShared(payload));
		} else {
			ClientPlayNetworking.send(FabricNet.id(payload.type()), FabricNet.write(payload));
		}
	}
}
