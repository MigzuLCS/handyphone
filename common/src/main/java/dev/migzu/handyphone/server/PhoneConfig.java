package dev.migzu.handyphone.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.net.PhonePayloads;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Opções do dono do servidor, em {@code config/handyphone-server.json}. O arquivo é
 * criado com os valores padrão na primeira vez, para o dono ter onde mexer.
 */
public final class PhoneConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/**
	 * Texto que acompanha o arquivo (JSON não tem comentários). É regravado a cada inicialização com o texto
	 * da versão em uso; o que o dono escrever aqui não é guardado.
	 */
	public String _leia_me = LEIA_ME;

	private static final String LEIA_ME = "allowComputerUpload is a CONVENIENCE, not protection: the server can't tell a camera photo from an image "
		+ "from the computer by its bytes, so a modified client can still upload. What limits the damage is validation, size, quota and "
		+ "rate limits, which always apply. | mapRadiusBlocks: the smallest map tile is 512 blocks, so the effective minimum is about 512 "
		+ "blocks (smaller values still deliver the whole 512x512 region that touches the square). | photosEnabled=false refuses new photos "
		+ "(camera, gallery, sending in a chat); photos already in conversations can still be downloaded by the people in them; to remove "
		+ "content use /handyphone wipe. | The server owner can read everything: messages, photos and places are stored as unencrypted JSON "
		+ "and JPEG files in <world>/handyphone/. | If this file has a JSON error, live location, map, location messages, computer upload, "
		+ "photos, calls, scroll.in, video clips (with voice recording and GIFs), voice messages and video calls are turned OFF (and coordinates are hidden) until you fix it (see the server log). | Calls: they need the Simple Voice Chat mod (on the server "
		+ "and on every player); without it the Phone app says calls aren't available. Call audio is relayed by the server and is NOT "
		+ "recorded. crossDimensionCalls=false stops people in another dimension from hearing the call. Muting someone (/handyphone mute) "
		+ "also removes their voice from calls. Call audio passes through the server (which, with another plugin, could record it): "
		+ "this mod records nothing. | 'Busy' and 'declined' tell the caller that the number is online (only callers who were not blocked). | "
		+ "scroll.in (publicFeed): photos posted there are seen by EVERYONE on the server; the post never carries where the photo was taken. "
		+ "feedPhotoSource=any (default) also accepts pictures from the computer; feedPhotoSource=camera only accepts photos taken with the phone "
		+ "Camera (like allowComputerUpload this is a CONVENIENCE, not protection: a modified client can claim a picture came from the camera). "
		+ "Moderation: /handyphone post remove <id>, /handyphone reports, and /handyphone wipe also removes posts, likes and comments. | "
		+ "Profile photos: avatarAllowComputerPhotos=true (default) lets players use pictures from the computer as their profile photo; false "
		+ "only accepts Camera photos (a convenience, not protection, like feedPhotoSource). /handyphone avatar remove <player> takes one down. | "
		+ "Video clips (clipsEnabled): short videos with sound recorded with the phone Camera, stored in <world>/handyphone/clips/ with their own "
		+ "quota (clipQuotaMb per player, clipTotalMb for the whole server). A clip records the game sound and, with Simple Voice Chat, the voice of "
		+ "the player and of the people nearby (the audio relayed by a HandyPhone call is never recorded, but someone nearby talking on a call "
		+ "is heard like any nearby voice). clipVoiceRecording=false tells phones not to record voices "
		+ "and allowComputerGifs=false refuses GIFs from the computer: both are a CONVENIENCE, not protection (a modified client can ignore the "
		+ "first and claim a GIF came from the camera). The server checks every clip and decodes each of its frames (JPEG) before storing it. "
		+ "maxClipSeconds is at most 15; a clip is at most 4 MB (about 2 MB per 10 s of fast movement). Moderation: /handyphone clip remove <id>; /handyphone wipe also "
		+ "removes clips. | Voice messages (voiceMessagesEnabled): recorded with Simple Voice Chat (the player's own microphone only), stored in "
		+ "<world>/handyphone/voice/ (voiceQuotaMb per player, voiceTotalMb for the whole server; when a player's space is full, their oldest voice "
		+ "messages expire). maxVoiceSeconds is at most 120. The server checks the structure of every voice message before storing it. "
		+ "/handyphone wipe also removes voice messages. | Weather app (weatherEnabled): only READS the world's weather (it never changes it, so "
		+ "weather mods and plugins keep working); weatherForecast=false hides the forecast (when it will rain or clear up) and shows only the "
		+ "weather right now. | Video calls (videoCallsEnabled): the phone camera during a call. Frames pass through the server only to the people "
		+ "in that call and are never stored (another plugin could record them, this mod records nothing). Blocking and /handyphone mute also stop "
		+ "video. maxVideoParticipants (2 to 8, default 4) is how many people can have the camera on in one call: the server upload grows with the "
		+ "square of that number (about 80 KB/s per camera per viewer). videoMaxKBps caps what each player sends. | Map app (mapEnabled=false): hides the Map app on every phone and stops serving map tiles (location messages "
		+ "and live location keep their own options). mapShowCoordinates=false hides coordinates (position numbers) on the phone: in the Map, saved places, "
		+ "live location, messages and photo info; the map and distances stay. The gamerule reducedDebugInfo does the same. Like the reduced F3 screen, "
		+ "this is a CONVENIENCE, not protection: a modified client still knows positions. | Map terrain comes from BlueMap or squaremap (either one, "
		+ "installed on the server; the phone only reads the tiles they already rendered). mapSource=auto (default) uses squaremap when it has tiles for "
		+ "that dimension, otherwise BlueMap (until 1.8.1 BlueMap came first: if you prefer it, set mapSource=bluemap); mapSource=bluemap or squaremap uses only that one. BlueMap must store its maps as files (the "
		+ "default, bluemap/web/maps); with SQL storage or another storage folder the phone can't read them and falls back to squaremap. "
		+ "bluemapMaps picks the BlueMap map of a dimension by hand, for example {\"minecraft:overworld\": \"world\"} (the id is the name of "
		+ "the map's .conf file), when there are several maps of the same world. With auto, squaremap wins as soon as it has rendered anything for "
		+ "that dimension, even if BlueMap has more: use mapSource=bluemap to show BlueMap instead. If BlueMap is stopped mid-render, some of its "
		+ "tiles can stay half drawn: /bluemap force-update redraws them. With BlueMap, changes in the world reach the phone map after a few minutes "
		+ "(BlueMap only redraws chunks after the game saves them, then waits update-cooldown and its render queue); for faster updates set "
		+ "update-cooldown to 10-15 (recent BlueMap versions) and raise render-thread-count in BlueMap's core.conf (more CPU). On Minecraft 1.21.1, BlueMap 5.7 only updates the map when the server saves the world: squaremap is recommended there. Installing BlueMap shows its terrain to EVERY player (like squaremap), even if "
		+ "your BlueMap web map was only for admins.";

	/**
	 * Aceita fotos enviadas do computador (arrastar ou colar). Desligado, o servidor
	 * recusa tudo o que o cliente declara como "do computador" e o app esconde a opção.
	 * <b>É conveniência, não proteção contra clientes modificados</b>: o servidor não tem como
	 * distinguir, pelos bytes, uma foto da câmera de uma imagem qualquer, então um
	 * cliente alterado pode declarar que a imagem veio da câmera. O que realmente
	 * limita o estrago são o tamanho, a cota, a taxa e a validação, valendo sempre.
	 */
	public boolean allowComputerUpload = true;
	/**
	 * Liga o recurso de fotos inteiro. Desligado, o servidor recusa novos envios (câmera, galeria) e o envio de
	 * uma foto em uma conversa ({@code SendPhoto}). Fotos que já estão em conversas continuam podendo ser baixadas
	 * por quem participa delas (esconder o que já existe é com {@code /handyphone wipe}).
	 */
	public boolean photosEnabled = true;
	/** Cota de armazenamento de fotos por jogador, em megabytes. */
	public int photoQuotaMb = 30;
	/** Teto de fotos por jogador, só para o índice não crescer sem limite (no máximo {@link PhonePayloads#MAX_GALLERY}). */
	public int maxPhotosPerPlayer = PhonePayloads.MAX_GALLERY;
	/** Teto de todas as fotos do servidor somadas, em megabytes: contas demais vezes a cota por jogador não podem encher o disco. */
	public int photoTotalMb = 2048;

	/**
	 * Clipes de vídeo (1.6): gravar pela Câmera, guardar e assistir. Desligado, o servidor recusa novos clipes e o celular esconde o modo
	 * Vídeo; clipes que já estão em conversas continuam podendo ser baixados por quem participa (como {@link #photosEnabled}).
	 */
	public boolean clipsEnabled = true;
	/** Cota de clipes por jogador, em megabytes (separada da cota de fotos). Um clipe de 10 s tem de 1,2 a 2 MB (JPEG por quadro). */
	public int clipQuotaMb = 30;
	/** Duração máxima de um clipe, em segundos (1 a 15; padrão 15, decisão do Migzu em 2026-11-30). */
	public int maxClipSeconds = 15;
	/** Teto de clipes por jogador (no máximo {@link PhonePayloads#MAX_GALLERY}). */
	public int maxClipsPerPlayer = 100;
	/** Teto de todos os clipes do servidor somados, em megabytes. */
	public int clipTotalMb = 2048;
	/**
	 * O clipe pode gravar vozes (a do próprio jogador e a de quem está perto, pelo Simple Voice Chat). Falso = o celular grava só o som do
	 * jogo. <b>Conveniência, não proteção:</b> quem obedece é o celular, e um cliente modificado pode ignorar.
	 */
	public boolean clipVoiceRecording = true;
	/**
	 * Aceita GIFs do computador (viram clipes sem som). Desligado, o servidor recusa o que o cliente declara como "do computador". Como o
	 * {@link #allowComputerUpload}, é conveniência, não proteção.
	 */
	public boolean allowComputerGifs = true;

	/**
	 * Mensagens de voz (1.7): gravadas com o Simple Voice Chat e guardadas em {@code <mundo>/handyphone/voice/}. Desligado, o servidor recusa
	 * novas e o celular esconde o botão; as que já estão em conversas continuam podendo ser ouvidas por quem participa.
	 */
	public boolean voiceMessagesEnabled = true;
	/** App Clima (1.7): o tempo agora e a hora do mundo. Só lê o clima, nunca o muda. */
	public boolean weatherEnabled = true;
	/** Mostra a previsão (quando vai chover ou parar, chance nos próximos dias). Desligado: só o tempo agora (há servidores que preferem surpresa). */
	public boolean weatherForecast = true;
	/** Duração máxima de uma mensagem de voz, em segundos (1 a 120; padrão 60). */
	public int maxVoiceSeconds = 60;
	/**
	 * Espaço das mensagens de voz por jogador, em megabytes (um minuto tem uns 180 KB). Cheio, as mais antigas dele saem das conversas
	 * ("áudio expirado") para a nova caber.
	 */
	public int voiceQuotaMb = 10;
	/** Teto de todas as mensagens de voz do servidor somadas, em megabytes. */
	public int voiceTotalMb = 1024;

	/** Mandar a localização (a atual ou um ponto marcado) em mensagem. Desligado, o servidor recusa e o app esconde as opções. */
	public boolean locationMessagesEnabled = true;
	/** Compartilhar a localização ao vivo com contatos. Desligado, o servidor recusa e o app esconde a opção. */
	public boolean liveLocationEnabled = true;
	/**
	 * Entregar os tiles do squaremap ao app Mapa. O mapa do squaremap mostra tudo o que já foi explorado,
	 * inclusive bases escondidas; o dono que não quer isso desliga aqui (ou limita com {@link #mapRadiusBlocks}).
	 */
	public boolean mapTilesEnabled = true;
	/**
	 * Só entrega tiles que tocam um quadrado de tantos blocos de raio em volta da posição ATUAL do jogador. 0 = sem limite.
	 * <b>O mínimo efetivo é de cerca de 512 blocos:</b> o menor tile tem 512x512 blocos, então qualquer raio entrega
	 * ao menos a região inteira que toca o quadrado (e até 4 regiões perto de uma borda). Um valor como 64 NÃO
	 * mostra "só 64 blocos".
	 */
	public int mapRadiusBlocks = 0;
	/** Locais salvos por jogador. */
	public int maxSavedPlaces = 32;
	/**
	 * O app Mapa existe (1.8, issue #7). Desligado, o ícone some dos celulares e o servidor não entrega tiles; mensagens de localização e
	 * localização ao vivo seguem as opções próprias ({@link #locationMessagesEnabled}, {@link #liveLocationEnabled}).
	 */
	public boolean mapEnabled = true;
	/**
	 * Mostrar coordenadas (números de posição) no celular (1.8, issue #7). Desligado, o celular esconde os números no Mapa, nos locais
	 * salvos, na localização ao vivo, nas mensagens e nas informações da foto (o mapa e a distância continuam). A gamerule
	 * {@code reducedDebugInfo} faz o mesmo. <b>É conveniência, não proteção</b>: como o F3 reduzido do jogo, um cliente modificado ainda
	 * sabe as posições.
	 */
	public boolean mapShowCoordinates = true;
	/**
	 * De onde vem o terreno do app Mapa (1.8.1): {@code auto} (padrão) = o BlueMap quando ele tem tiles da dimensão, senão o squaremap;
	 * {@code bluemap} ou {@code squaremap} = só aquele. Valor desconhecido vira {@code auto}.
	 */
	public String mapSource = "auto";
	/**
	 * Qual mapa do BlueMap usar em cada dimensão, quando a escolha automática não serve (vários mapas do mesmo mundo, multimundo):
	 * {@code {"minecraft:overworld": "world"}} (o id é o nome do arquivo {@code maps/<id>.conf} do BlueMap). Vazio = automático.
	 */
	public java.util.Map<String, String> bluemapMaps = new java.util.LinkedHashMap<>();

	/**
	 * Liga as ligações de voz (precisam do Simple Voice Chat no servidor). Desligado, o servidor recusa ligar e o app
	 * Telefone avisa que não estão disponíveis; chamadas em andamento terminam.
	 */
	public boolean callsEnabled = true;
	/** A voz da ligação atravessa dimensões (quem está no Nether fala com quem está no Overworld). Desligado, só se ouvem na mesma dimensão. */
	public boolean crossDimensionCalls = true;
	/** Pessoas ao mesmo tempo em uma chamada em grupo (etapa 5b); ligações entre duas pessoas não são afetadas. */
	public int maxCallParticipants = 8;
	/** Segundos que a ligação toca antes de virar "não atendeu". */
	public int ringSeconds = 30;
	/**
	 * Videochamada (1.8): a câmera do celular durante uma ligação. Os quadros passam pelo servidor só para quem está na chamada e nada
	 * fica em disco. Desligado, o botão de vídeo some e câmeras ligadas param.
	 */
	public boolean videoCallsEnabled = true;
	/** Pessoas com a câmera ligada ao mesmo tempo numa chamada (de 2 a 8; as outras ficam só na voz). A banda cresce com o quadrado. */
	public int maxVideoParticipants = 4;
	/** Teto de vídeo que cada jogador manda, em KB por segundo (240x135 a 15 fps costuma ficar em 75–105 KB/s). */
	public int videoMaxKBps = 160;

	/** Liga o scroll.in (fotos públicas para o servidor todo, 1.4). Desligado, o servidor recusa tudo e o ícone some do celular. */
	public boolean publicFeed = true;
	/**
	 * De onde podem vir as fotos publicadas: {@code any} (padrão desde a 1.5) = também as do computador; {@code camera} = só as tiradas com a
	 * Câmera do celular. É conveniência, não proteção: um cliente modificado pode declarar "câmera" (como no {@link #allowComputerUpload}).
	 * Servidor que já tinha o arquivo da 1.4 continua com o valor gravado nele.
	 */
	public String feedPhotoSource = "any";
	/**
	 * Fotos do computador podem virar foto de perfil (1.5; padrão: sim). Falso = só as tiradas com a Câmera do celular, como o
	 * {@code feedPhotoSource=camera}: conveniência, não proteção (um cliente modificado pode declarar "câmera").
	 */
	public boolean avatarAllowComputerPhotos = true;
	/** Publicações por jogador a cada 24 horas. */
	public int feedPostsPerDay = 10;
	/** Publicações no servidor todo (no máximo 10.000); passando disso, as mais antigas saem do feed (a foto continua na galeria do dono). */
	public int feedMaxPosts = 2000;

	/**
	 * Verdadeiro se o arquivo existe mas não pôde ser lido (JSON inválido): as opções sensíveis estão
	 * desligadas à força e o arquivo do dono não foi tocado. Não vai para o arquivo.
	 */
	private transient boolean failedClosed;

	public boolean failedClosed() {
		return failedClosed;
	}

	public long quotaBytes() {
		return Math.max(1, photoQuotaMb) * 1024L * 1024L;
	}

	public long totalBytes() {
		return Math.max(1, photoTotalMb) * 1024L * 1024L;
	}

	public long clipQuotaBytes() {
		return Math.max(1, clipQuotaMb) * 1024L * 1024L;
	}

	public long clipTotalBytes() {
		return Math.max(1, clipTotalMb) * 1024L * 1024L;
	}

	/**
	 * Lê as opções. <b>Falha fechada:</b> com o arquivo ilegível (uma vírgula a mais, um valor de tipo errado), as
	 * opções que expõem dados (localização ao vivo, mapa, localização em mensagem, envio do computador e fotos) ficam
	 * DESLIGADAS, o log recebe um {@code error} e o arquivo não é sobrescrito, para o dono corrigir o que errou.
	 * Antes, um arquivo ruim fazia tudo voltar ao padrão (tudo ligado) com só um aviso.
	 */
	public static PhoneConfig load(Path configDir) {
		LegacyMigration.migrateConfig(configDir);
		Path file = configDir.resolve("handyphone-server.json");
		PhoneConfig config = new PhoneConfig();
		try {
			if (Files.exists(file)) {
				PhoneConfig read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), PhoneConfig.class);
				if (read != null) {
					config = read;
				}
			}
		} catch (IOException | RuntimeException e) {
			HandyPhoneCore.LOGGER.error(
				"HandyPhone: {} couldn't be read ({}). For safety these were turned OFF: liveLocationEnabled, mapTilesEnabled, "
					+ "locationMessagesEnabled, allowComputerUpload, photosEnabled, callsEnabled, publicFeed, clipsEnabled, clipVoiceRecording, allowComputerGifs, voiceMessagesEnabled and videoCallsEnabled. The file was not changed; fix the error and restart the server.",
				file, e.toString()
			);
			return failClosed();
		}
		try {
			// Regrava sempre: opções novas de versões futuras aparecem no arquivo com o padrão.
			config.normalize();
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(config) + "\n", StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("Couldn't write {}; the options that were read stay in effect", file, e);
		}
		return config;
	}

	/** As opções com os recursos sensíveis desligados (arquivo de configuração ilegível). */
	static PhoneConfig failClosed() {
		PhoneConfig config = new PhoneConfig();
		config.liveLocationEnabled = false;
		config.mapTilesEnabled = false;
		config.locationMessagesEnabled = false;
		config.allowComputerUpload = false;
		// O dono pode ter desligado as fotos por causa de menores: um erro de vírgula não pode ligá-las de volta.
		config.photosEnabled = false;
		// Ligações também: o dono pode tê-las desligado, e um erro de vírgula não pode ligá-las de volta.
		config.callsEnabled = false;
		// O feed é público: um erro de vírgula não pode ligá-lo de volta.
		config.publicFeed = false;
		// Clipes gravam a voz de quem está perto: um erro de vírgula não pode ligar de volta nada disso.
		config.clipsEnabled = false;
		config.clipVoiceRecording = false;
		config.allowComputerGifs = false;
		// Mensagens de voz gravam a voz do jogador: o dono pode tê-las desligado.
		config.voiceMessagesEnabled = false;
		// A câmera mostra o jogador e o que ele vê: o dono pode tê-la desligado.
		config.videoCallsEnabled = false;
		// Modpack de exploração sem coordenadas (1.8): um erro de vírgula não pode mostrá-las de volta.
		config.mapShowCoordinates = false;
		config.failedClosed = true;
		return config;
	}

	/** Corrige valores fora da faixa (um número absurdo no arquivo não pode virar um limite absurdo no servidor). */
	void normalize() {
		_leia_me = LEIA_ME;
		photoQuotaMb = Math.max(1, Math.min(photoQuotaMb, 4096));
		maxPhotosPerPlayer = Math.max(1, Math.min(maxPhotosPerPlayer, PhonePayloads.MAX_GALLERY));
		photoTotalMb = Math.max(photoQuotaMb, Math.min(photoTotalMb, 1_000_000));
		mapRadiusBlocks = Math.max(0, Math.min(mapRadiusBlocks, 30_000_000));
		mapSource = mapSource == null ? "auto" : mapSource.trim().toLowerCase(java.util.Locale.ROOT);
		if (!"bluemap".equals(mapSource) && !"squaremap".equals(mapSource)) {
			mapSource = "auto";
		}
		java.util.Map<String, String> maps = new java.util.LinkedHashMap<>();
		if (bluemapMaps != null) {
			bluemapMaps.forEach((dimension, id) -> {
				if (dimension != null && id != null && maps.size() < 64) {
					maps.put(dimension, id);
				}
			});
		}
		bluemapMaps = maps;
		maxSavedPlaces = Math.max(1, Math.min(maxSavedPlaces, 100));
		maxCallParticipants = Math.max(2, Math.min(maxCallParticipants, 32));
		ringSeconds = Math.max(5, Math.min(ringSeconds, 120));
		maxVideoParticipants = Math.max(2, Math.min(maxVideoParticipants, 8));
		videoMaxKBps = Math.max(32, Math.min(videoMaxKBps, 1024));
		if (!"any".equals(feedPhotoSource)) {
			feedPhotoSource = "camera";
		}
		feedPostsPerDay = Math.max(1, Math.min(feedPostsPerDay, 200));
		feedMaxPosts = Math.max(10, Math.min(feedMaxPosts, 10_000));
		clipQuotaMb = Math.max(1, Math.min(clipQuotaMb, 4096));
		maxClipSeconds = Math.max(1, Math.min(maxClipSeconds, 15));
		maxClipsPerPlayer = Math.max(1, Math.min(maxClipsPerPlayer, PhonePayloads.MAX_GALLERY));
		clipTotalMb = Math.max(clipQuotaMb, Math.min(clipTotalMb, 1_000_000));
		maxVoiceSeconds = Math.max(1, Math.min(maxVoiceSeconds, dev.migzu.handyphone.clip.HpVoice.MAX_DURATION_MS / 1000));
		voiceQuotaMb = Math.max(1, Math.min(voiceQuotaMb, 1024));
		voiceTotalMb = Math.max(voiceQuotaMb, Math.min(voiceTotalMb, 1_000_000));
	}

	public long voiceQuotaBytes() {
		return Math.max(1, voiceQuotaMb) * 1024L * 1024L;
	}

	public long voiceTotalBytes() {
		return Math.max(1, voiceTotalMb) * 1024L * 1024L;
	}
}
