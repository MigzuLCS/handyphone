package dev.migzu.handyphone.server;

import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.net.PhonePayloads.VideoSlot;
import dev.migzu.handyphone.net.PhonePayloads.VideoState;
import dev.migzu.handyphone.photo.PhotoCodec;
import dev.migzu.handyphone.photo.PhotoCodec.PhotoException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Videochamada (1.8): a câmera de cada participante de uma ligação atendida. O servidor só repassa os quadros JPEG que chegam, na
 * hora, a quem está na mesma chamada (nada vai ao disco) e manda a cada um o {@link VideoState} do ponto de vista dele.
 *
 * <p>Regras: só quem está na ligação atendida liga a câmera; no máximo {@code maxVideoParticipants} câmeras ligadas ou pausadas por
 * chamada (as outras ficam só na voz); silenciado pelo administrador não manda vídeo; bloqueio em qualquer sentido = os dois não se veem
 * (como a voz); {@code crossDimensionCalls=false} = só se veem na mesma dimensão. Com 3 ou mais câmeras, todos mandam no tamanho da
 * grade. Cada quadro passa por um balde de quadros (fps do tamanho em uso) e um de bytes ({@code videoMaxKBps}) e pela leitura do
 * cabeçalho do JPEG (só JPEG básico, sem decodificar, dimensões até o tamanho em uso); quadro fora disso é descartado em silêncio.
 *
 * <p>Tudo na thread do servidor. A queda é limpa porque o estado não segue as ligações por eventos: o {@link CallService} chama
 * {@link #reconcile()} a cada vez que refaz o retrato de voz (toda mudança de ligação, a cada 4 ticks com ligação, sair do jogo, mudar
 * de dimensão, bloqueio, silenciamento, wipe); câmera de quem não está mais numa ligação atendida sai, e quem viu algo mudar recebe o
 * estado novo.
 */
final class VideoService {
	/** Depois de a chamada passar para a grade, quadros no tamanho cheio ainda valem por este tempo (os que já estavam a caminho). */
	static final long GRID_GRACE_MS = 2000;

	private static final class Camera {
		final long call;
		int state;
		double frames;
		double bytes;
		long last;

		Camera(long call, double frames, double bytes, long now) {
			this.call = call;
			this.frames = frames;
			this.bytes = bytes;
			this.last = now;
		}
	}

	private final PhoneService owner;
	private final Map<UUID, Camera> cameras = new HashMap<>();
	/** Quem está com a tela da chamada à vista (conta -> chamada): só esses recebem quadros. */
	private final Map<UUID, Long> watchers = new HashMap<>();
	/** O último estado mandado a cada um, por chamada: só vai pacote quando o que a pessoa vê muda. */
	private final Map<Long, Map<UUID, VideoState>> sent = new HashMap<>();
	/** Desde quando a chamada está na grade (ausente = tamanho cheio). */
	private final Map<Long, Long> gridSince = new HashMap<>();
	/** Contadores para os testes e o diagnóstico. */
	long relayed, dropped;

	VideoService(PhoneService owner) {
		this.owner = owner;
	}

	private CallService calls() {
		return owner.callService();
	}

	boolean available() {
		return PhoneService.config().videoCallsEnabled && calls().available();
	}

	PhonePayloads.VideoInfo info() {
		return new PhonePayloads.VideoInfo(available(), PhoneService.config().maxVideoParticipants, PhoneService.config().videoMaxKBps);
	}

	// ------------------------------------------------------------------ pedidos do celular

	/** Liga, pausa ou desliga a própria câmera e diz se o celular está mostrando o vídeo dos outros. */
	void onCamera(UUID who, long call, int state, boolean watching) {
		if (state != PhonePayloads.VIDEO_ON && state != PhonePayloads.VIDEO_PAUSED) {
			state = PhonePayloads.VIDEO_OFF;
		}
		long mine = calls().activeCallOf(who);
		if (mine == 0 || mine != call) {
			return;
		}
		if (watching) {
			watchers.put(who, call);
		} else {
			watchers.remove(who);
		}
		Camera camera = cameras.get(who);
		if (state == PhonePayloads.VIDEO_OFF) {
			if (camera != null) {
				cameras.remove(who);
				publish(call);
			}
			return;
		}
		if (!available()) {
			return;
		}
		if (owner.isMuted(who)) {
			if (camera == null) {
				calls().deliverTo(who, new PhonePayloads.Notice("handyphone.notice.muted_short"));
			}
			return;
		}
		if (camera == null || camera.call != call) {
			if (holders(call) >= PhoneService.config().maxVideoParticipants) {
				calls().deliverTo(who, new PhonePayloads.Notice("handyphone.notice.video_full"));
				// O estado de novo (sem a câmera): o celular que ligou a dele por conta própria volta atrás.
				sent.computeIfAbsent(call, k -> new HashMap<>()).remove(who);
				publish(call);
				return;
			}
			long now = owner.now();
			camera = new Camera(call, PhonePayloads.VIDEO_FPS, maxBytes(), now);
			cameras.put(who, camera);
		}
		if (camera.state != state) {
			camera.state = state;
			publish(call);
		}
	}

	/** Um quadro da própria câmera: confere e repassa aos outros da chamada. */
	void onFrame(UUID who, long call, int seq, byte[] jpeg) {
		Camera camera = cameras.get(who);
		if (camera == null || camera.call != call || camera.state != PhonePayloads.VIDEO_ON || !available()) {
			dropped++;
			return;
		}
		boolean grid = live(call) >= 3;
		int fps = grid ? PhonePayloads.VIDEO_GRID_FPS : PhonePayloads.VIDEO_FPS;
		long now = owner.now();
		double seconds = Math.max(0, (now - camera.last) / 1000.0);
		camera.last = now;
		// Rajada de um segundo no máximo: quem segurou quadros não manda o dobro depois.
		camera.frames = Math.min(fps, camera.frames + seconds * fps);
		camera.bytes = Math.min(maxBytes(), camera.bytes + seconds * maxBytes());
		if (camera.frames < 1 || camera.bytes < jpeg.length) {
			dropped++;
			return;
		}
		int[] size;
		try {
			size = PhotoCodec.baselineJpegSize(jpeg);
		} catch (PhotoException e) {
			dropped++;
			return;
		}
		Long since = gridSince.get(call);
		boolean gridSize = since != null && now - since > GRID_GRACE_MS;
		int maxW = gridSize ? PhonePayloads.VIDEO_GRID_W : PhonePayloads.VIDEO_W;
		int maxH = gridSize ? PhonePayloads.VIDEO_GRID_H : PhonePayloads.VIDEO_H;
		if (size[0] > maxW || size[1] > maxH) {
			dropped++;
			return;
		}
		camera.frames -= 1;
		camera.bytes -= jpeg.length;
		PhonePayloads.VideoRelay relay = new PhonePayloads.VideoRelay(call, owner.numberOf(who), seq, jpeg);
		for (UUID viewer : calls().activeMembers(call)) {
			if (!viewer.equals(who) && watchers.getOrDefault(viewer, 0L) == call && canSee(viewer, who)) {
				calls().deliverTo(viewer, relay);
				relayed++;
			}
		}
	}

	// ------------------------------------------------------------------ estado

	/** {@code viewer} pode ver o vídeo de {@code sender}? Bloqueio em qualquer sentido não; outra dimensão, só se a config deixa. */
	private boolean canSee(UUID viewer, UUID sender) {
		if (owner.isBlocked(viewer, sender) || owner.isBlocked(sender, viewer)) {
			return false;
		}
		if (!PhoneService.config().crossDimensionCalls) {
			LocationService.Pos a = owner.locationOf(viewer), b = owner.locationOf(sender);
			return a != null && b != null && a.dimension().equals(b.dimension());
		}
		return true;
	}

	private double maxBytes() {
		return PhoneService.config().videoMaxKBps * 1024.0;
	}

	/** Câmeras ligadas ou pausadas na chamada. */
	private int holders(long call) {
		int count = 0;
		for (Camera camera : cameras.values()) {
			if (camera.call == call) {
				count++;
			}
		}
		return count;
	}

	/** Câmeras ligadas (mandando) na chamada: só elas contam para a grade; pausada não (decisão do Migzu, 2026-12-12). */
	private int live(long call) {
		int count = 0;
		for (Camera camera : cameras.values()) {
			if (camera.call == call && camera.state == PhonePayloads.VIDEO_ON) {
				count++;
			}
		}
		return count;
	}

	/** O que {@code viewer} vê do vídeo da chamada. */
	VideoState viewFor(long call, UUID viewer) {
		int holders = holders(call);
		boolean grid = live(call) >= 3;
		Camera mineCam = cameras.get(viewer);
		int mine = mineCam != null && mineCam.call == call ? mineCam.state : PhonePayloads.VIDEO_OFF;
		boolean slotFree = available() && (mine != PhonePayloads.VIDEO_OFF || holders < PhoneService.config().maxVideoParticipants);
		List<VideoSlot> slots = new ArrayList<>();
		for (UUID other : calls().activeMembers(call)) {
			Camera camera = cameras.get(other);
			if (other.equals(viewer) || camera == null || camera.call != call || owner.isBlocked(viewer, other) || owner.isBlocked(other, viewer)) {
				continue;
			}
			// Em outra dimensão sem permissão: aparece pausada (a voz também não chega).
			slots.add(new VideoSlot(owner.numberOf(other), canSee(viewer, other) ? camera.state : PhonePayloads.VIDEO_PAUSED));
		}
		return grid
			? new VideoState(call, mine, slotFree, PhonePayloads.VIDEO_GRID_W, PhonePayloads.VIDEO_GRID_H, PhonePayloads.VIDEO_GRID_FPS, slots)
			: new VideoState(call, mine, slotFree, PhonePayloads.VIDEO_W, PhonePayloads.VIDEO_H, PhonePayloads.VIDEO_FPS, slots);
	}

	/**
	 * Tira as câmeras que não podem mais estar ligadas (a pessoa saiu da ligação, ela acabou, silenciamento, recurso desligado) e manda o
	 * estado a quem viu algo mudar. Barato sem vídeo: só olha as chamadas que têm ou tiveram câmera.
	 */
	void reconcile() {
		watchers.entrySet().removeIf(e -> calls().activeCallOf(e.getKey()) != e.getValue());
		if (cameras.isEmpty() && sent.isEmpty()) {
			return;
		}
		boolean on = available();
		Set<Long> touched = new HashSet<>(sent.keySet());
		for (Iterator<Map.Entry<UUID, Camera>> it = cameras.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<UUID, Camera> entry = it.next();
			touched.add(entry.getValue().call);
			if (!on || calls().activeCallOf(entry.getKey()) != entry.getValue().call || owner.isMuted(entry.getKey())) {
				it.remove();
			}
		}
		for (long call : touched) {
			publish(call);
		}
	}

	/** Manda a cada participante o estado de vídeo da chamada, se mudou para ele; quem saiu dela recebe "sem vídeo". */
	private void publish(long call) {
		boolean any = false;
		for (Camera camera : cameras.values()) {
			if (camera.call == call) {
				any = true;
				break;
			}
		}
		Map<UUID, VideoState> before = sent.getOrDefault(call, Map.of());
		Map<UUID, VideoState> now = new HashMap<>();
		List<UUID> members = calls().activeMembers(call);
		if (any) {
			for (UUID member : members) {
				now.put(member, viewFor(call, member));
			}
		}
		for (Map.Entry<UUID, VideoState> entry : now.entrySet()) {
			if (!entry.getValue().equals(before.get(entry.getKey()))) {
				calls().deliverTo(entry.getKey(), entry.getValue());
			}
		}
		for (UUID gone : before.keySet()) {
			if (!now.containsKey(gone)) {
				// Saiu da chamada ou ninguém mais tem câmera: "sem vídeo", para o celular largar os quadros.
				calls().deliverTo(gone, members.contains(gone) ? viewFor(call, gone) : VideoState.NONE);
			}
		}
		if (now.isEmpty()) {
			sent.remove(call);
			gridSince.remove(call);
		} else {
			sent.put(call, now);
			if (live(call) >= 3) {
				gridSince.putIfAbsent(call, owner.now());
			} else {
				gridSince.remove(call);
			}
		}
	}

	/** O servidor está parando. */
	void shutdown() {
		cameras.clear();
		watchers.clear();
		sent.clear();
		gridSince.clear();
	}

	/** A câmera de uma conta agora (testes): {@code VIDEO_*}. */
	int cameraOf(UUID who) {
		Camera camera = cameras.get(who);
		return camera == null ? PhonePayloads.VIDEO_OFF : camera.state;
	}
}
