package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.audio.Channel;
import net.minecraft.client.Camera;
import org.joml.Vector3f;
import dev.migzu.handyphone.HandyPhoneCore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * O som do jogo nos clipes (1.6 B): em vez de gravar a saída do OpenAL (impossível: o "loopback" é um dispositivo à parte, ver o teste
 * técnico), registra <b>o que o jogo mandou tocar</b> e quando: o arquivo OGG, a posição, o volume e o tom já calculados (volume geral e da
 * categoria do jogador inclusos), o alcance, se é relativo ao ouvinte e se repete, e as mudanças de sons que se movem. Ao parar, o
 * {@link ClipAudioMix} decodifica os mesmos OGG e mistura, com distância e lado pela posição do ouvinte a cada quadro gravado.
 *
 * <p>Sem gravar o custo é só o mapa dos canais ativos (um registro por som tocado, solto quando o canal acaba): os sons que já tocavam
 * antes de a gravação começar (música, chuva, um som em laço) entram também, do ponto em que estavam. Fica de fora, de propósito: os sons
 * do próprio celular (namespace {@code handyphone}). Os ganchos rodam na thread de som do jogo.
 */
public final class ClipSounds {
	private ClipSounds() {
	}

	/** Um estado de um som num instante (volume e tom já calculados pelo jogo, posição no mundo ou relativa). */
	record State(long nanos, float volume, float pitch, double x, double y, double z) {
	}

	/** Um som tocado num canal. */
	static final class Track {
		final ResourceLocation file;
		final boolean relative, looping, attenuated;
		final float range;
		/** Quando começou a tocar de fato ({@code Channel.play}); antes disso, o momento em que foi configurado. */
		volatile long startNanos;
		/**
		 * Ainda sendo configurado (1.21.1): o registro nasce antes de o jogo dar ao canal o tom, o volume e a posição calculados, que chegam
		 * pelos ganchos do {@code Channel} e substituem o primeiro estado em vez de somar um novo; {@code Channel.play} encerra.
		 */
		private boolean configuring = true;
		volatile long endNanos = Long.MAX_VALUE;
		private final List<State> states = new ArrayList<>(2);
		private float volume, pitch;
		private double x, y, z;

		Track(ResourceLocation file, boolean relative, boolean looping, boolean attenuated, float range, float volume, float pitch, Vec3 pos, long now) {
			this.file = file;
			this.relative = relative;
			this.looping = looping;
			this.attenuated = attenuated;
			this.range = range;
			this.volume = volume;
			this.pitch = pitch;
			this.x = pos.x;
			this.y = pos.y;
			this.z = pos.z;
			this.startNanos = now;
			states.add(new State(now, volume, pitch, x, y, z));
		}

		synchronized void change(long now, Float newVolume, Float newPitch, Vec3 pos) {
			if (newVolume != null) {
				volume = newVolume;
			}
			if (newPitch != null) {
				pitch = newPitch;
			}
			if (pos != null) {
				x = pos.x;
				y = pos.y;
				z = pos.z;
			}
			// Um som que se move muda a cada tick: guarda no máximo um estado a cada 50 ms (o bastante para a mistura).
			State last = states.get(states.size() - 1);
			if (configuring) {
				states.set(0, new State(last.nanos(), volume, pitch, x, y, z));
			} else if (now - last.nanos() < 50_000_000L && states.size() > 1) {
				states.set(states.size() - 1, new State(last.nanos(), volume, pitch, x, y, z));
			} else if (states.size() < 4000) {
				states.add(new State(now, volume, pitch, x, y, z));
			}
		}

		synchronized List<State> states() {
			return List.copyOf(states);
		}
	}

	/** Posição e orientação do ouvinte (a câmera) num instante. */
	record Listener(long nanos, double x, double y, double z, double rx, double ry, double rz) {
	}

	/** O que foi gravado entre o começo e o fim de uma gravação. */
	record Session(long startNanos, long endNanos, List<Track> tracks, List<Listener> listener) {
	}

	private static final Map<Channel, Track> ACTIVE = new ConcurrentHashMap<>();
	private static volatile List<Track> recording;
	private static volatile List<Listener> listener;
	private static long sessionStart;

	/**
	 * Gancho: o jogo vai configurar um canal para tocar um som (thread de som, antes do tom, do volume e da posição, que chegam por
	 * {@link #onVolume}, {@link #onPitch} e {@link #onPosition}). O alcance e a repetição são calculados como o {@code SoundEngine.play} do
	 * 1.21.1 faz.
	 */
	public static void onPlay(SoundInstance instance, Channel channel) {
		try {
			ResourceLocation id = instance.getLocation();
			Sound sound = instance.getSound();
			if (id == null || sound == null || HandyPhoneCore.MOD_ID.equals(id.getNamespace())) {
				return;
			}
			float range = Math.max(instance.getVolume(), 1.0F) * sound.getAttenuationDistance();
			boolean looping = instance.isLooping() && instance.getDelay() == 0;
			Track track = new Track(sound.getPath(), instance.isRelative(), looping,
				instance.getAttenuation() == SoundInstance.Attenuation.LINEAR, range, 0f, 1f,
				new Vec3(instance.getX(), instance.getY(), instance.getZ()), System.nanoTime());
			ACTIVE.put(channel, track);
			List<Track> rec = recording;
			if (rec != null) {
				synchronized (rec) {
					rec.add(track);
				}
			}
		} catch (RuntimeException e) {
			// Nunca atrapalhar o som do jogo.
		}
	}

	public static void onStarted(Channel channel) {
		Track track = ACTIVE.get(channel);
		if (track != null) {
			synchronized (track) {
				if (track.configuring) {
					track.configuring = false;
					track.startNanos = System.nanoTime();
				}
			}
		}
	}

	public static void onVolume(Channel channel, float volume) {
		Track track = ACTIVE.get(channel);
		if (track != null) {
			track.change(System.nanoTime(), volume, null, null);
		}
	}

	public static void onPitch(Channel channel, float pitch) {
		Track track = ACTIVE.get(channel);
		if (track != null) {
			track.change(System.nanoTime(), null, pitch, null);
		}
	}

	public static void onPosition(Channel channel, Vec3 pos) {
		Track track = ACTIVE.get(channel);
		if (track != null) {
			track.change(System.nanoTime(), null, null, pos);
		}
	}

	public static void onStopped(Channel channel) {
		Track track = ACTIVE.remove(channel);
		if (track != null) {
			track.endNanos = System.nanoTime();
		}
	}

	/** Começa a guardar (o instante do primeiro quadro do vídeo); os sons que já tocam entram junto. */
	static synchronized void startSession(long startNanos) {
		List<Track> rec = new ArrayList<>(ACTIVE.values());
		sessionStart = startNanos;
		listener = new ArrayList<>();
		recording = rec;
	}

	/**
	 * O ouvinte num quadro gravado (thread de renderização). O 1.20.1 não guarda a orientação do ouvinte para ler depois: o jogo a tira da
	 * câmera principal ({@code SoundEngine.updateSource}), então ela vem daqui (direita = frente x cima, como o {@code ListenerTransform} do 1.21).
	 */
	static void sampleListener(Camera camera) {
		List<Listener> list = listener;
		if (list == null || camera == null || !camera.isInitialized()) {
			return;
		}
		Vec3 p = camera.getPosition();
		Vector3f r = new Vector3f(camera.getLookVector()).cross(camera.getUpVector());
		synchronized (list) {
			list.add(new Listener(System.nanoTime(), p.x, p.y, p.z, r.x, r.y, r.z));
		}
	}

	/** Para de guardar e devolve o que foi gravado (null se não havia gravação). */
	static synchronized Session endSession(long endNanos) {
		List<Track> rec = recording;
		List<Listener> list = listener;
		recording = null;
		listener = null;
		if (rec == null) {
			return null;
		}
		synchronized (rec) {
			synchronized (list) {
				return new Session(sessionStart, endNanos, List.copyOf(rec), List.copyOf(list));
			}
		}
	}

	/** Quantos canais estão sendo acompanhados (medição e testes). */
	public static int activeCount() {
		return ACTIVE.size();
	}
}
