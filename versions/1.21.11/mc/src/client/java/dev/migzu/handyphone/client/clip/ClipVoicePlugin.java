package dev.migzu.handyphone.client.clip;

import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;

/**
 * Eventos do Simple Voice Chat no cliente, só para os clipes (1.6 B): a única classe do lado do cliente que toca a API do SVC (sem o SVC
 * ela nunca é carregada). Registrada pelo {@code VoiceLink} (o plugin do HandyPhone no SVC), por reflexão. Ouve o próprio microfone e as vozes de entidades e de pontos do mundo; as estáticas (ligações do HandyPhone,
 * grupos do SVC) ficam de fora. Nunca altera o áudio.
 */
public final class ClipVoicePlugin {
	private ClipVoicePlugin() {
	}

	public static void register(EventRegistration registration) {
		// Só no cliente, sem citar o carregador (como no versions/1.21.1/mc): no servidor dedicado as classes do cliente nem existem.
		ClassLoader loader = ClipVoicePlugin.class.getClassLoader();
		if (loader.getResource("net/minecraft/client/Minecraft.class") == null && loader.getResource("net/minecraft/class_310.class") == null) {
			return;
		}
		registration.registerEvent(ClientSoundEvent.class, event -> {
			short[] pcm = event.getRawAudio();
			ClipVoice.onMicrophone(pcm);
			// Mensagens de voz (1.7): grava e, no modo privado, cancela o quadro.
			dev.migzu.handyphone.client.voice.VoiceMicLink.onMicrophone(event, pcm);
		});
		registration.registerEvent(de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent.class,
			dev.migzu.handyphone.client.voice.VoiceMicLink::onConnection);
		registration.registerEvent(ClientReceiveSoundEvent.EntitySound.class,
			event -> ClipVoice.onEntity(event.getId(), event.getEntityId(), event.getRawAudio(), event.getDistance()));
		registration.registerEvent(ClientReceiveSoundEvent.LocationalSound.class, event -> {
			Position p = event.getPosition();
			ClipVoice.onLocational(event.getId(), p.getX(), p.getY(), p.getZ(), event.getRawAudio(), event.getDistance());
		});
	}
}
