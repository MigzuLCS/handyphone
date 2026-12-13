package dev.migzu.handyphone.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.photo.PhotoCodec;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Fotos de perfil (1.5): a do celular (Mensagens, Contatos, Ligações; chave = número), a do scroll.in (chave = id opaco do feed, separada de
 * propósito: as duas nunca se ligam pela rede, para ninguém descobrir o número de um nick) e a de grupo (chave = id da conversa).
 * <p>
 * O servidor faz a imagem: o celular manda só o id de uma foto da própria galeria e o recorte; o servidor confere a origem (do computador só
 * com {@code avatarAllowComputerPhotos}, padrão ligado), recorta, reduz e grava uma cópia pequena em {@code <mundo>/handyphone/avatars/}. Quem não pode ver uma
 * foto recebe exatamente a mesma resposta de "sem foto".
 */
final class AvatarService {
	static final int KIND_PHONE = PhonePayloads.AVATAR_PHONE, KIND_FEED = PhonePayloads.AVATAR_FEED, KIND_GROUP = PhonePayloads.AVATAR_GROUP;
	/** Lado da imagem final, em pixels. */
	static final int SIZE = 160;
	/** Trocas de foto por jogador por hora (todas as fotos juntas). */
	static final int SETS_PER_HOUR = 10;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** O que fica no avatars.json: versão (aleatória, nunca igual entre os tipos) de cada foto que existe. */
	static final class AvatarFile {
		Map<UUID, Integer> phone = new LinkedHashMap<>();
		Map<UUID, Integer> feed = new LinkedHashMap<>();
		Map<Long, Integer> group = new LinkedHashMap<>();
	}

	private final PhoneService service;
	private AvatarFile data = new AvatarFile();
	private final Map<UUID, ArrayDeque<Long>> sets = new HashMap<>();
	private final SecureRandom random = new SecureRandom();
	boolean dirty;
	/** O avatars.json existe mas não pôde ser lido: fotos de perfil desligadas e nada é gravado por cima. */
	private boolean locked;

	AvatarService(PhoneService service) {
		this.service = service;
	}

	boolean enabled() {
		return !locked && service.settings().photosEnabled;
	}

	// ------------------------------------------------------------------ disco

	Path file() {
		return service.dir().resolve("avatars.json");
	}

	Path folder() {
		return service.dir().resolve("avatars");
	}

	Path imagePath(int kind, Object key) {
		String prefix = switch (kind) {
			case KIND_PHONE -> "phone-";
			case KIND_FEED -> "feed-";
			default -> "group-";
		};
		return folder().resolve(prefix + key + ".jpg");
	}

	void load() {
		Path file = file();
		if (!Files.exists(file)) {
			return;
		}
		try {
			AvatarFile read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), AvatarFile.class);
			if (read != null) {
				data = read;
			}
		} catch (IOException | RuntimeException e) {
			locked = true;
			Path copy = service.quarantineCopy(file);
			HandyPhoneCore.LOGGER.error("HandyPhone: avatars.json is unreadable; profile photos stay OFF and the file will not be overwritten. A copy was kept at {}",
				copy, e);
			return;
		}
		if (data.phone == null) {
			data.phone = new LinkedHashMap<>();
		}
		if (data.feed == null) {
			data.feed = new LinkedHashMap<>();
		}
		if (data.group == null) {
			data.group = new LinkedHashMap<>();
		}
		data.phone.keySet().removeIf(java.util.Objects::isNull);
		data.feed.keySet().removeIf(java.util.Objects::isNull);
	}

	/** O texto a gravar, ou null se nada mudou ou o arquivo do disco é intocável. */
	String takeJson() {
		if (!dirty || locked) {
			return null;
		}
		dirty = false;
		return GSON.toJson(data);
	}

	// ------------------------------------------------------------------ quem vê

	/** A versão da foto que o {@code viewer} pode ver, ou 0 (sem foto, ou não pode ver: a mesma resposta). */
	private int visibleVersion(int kind, String key, UUID viewer) {
		if (!enabled()) {
			return 0;
		}
		switch (kind) {
			case KIND_PHONE -> {
				UUID owner = service.uuidOf(key);
				Integer v = owner == null ? null : data.phone.get(owner);
				return v != null && service.canSeePhoneAvatar(owner, viewer) ? v : 0;
			}
			case KIND_FEED -> {
				UUID owner = service.feed().ownerOfHandle(key);
				Integer v = owner == null ? null : data.feed.get(owner);
				return v != null && service.feed().canSeeAvatar(owner, viewer) ? v : 0;
			}
			case KIND_GROUP -> {
				long id;
				try {
					id = Long.parseLong(key);
				} catch (NumberFormatException e) {
					return 0;
				}
				Integer v = data.group.get(id);
				return v != null && service.memberConversation(viewer, id) != null ? v : 0;
			}
			default -> {
				return 0;
			}
		}
	}

	private Object ownerKey(int kind, String key) {
		return switch (kind) {
			case KIND_PHONE -> service.uuidOf(key);
			case KIND_FEED -> service.feed().ownerOfHandle(key);
			default -> {
				try {
					yield Long.parseLong(key);
				} catch (NumberFormatException e) {
					yield null;
				}
			}
		};
	}

	/**
	 * As fotos que cada jogador pediu desde que entrou ("tipo:chave", as mais antigas saem). Os avisos de "mudou" ({@code AVATAR_STALE}) vão só a
	 * quem pediu aquela chave: mandar a todos espalharia o número de quem trocou de foto, e mandar a quem nunca pediu entregaria números e ligações
	 * entre número e id do scroll.in (achados da revisão de segurança da 1.5).
	 */
	private final Map<UUID, java.util.LinkedHashSet<String>> asked = new HashMap<>();
	private static final int MAX_ASKED = 1000;

	private void remember(UUID who, int kind, String key) {
		java.util.LinkedHashSet<String> set = asked.computeIfAbsent(who, k -> new java.util.LinkedHashSet<>());
		String k = kind + ":" + key;
		set.remove(k);
		set.add(k);
		while (set.size() > MAX_ASKED) {
			set.remove(set.iterator().next());
		}
	}

	private boolean hasAsked(UUID who, int kind, String key) {
		java.util.LinkedHashSet<String> set = asked.get(who);
		return set != null && key != null && set.contains(kind + ":" + key);
	}

	/** Manda "mudou, peça de novo" a quem está no jogo e já pediu essa chave. */
	private void staleTo(PhonePlayer p, int kind, String key) {
		if (p != null && hasAsked(p.getUUID(), kind, key)) {
			PhoneService.send(p, new PhonePayloads.AvatarData(kind, key, PhonePayloads.AVATAR_STALE, new byte[0]));
		}
	}

	/** Tira do limite de trocas por hora quem não troca há mais de uma hora (chamado de tempos em tempos). */
	void prune(long now) {
		sets.values().removeIf(t -> t.isEmpty() || now - t.peekLast() > 3_600_000L);
	}

	void onDisconnect(UUID who) {
		asked.remove(who);
	}

	/** Os bytes das fotos já lidas do disco (pequenas: ~10 KB), para um pedido repetido não ler o disco na thread do servidor. */
	private final java.util.LinkedHashMap<String, byte[]> bytesCache = new java.util.LinkedHashMap<>(64, 0.75f, true);
	private static final int MAX_BYTES_CACHED = 400;

	private byte[] readBytes(int kind, Object owner) throws IOException {
		String k = kind + ":" + owner;
		byte[] b = bytesCache.get(k);
		if (b == null) {
			b = Files.readAllBytes(imagePath(kind, owner));
			bytesCache.put(k, b);
			while (bytesCache.size() > MAX_BYTES_CACHED) {
				bytesCache.remove(bytesCache.keySet().iterator().next());
			}
		}
		return b;
	}

	private static Long parseLong(String key) {
		try {
			return Long.parseLong(key);
		} catch (NumberFormatException e) {
			return null;
		}
	}

	void onGet(PhonePlayer player, PhonePayloads.AvatarGet packet) {
		int kind = packet.kind();
		String key = packet.key();
		UUID viewer = player.getUUID();
		int version = visibleVersion(kind, key, viewer);
		// Só lembra o pedido (para avisar quando a foto mudar) de quem tem relação com o dono: senão pedir mil números ao acaso e esperar avisos
		// diria quais números existem, por fora do limite de números novos por hora (achado da revisão da 1.5).
		if (version != 0 || switch (kind) {
			case KIND_PHONE -> {
				UUID owner = service.uuidOf(key);
				yield owner != null && service.related(viewer, owner);
			}
			case KIND_FEED -> service.feed().ownerOfHandle(key) != null;
			case KIND_GROUP -> {
				Long id = parseLong(key);
				yield id != null && service.memberConversation(viewer, id) != null;
			}
			default -> false;
		}) {
			remember(viewer, kind, key);
		}
		byte[] bytes = new byte[0];
		if (version != 0) {
			Object owner = ownerKey(kind, key);
			try {
				bytes = readBytes(kind, owner);
			} catch (IOException | RuntimeException e) {
				version = 0;
				bytes = new byte[0];
			}
		}
		PhoneService.send(player, new PhonePayloads.AvatarData(kind, key, version, bytes));
	}

	/** Ao entrar: o sinal de que o servidor tem fotos de perfil (o celular só mostra "Foto de perfil" com ele). */
	void onJoin(PhonePlayer player) {
		if (enabled()) {
			PhoneService.send(player, new PhonePayloads.AvatarData(PhonePayloads.AVATAR_HELLO, "", 0, new byte[0]));
		}
	}

	// ------------------------------------------------------------------ trocar

	/** A foto pode virar foto de perfil? Da própria galeria, não apagada; do computador só com {@code avatarAllowComputerPhotos}. */
	boolean eligible(UUID who, PhotoStore.Photo photo) {
		if (photo == null || photo.hidden || !photo.owner.equals(who)) {
			return false;
		}
		// "Câmera" = carimbada pelo servidor com o local e não declarada do computador (a mesma regra do feedPhotoSource=camera).
		return service.settings().avatarAllowComputerPhotos || !photo.imported && photo.dim != null;
	}

	/** As fotos da galeria que podem virar foto de perfil (a resposta é a mesma lista do scroll.in, {@code FeedEligible}). */
	void onEligibleGet(PhonePlayer player) {
		if (!enabled()) {
			return;
		}
		List<Long> ids = new ArrayList<>();
		for (PhotoStore.Photo photo : service.photoStore().gallery(player.getUUID())) {
			if (eligible(player.getUUID(), photo) && ids.size() < PhonePayloads.MAX_GALLERY) {
				ids.add(photo.id);
			}
		}
		PhoneService.send(player, new PhonePayloads.FeedEligible(ids));
	}

	void onSet(PhonePlayer player, PhonePayloads.AvatarSet packet) {
		UUID who = player.getUUID();
		int kind = packet.kind();
		if (!enabled()) {
			PhoneService.notice(player, "handyphone.notice.avatar.off");
			return;
		}
		if (kind != KIND_PHONE && kind != KIND_FEED && kind != KIND_GROUP) {
			return;
		}
		if (!service.canSpeak(player)) {
			return;
		}
		Object target;
		if (kind == KIND_GROUP) {
			PhoneService.Conversation c = service.memberConversation(who, packet.target());
			if (c == null || !c.group) {
				return;
			}
			if (!who.equals(service.ownerOf(c))) {
				PhoneService.notice(player, "handyphone.notice.group_owner_only");
				return;
			}
			target = c.id;
		} else {
			target = who;
		}
		long now = service.now();
		ArrayDeque<Long> times = sets.computeIfAbsent(who, k -> new ArrayDeque<>());
		while (!times.isEmpty() && now - times.peekFirst() > 3_600_000L) {
			times.pollFirst();
		}
		if (times.size() >= SETS_PER_HOUR) {
			PhoneService.notice(player, "handyphone.notice.avatar.rate");
			return;
		}
		times.addLast(now);
		if (packet.photo() == 0) {
			remove(kind, target);
			return;
		}
		PhotoStore.Photo photo = service.photoStore().get(packet.photo());
		// Só foto da própria galeria (não apagada); do computador só se o dono do servidor deixa (avatarAllowComputerPhotos).
		if (!eligible(who, photo)) {
			PhoneService.notice(player, "handyphone.notice.avatar.not_eligible");
			return;
		}
		int x = packet.x(), y = packet.y(), size = packet.size();
		int generation = service.generationOf(who);
		int epoch = epochOf(kind, target);
		service.runPhotoWork(() -> {
			// A thread de fotos só grava um arquivo à parte; quem põe no lugar é a thread do servidor (finishSet), e só se nada mudou no meio.
			// Assim uma falha, um wipe, uma remoção ou outra troca no meio nunca apagam nem sobrescrevem a foto que vale.
			Path file = imagePath(kind, target);
			Path pending = file.resolveSibling(file.getFileName() + "." + Long.toHexString(random.nextLong()) + ".new");
			boolean ok;
			try {
				BufferedImage full = PhotoCodec.decodeStored(service.photoStore().read(photo, false));
				byte[] jpeg = crop(full, x, y, size);
				Files.createDirectories(folder());
				Files.write(pending, jpeg);
				ok = true;
			} catch (Throwable e) {
				HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't make the profile photo of {}", who, e);
				ok = false;
			}
			boolean done = ok;
			service.runOnServer(() -> finishSet(who, kind, target, done, generation, epoch, pending));
		}, () -> PhoneService.notice(player, "handyphone.notice.photo.worker_busy"));
	}

	/** Conta as mudanças de cada foto (troca concluída ou remoção): uma troca que começou antes de outra mudança não vale mais. */
	private final Map<String, Integer> epochs = new HashMap<>();

	private int epochOf(int kind, Object target) {
		return epochs.getOrDefault(kind + ":" + target, 0);
	}

	private void bumpEpoch(int kind, Object target) {
		epochs.merge(kind + ":" + target, 1, Integer::sum);
	}

	private void finishSet(UUID who, int kind, Object target, boolean ok, int generation, int epoch, Path pending) {
		PhonePlayer player = service.online(who);
		// Um wipe, uma remoção ou outra troca no meio, o grupo apagado ou com outro dono: a foto nova não vale.
		boolean gone = generation != service.generationOf(who) || epoch != epochOf(kind, target) || kind == KIND_GROUP
			&& (service.conversationById((Long) target) == null || !who.equals(service.ownerOf(service.conversationById((Long) target))));
		if (ok && !gone && !locked) {
			try {
				Files.move(pending, imagePath(kind, target), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException | RuntimeException e) {
				HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't put the profile photo of {} in place", who, e);
				ok = false;
			}
		}
		if (!ok || gone || locked) {
			try {
				Files.deleteIfExists(pending);
			} catch (IOException ignored) {
				// fica um .new órfão; não aparece para ninguém
			}
			if (player != null && !gone) {
				PhoneService.notice(player, "handyphone.notice.avatar.failed");
			}
			return;
		}
		bumpEpoch(kind, target);
		int version = 1 + random.nextInt(Integer.MAX_VALUE - 1);
		switch (kind) {
			case KIND_PHONE -> data.phone.put((UUID) target, version);
			case KIND_FEED -> data.feed.put((UUID) target, version);
			default -> data.group.put((Long) target, version);
		}
		dirty = true;
		changed(kind, target);
	}

	/** Recorta o quadrado (em pixels da foto, corrigido para dentro dela) e reduz para {@link #SIZE}. */
	static byte[] crop(BufferedImage full, int x, int y, int size) throws IOException {
		int w = full.getWidth(), h = full.getHeight();
		int s = Math.min(Math.max(16, size), Math.min(w, h));
		int cx = Math.max(0, Math.min(x, w - s)), cy = Math.max(0, Math.min(y, h - s));
		BufferedImage out = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(full.getSubimage(cx, cy, s, s), 0, 0, SIZE, SIZE, null);
		g.dispose();
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		ImageWriteParam param = writer.getDefaultWriteParam();
		param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
		param.setCompressionQuality(0.85f);
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(bytes)) {
			writer.setOutput(stream);
			writer.write(null, new IIOImage(out, null, null), param);
		} finally {
			writer.dispose();
		}
		return bytes.toByteArray();
	}

	// ------------------------------------------------------------------ tirar

	/** Tira a foto (o dono, o administrador, um wipe, o grupo apagado). Devolve se havia. */
	boolean remove(int kind, Object target) {
		Integer old = switch (kind) {
			case KIND_PHONE -> data.phone.remove((UUID) target);
			case KIND_FEED -> data.feed.remove((UUID) target);
			default -> data.group.remove((Long) target);
		};
		bumpEpoch(kind, target);
		if (old == null) {
			return false;
		}
		dirty = true;
		try {
			Files.deleteIfExists(imagePath(kind, target));
		} catch (IOException | RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't delete a profile photo file", e);
		}
		changed(kind, target);
		return true;
	}

	boolean has(int kind, Object target) {
		return switch (kind) {
			case KIND_PHONE -> data.phone.containsKey((UUID) target);
			case KIND_FEED -> data.feed.containsKey((UUID) target);
			default -> data.group.containsKey((Long) target);
		};
	}

	/** Copia as fotos de perfil da conta para a pasta de prova do wipe (antes de apagar). */
	void archive(UUID who, Path dir) throws IOException {
		for (int kind : new int[] {KIND_PHONE, KIND_FEED}) {
			if (has(kind, who)) {
				Path src = imagePath(kind, who);
				if (Files.exists(src)) {
					Files.createDirectories(dir);
					Files.copy(src, dir.resolve(src.getFileName()), StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
	}

	/**
	 * Avisa quem está no jogo e já pediu essa foto que ela mudou: o celular joga fora a que tinha e pede de novo quando for desenhar. Só a quem
	 * pediu ({@link #asked}): quem nunca pediu não tem nada guardado e não pode ficar sabendo do número.
	 */
	void changed(int kind, Object target) {
		String key = switch (kind) {
			case KIND_PHONE -> service.numberOf((UUID) target);
			case KIND_FEED -> service.feed().handle((UUID) target);
			default -> String.valueOf(target);
		};
		bytesCache.remove(kind + ":" + target);
		if (key == null || key.isEmpty()) {
			return;
		}
		for (PhonePlayer p : service.onlinePlayers()) {
			staleTo(p, kind, key);
		}
	}

	/**
	 * Mudou se {@code viewer} pode ver a foto do celular de {@code owner} (contato salvo ou tirado, primeira mensagem, entrou ou saiu de um grupo):
	 * o celular dele esquece o que tinha (talvez um "sem foto" de antes) e pede de novo. Sem foto, nada a avisar.
	 */
	/** O número de alguém mudou (1.8): quem tinha a foto guardada pelo número antigo recebe "mudou" (a nova vem pela chave nova). */
	void numberChanged(String old) {
		for (PhonePlayer p : service.onlinePlayers()) {
			staleTo(p, KIND_PHONE, old);
		}
	}

	void visibilityChanged(UUID owner, UUID viewer) {
		if (owner == null || viewer == null || owner.equals(viewer) || !data.phone.containsKey(owner)) {
			return;
		}
		staleTo(service.online(viewer), KIND_PHONE, service.numberOf(owner));
	}

	/** {@code who} entrou ou saiu do grupo: ele e os outros membros passam (ou deixam) de se ver; a foto do grupo também. */
	void membershipChanged(UUID who, PhoneService.Conversation c) {
		for (UUID m : c.members) {
			visibilityChanged(m, who);
			visibilityChanged(who, m);
		}
		if (data.group.containsKey(c.id)) {
			staleTo(service.online(who), KIND_GROUP, String.valueOf(c.id));
		}
	}

	/** Copia a foto do grupo para a pasta de prova (antes de o administrador a tirar). */
	void archiveGroup(long group, Path dir) throws IOException {
		Path src = imagePath(KIND_GROUP, group);
		if (Files.exists(src)) {
			Files.createDirectories(dir);
			Files.copy(src, dir.resolve(src.getFileName()), StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/**
	 * {@code blocker} bloqueou ou desbloqueou {@code target}: só o celular de quem bloqueou esquece a foto do número do outro (e recebe "sem foto"
	 * ao pedir de novo). O bloqueado não recebe nada (não pode perceber), e a foto do scroll.in não é avisada aqui: mandar o id do scroll.in junto
	 * com o bloqueio de um número ligaria os dois.
	 */
	void onBlockChanged(UUID blocker, UUID target) {
		if (data.phone.containsKey(target)) {
			staleTo(service.online(blocker), KIND_PHONE, service.numberOf(target));
		}
	}

	/** Testes: a versão crua guardada (0 = sem foto). */
	int versionOf(int kind, Object target) {
		Integer v = switch (kind) {
			case KIND_PHONE -> data.phone.get((UUID) target);
			case KIND_FEED -> data.feed.get((UUID) target);
			default -> data.group.get((Long) target);
		};
		return v == null ? 0 : v;
	}
}
