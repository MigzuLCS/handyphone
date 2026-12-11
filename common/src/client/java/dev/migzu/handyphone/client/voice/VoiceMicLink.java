package dev.migzu.handyphone.client.voice;

import de.maxhenkel.voicechat.api.VoicechatClientApi;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import dev.migzu.handyphone.client.os.VoiceMic;

/**
 * Mensagens de voz (1.7): a ponte entre o Simple Voice Chat do cliente e o {@link VoiceMic}, igual em todas as versões do jogo (só a API do
 * SVC, nada do Minecraft). Chamada pelo {@code ClipVoicePlugin} de cada versão; sem o SVC nunca é carregada.
 */
public final class VoiceMicLink {
	private VoiceMicLink() {
	}

	/** Um quadro do próprio microfone: gravando em modo privado, o quadro é cancelado (não sai pela proximidade nem pela ligação). */
	public static void onMicrophone(ClientSoundEvent event, short[] pcm) {
		if (VoiceMic.onMicrophone(pcm)) {
			event.cancel();
		}
	}

	/** O cliente se ligou (ou desligou) à voz do servidor. */
	public static void onConnection(ClientVoicechatConnectionEvent event) {
		if (!event.isConnected()) {
			VoiceMic.setStatusSource(null);
			VoiceMic.setStatus(null);
			return;
		}
		VoicechatClientApi api = event.getVoicechat();
		VoiceMic.setStatusSource(() -> {
			String type = api.getClientConfig().getString("microphone_activation_type", "PTT");
			return new VoiceMic.Status(!api.isDisconnected(), api.isMuted(), api.isDisabled(), !"VOICE".equalsIgnoreCase(type));
		});
	}
}
