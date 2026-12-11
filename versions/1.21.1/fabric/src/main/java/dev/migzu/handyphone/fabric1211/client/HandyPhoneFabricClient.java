package dev.migzu.handyphone.fabric1211.client;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.ClientNet;
import dev.migzu.handyphone.client.ClientPlatform;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.phone.CallHud;
import dev.migzu.handyphone.client.phone.PhoneHintHud;
import dev.migzu.handyphone.client.phone.RouteBeam;
import dev.migzu.handyphone.client.phone.RouteHud;
import dev.migzu.handyphone.fabric1211.FabricNet;
import dev.migzu.handyphone.fabric1211.FabricPayload;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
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
 * A cola do cliente com o Fabric 1.21.1: o celular em si ({@code versions/1.21.1/mc/}, {@link HandyPhoneMc}) não conhece o carregador; aqui ficam a
 * tecla, o HUD, o feixe da rota, os eventos de tick, entrada e saída e a rede ({@link ClientPlatform}).
 */
public final class HandyPhoneFabricClient implements ClientModInitializer, ClientPlatform {
	@Override
	public void onInitializeClient() {
		// O mais cedo possível: o jogo pode desenhar (e os mixins tocarem no celular) antes de terminar de subir.
		HandyPhoneMc.setPlatform(this);
		KeyBindingHelper.registerKeyBinding(HandyPhoneMc.EXPAND_KEY);
		KeyBindingHelper.registerKeyBinding(HandyPhoneMc.SOUND_MODE_KEY);
		// Na thread principal, com o jogo já montado (o PhoneController lê a pasta do jogo e as opções salvas).
		ClientLifecycleEvents.CLIENT_STARTED.register(client -> HandyPhoneMc.init());
		// Pacotes do servidor, na thread do cliente (o Fabric já entrega nela).
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			ClientPlayNetworking.registerGlobalReceiver(FabricNet.type(type), (packet, ctx) -> ClientNet.dispatch(packet.payload()));
		}
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			HandyPhoneMc.clientTick(client);
			DevShots.tick(client);
		});
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			HandyPhoneMc.onJoin();
			DevShots.start();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> HandyPhoneMc.onDisconnect());
		// O HUD fora do celular, por cima do do jogo, na ordem do NeoForge: seta da rota, ícone da ligação, dica dos controles.
		HudRenderCallback.EVENT.register((graphics, deltaTracker) -> {
			RouteHud.render(graphics, deltaTracker);
			CallHud.render(graphics, deltaTracker);
			PhoneHintHud.render(graphics, deltaTracker);
		});
		// O feixe da rota depois das entidades (a mesma pilha de poses com que o jogo desenha o sinalizador), relativo à câmera.
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
			RouteBeam.render(context.matrixStack(), buffers, context.camera().getPosition(), context.tickCounter().getGameTimeDeltaPartialTick(false));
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
		return ClientPlayNetworking.canSend(FabricNet.type(type));
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		ClientPlayNetworking.send(new FabricPayload(payload));
	}
}
