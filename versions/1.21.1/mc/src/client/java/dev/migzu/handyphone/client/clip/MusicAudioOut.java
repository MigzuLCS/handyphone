package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.audio.Channel;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.os.LocalMusic;
import dev.migzu.handyphone.client.os.MusicOut;
import dev.migzu.handyphone.client.os.MusicTrack;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.JukeboxPlayable;
import net.minecraft.world.item.JukeboxSong;

/**
 * O som do app Música (1.7) pelo motor de som do jogo, só para o próprio jogador: um disco do jogo (o próprio som do disco, dos recursos
 * do jogo de quem joga; nada da Mojang vai no jar) ou um OGG da pasta {@code handyphone/music/}. Em fluxo (o jogo lê aos poucos, sem
 * decodificar a música inteira), categoria Discos, volume = o volume geral de mídia do celular. Pular para um ponto = abrir de novo e
 * descartar o começo numa thread própria.
 *
 * <p>"Acabou" só quando o fluxo chegou ao fim; o som sumir de outro jeito (saiu do mundo, o jogo recarregou os sons) é {@link #lost()}.
 */
public final class MusicAudioOut implements MusicOut {
	public static final MusicAudioOut INSTANCE = new MusicAudioOut();
	private static final ResourceLocation FILE_SOUND = ResourceLocation.fromNamespaceAndPath(HandyPhoneCore.MOD_ID, "clip.audio");
	/** Pulos de posição e abertura dos arquivos: fora da thread do jogo e da de som. */
	private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HandyPhone-Music");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY - 1);
		return t;
	});
	/** Se o canal não começou em tanto tempo (arquivo estragado, recurso sumido), o som está perdido. */
	private static final long START_GRACE_NANOS = 8_000_000_000L;

	private volatile Song current;
	private volatile float volume = 0.7f;
	private volatile List<MusicTrack> discs = List.of();
	private Object discsFor;

	private MusicAudioOut() {
	}

	/** Um som de música tocando. Tickável: o jogo refaz o volume a cada tick, e um "voltar" do menu de pausa não despausa o que o jogador pausou. */
	static final class Song extends AbstractSoundInstance implements TickableSoundInstance {
		final MusicTrack track;
		final long fromMs;
		final long createdNanos = System.nanoTime();
		volatile Channel channel;
		/** O acesso do jogo ao canal pela fila da thread de som: pausar, despausar e perguntar só passam por ele. */
		volatile ChannelAccess.ChannelHandle handle;
		/** O que a thread de som viu da última vez que perguntou ao canal (começa tocando). */
		volatile boolean audioPlaying = true;
		volatile long startNanos;
		volatile boolean eof;
		volatile boolean paused;
		volatile boolean stopped;
		/** Tempo pausado (pelo jogador ou pelo jogo) desde o começo, e quando a pausa atual começou (0 = tocando). */
		volatile long pausedNanos, pausedSince;

		Song(MusicTrack track, long fromMs, ResourceLocation sound) {
			super(sound, SoundSource.RECORDS, RandomSource.create());
			this.track = track;
			this.fromMs = fromMs;
			this.relative = true;
			this.looping = false;
			this.attenuation = SoundInstance.Attenuation.NONE;
		}

		@Override
		public float getVolume() {
			return INSTANCE.volume;
		}

		@Override
		public boolean isStopped() {
			return stopped;
		}

		@Override
		public void tick() {
			ChannelAccess.ChannelHandle h = handle;
			if (h == null || startNanos == 0) {
				return;
			}
			// O canal (OpenAL) só se toca pela fila da thread de som: a pergunta vai lá e a resposta chega no tick seguinte.
			h.execute(ch -> {
				boolean playingNow = ch.playing();
				if (paused && playingNow) {
					// O jogo despausou tudo (saiu do menu de pausa): o que o jogador pausou continua pausado.
					ch.pause();
					playingNow = false;
				}
				audioPlaying = playingNow;
			});
			boolean playingNow = audioPlaying;
			long now = System.nanoTime();
			if (!playingNow && pausedSince == 0 && !eof) {
				pausedSince = now;
			} else if (playingNow && pausedSince != 0) {
				pausedNanos += now - pausedSince;
				pausedSince = 0;
			}
		}

		/** O fluxo pronto: se o jogador já parou este som enquanto abria, fecha o arquivo na hora (o jogo não o fecharia) e entrega um fluxo vazio. */
		AudioStream finish(Tracked stream) {
			if (stopped) {
				try {
					stream.close();
				} catch (IOException | RuntimeException e) {
					// já era
				}
				return new EmptyStream();
			}
			return stream;
		}

		long positionMs() {
			if (startNanos == 0) {
				return fromMs;
			}
			long now = System.nanoTime();
			long pausedNow = pausedSince != 0 ? now - pausedSince : 0;
			return fromMs + Math.max(0, now - startNanos - pausedNanos - pausedNow) / 1_000_000L;
		}

		/**
		 * O fluxo deste som (como o {@code ClipAudioOut}): o jogo puro não tem como entregar um fluxo próprio e este módulo não cita
		 * carregador, por isso sem {@code @Override}. No NeoForge substitui o {@code SoundInstance.getStream}.
		 */
		public CompletableFuture<AudioStream> getStream(SoundBufferLibrary soundBuffers, net.minecraft.client.resources.sounds.Sound sound, boolean looping) {
			return getAudioStream(soundBuffers, sound.getPath(), looping);
		}

		/** O mesmo, com a assinatura da Fabric API ({@code FabricSoundInstance.getAudioStream}). */
		public CompletableFuture<AudioStream> getAudioStream(SoundBufferLibrary loader, ResourceLocation id, boolean repeat) {
			if (track.disc()) {
				return loader.getStream(id, false).thenApplyAsync(s -> finish(new Tracked(skip(s, fromMs, this), this)), WORK);
			}
			return CompletableFuture.supplyAsync(() -> {
				if (stopped) {
					return new EmptyStream();
				}
				Path file = LocalMusicHolder.file(track);
				if (file == null) {
					throw new IllegalStateException("Music file is gone");
				}
				try {
					InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
					try {
						return finish(new Tracked(skip(new JOrbisAudioStream(in), fromMs, this), this));
					} catch (IOException | RuntimeException e) {
						in.close();
						throw e;
					}
				} catch (IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			}, WORK);
		}
	}

	/** O fluxo, contando quando chega ao fim (o "acabou" de verdade). */
	private static final class Tracked implements AudioStream {
		private final AudioStream in;
		private final Song song;

		Tracked(AudioStream in, Song song) {
			this.in = in;
			this.song = song;
		}

		@Override
		public AudioFormat getFormat() {
			return in.getFormat();
		}

		@Override
		public ByteBuffer read(int size) throws IOException {
			ByteBuffer b = in.read(size);
			if (b == null || !b.hasRemaining()) {
				song.eof = true;
			}
			return b;
		}

		@Override
		public void close() throws IOException {
			in.close();
		}
	}

	/** Um fluxo sem nenhum dado: o que sobra quando o som já foi parado antes de o arquivo abrir. */
	private static final class EmptyStream implements AudioStream {
		@Override
		public AudioFormat getFormat() {
			return new AudioFormat(44100f, 16, 1, true, false);
		}

		@Override
		public ByteBuffer read(int size) {
			return ByteBuffer.allocate(0);
		}

		@Override
		public void close() {
		}
	}

	/** Descarta o começo do fluxo até {@code ms} (pular para um ponto da música); para na hora se o som foi parado. */
	private static AudioStream skip(AudioStream s, long ms, Song song) {
		if (ms <= 0) {
			return s;
		}
		try {
			AudioFormat f = s.getFormat();
			long bytes = (long) (ms / 1000.0 * f.getSampleRate()) * f.getChannels() * 2;
			while (bytes > 0 && !song.stopped) {
				ByteBuffer b = s.read((int) Math.min(64 * 1024, bytes));
				if (b == null || !b.hasRemaining()) {
					break;
				}
				bytes -= b.remaining();
			}
		} catch (IOException | RuntimeException e) {
			HandyPhoneCore.LOGGER.debug("HandyPhone: couldn't skip in a music stream", e);
		}
		return s;
	}

	/** A pasta de músicas (a mesma do {@code PhoneOS}), para achar o arquivo de uma faixa só pelo nome, com as regras da pasta. */
	public static final class LocalMusicHolder {
		static volatile LocalMusic music;

		public static void set(LocalMusic m) {
			music = m;
		}

		static Path file(MusicTrack track) {
			LocalMusic m = music;
			return m == null ? null : m.file(track.fileName());
		}
	}

	// ------------------------------------------------------------------ MusicOut

	@Override
	public List<MusicTrack> discs() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return discs;
		}
		Object key = mc.level.registryAccess();
		if (key != discsFor) {
			try {
				discs = readDiscs(mc);
				discsFor = key;
			} catch (RuntimeException e) {
				HandyPhoneCore.LOGGER.debug("HandyPhone: couldn't list the music discs", e);
			}
		}
		return discs;
	}

	/** Os discos do jogo (também os de pacotes de dados), na ordem do registro, com o desenho do item como capa. */
	private static List<MusicTrack> readDiscs(Minecraft mc) {
		Registry<JukeboxSong> songs = mc.level.registryAccess().registryOrThrow(Registries.JUKEBOX_SONG);
		java.util.Map<ResourceKey<JukeboxSong>, Item> items = new java.util.HashMap<>();
		for (Item item : BuiltInRegistries.ITEM) {
			JukeboxPlayable p = item.components().get(DataComponents.JUKEBOX_PLAYABLE);
			if (p != null) {
				items.putIfAbsent(p.song().key(), item);
			}
		}
		List<MusicTrack> out = new ArrayList<>();
		songs.holders().forEach(holder -> {
			JukeboxSong song = holder.value();
			ResourceKey<JukeboxSong> key = holder.key();
			String desc = song.description().getString();
			int dash = desc.indexOf(" - ");
			String artist = dash > 0 ? desc.substring(0, dash).strip() : "";
			String title = dash > 0 ? desc.substring(dash + 3).strip() : desc.strip();
			if (title.isEmpty()) {
				title = key.location().getPath();
			}
			Item item = items.get(key);
			BufferedImage cover = item == null ? null : itemTexture(mc, BuiltInRegistries.ITEM.getKey(item));
			int color = cover == null ? 0x5B6170 : coverColor(cover);
			ResourceLocation sound = song.soundEvent().value().getLocation();
			out.add(new MusicTrack("disc:" + key.location() + "|" + sound, title, artist, (long) (song.lengthInSeconds() * 1000), cover, color));
		});
		return List.copyOf(out);
	}

	private static BufferedImage itemTexture(Minecraft mc, ResourceLocation item) {
		ResourceLocation tex = ResourceLocation.fromNamespaceAndPath(item.getNamespace(), "textures/item/" + item.getPath() + ".png");
		Optional<Resource> res = mc.getResourceManager().getResource(tex);
		if (res.isEmpty()) {
			return null;
		}
		try (InputStream in = res.get().open()) {
			BufferedImage img = ImageIO.read(in);
			// Textura animada (várias imagens em pé): só a primeira.
			return img == null ? null : img.getHeight() > img.getWidth() ? img.getSubimage(0, 0, img.getWidth(), img.getWidth()) : img;
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	/** A cor do selo do disco (a média dos pixels mais coloridos), para o fundo da capa. */
	private static int coverColor(BufferedImage img) {
		long r = 0, g = 0, b = 0, n = 0;
		for (int y = 0; y < img.getHeight(); y++) {
			for (int x = 0; x < img.getWidth(); x++) {
				int p = img.getRGB(x, y);
				int pr = p >> 16 & 0xFF, pg = p >> 8 & 0xFF, pb = p & 0xFF;
				int sat = Math.max(pr, Math.max(pg, pb)) - Math.min(pr, Math.min(pg, pb));
				if ((p >>> 24) > 128 && sat > 40) {
					r += pr;
					g += pg;
					b += pb;
					n++;
				}
			}
		}
		return n == 0 ? 0x5B6170 : (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
	}

	@Override
	public void play(MusicTrack track, long startMs) {
		stop();
		ResourceLocation sound = FILE_SOUND;
		if (track.disc()) {
			int bar = track.id().indexOf('|');
			ResourceLocation parsed = bar > 0 ? ResourceLocation.tryParse(track.id().substring(bar + 1)) : null;
			if (parsed == null) {
				return;
			}
			sound = parsed;
		}
		Song song = new Song(track, Math.max(0, startMs), sound);
		current = song;
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (current == song) {
				mc.getSoundManager().play(song);
			}
		});
	}

	@Override
	public void pause() {
		Song song = current;
		if (song == null) {
			return;
		}
		song.paused = true;
		ChannelAccess.ChannelHandle h = song.handle;
		if (h != null) {
			h.execute(Channel::pause);
		}
	}

	@Override
	public void resume() {
		Song song = current;
		if (song == null) {
			return;
		}
		song.paused = false;
		ChannelAccess.ChannelHandle h = song.handle;
		if (h != null) {
			h.execute(Channel::unpause);
		}
	}

	@Override
	public void stop() {
		Song song = current;
		current = null;
		if (song != null) {
			song.stopped = true;
			Minecraft mc = Minecraft.getInstance();
			mc.execute(() -> mc.getSoundManager().stop(song));
		}
	}

	@Override
	public long positionMs() {
		Song song = current;
		return song == null ? 0 : song.positionMs();
	}

	@Override
	public boolean finished() {
		Song song = current;
		if (song == null || !song.eof || song.startNanos == 0 || Minecraft.getInstance().getSoundManager().isActive(song)) {
			return false;
		}
		current = null;
		return true;
	}

	@Override
	public boolean lost() {
		Song song = current;
		if (song == null || song.eof) {
			return false;
		}
		boolean waited = song.startNanos != 0 || System.nanoTime() - song.createdNanos > START_GRACE_NANOS;
		return waited && !Minecraft.getInstance().getSoundManager().isActive(song);
	}

	@Override
	public void setVolume(float v) {
		volume = Math.max(0f, Math.min(1f, v));
		ClipAudioOut.mediaVolume = volume;
	}

	// ------------------------------------------------------------------ ganchos (thread de som)

	/** O jogo entregou o som ao motor (thread do jogo): guarda o acesso ao canal pela fila da thread de som. */
	public static void onPlayed(SoundInstance instance, java.util.Map<SoundInstance, ChannelAccess.ChannelHandle> handles) {
		if (instance instanceof Song song) {
			song.handle = handles.get(instance);
		}
	}

	// ------------------------------------------------------------------ música do jogo

	/** Já parou a música normal do jogo para a nossa que está tocando (só a thread do jogo). */
	private static boolean gameMusicHeld;

	/**
	 * A nossa música está tocando (não pausada, não parada): então a música normal do jogo ({@code MusicManager}, categoria Música) não
	 * toca. Chamada no começo de cada {@code MusicManager.tick}; quando devolve {@code true} o tick do jogo é pulado, e na primeira vez
	 * a música do jogo que já estava tocando é parada. Pausou ou parou a nossa: devolve {@code false} e o jogo volta ao normal. Os
	 * discos tocados numa jukebox do mundo não passam por aqui.
	 */
	public static boolean holdGameMusic(MusicManager manager) {
		Song song = INSTANCE.current;
		// Só enquanto o som existe de verdade (ou ainda está abrindo): se ele sumiu (saiu do mundo, recarregou os sons), o jogo não fica mudo.
		boolean hold = song != null && !song.paused && !song.stopped
			&& (System.nanoTime() - song.createdNanos <= START_GRACE_NANOS || Minecraft.getInstance().getSoundManager().isActive(song));
		if (hold && !gameMusicHeld) {
			gameMusicHeld = true;
			manager.stopPlaying();
		} else if (!hold) {
			gameMusicHeld = false;
		}
		return hold;
	}

	/** O jogo configurou o canal de um som. */
	public static void onChannel(SoundInstance instance, Channel channel) {
		if (instance instanceof Song song) {
			song.channel = channel;
		}
	}

	/** O canal é o da nossa música pausada pelo jogador (thread de som): o "despausar tudo" do jogo não o toca. */
	public static boolean keepPaused(Channel channel) {
		Song song = INSTANCE.current;
		return !debugNoKeepPaused && song != null && song.paused && !song.stopped && song.channel == channel;
	}

	/** Só para os testes: desliga a proteção acima (prova que sem ela a música pausada vaza ao fechar uma tela). */
	public static volatile boolean debugNoKeepPaused;

	/** Só para os testes: o canal da música começou a tocar. */
	public static boolean debugStarted() {
		Song song = INSTANCE.current;
		return song != null && song.startNanos != 0 && song.handle != null;
	}

	/** Só para os testes: pergunta ao canal (pela fila da thread de som, depois do que já está nela) se ele está tocando agora. */
	public static CompletableFuture<Boolean> debugChannelPlaying() {
		CompletableFuture<Boolean> out = new CompletableFuture<>();
		Song song = INSTANCE.current;
		ChannelAccess.ChannelHandle h = song == null ? null : song.handle;
		if (h == null) {
			out.complete(false);
		} else {
			h.execute(ch -> out.complete(ch.playing()));
		}
		return out;
	}

	/** Um canal começou a tocar: começa a contar a posição (e pausa já, se o jogador pausou antes de o som carregar). */
	public static void onChannelPlay(Channel channel) {
		Song song = INSTANCE.current;
		if (song != null && song.channel == channel && song.startNanos == 0) {
			song.startNanos = System.nanoTime();
			ChannelAccess.ChannelHandle h = song.handle;
			if (song.paused && h != null) {
				h.execute(Channel::pause);
			}
			// (sem o acesso ainda, o tick pausa no primeiro quadro)
		}
	}
}
