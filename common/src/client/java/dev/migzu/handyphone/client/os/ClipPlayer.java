package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.clip.HpClip;
import dev.migzu.handyphone.photo.PhotoCodec;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * Um clipe tocando no celular (1.6 C). O arquivo já passou pelo {@code ClipValidator} (quem baixa confere de novo: o servidor pode ser
 * hostil). Os quadros (JPEG) são decodificados um de cada vez, sob demanda, numa thread própria com as mesmas defesas das fotos
 * ({@link PhotoCodec#decodeStored}), {@code catch (Throwable)} e prazo por quadro: no primeiro erro o clipe para e mostra o aviso. Só o
 * quadro da vez fica na memória (nunca o clipe todo decodificado). O relógio é o do som quando há som tocando; senão, o do celular.
 *
 * <p>Os métodos (menos os da thread de decodificação) são chamados com a trava do {@link PhoneOS}.
 */
final class ClipPlayer {
	enum State { LOADING, READY, PLAYING, PAUSED, ENDED, ERROR }

	/** Prazo para decodificar um quadro (um JPEG de 320x180 leva ~1–3 ms). */
	private static final long FRAME_DEADLINE_NANOS = 1_000_000_000L;

	final long id;
	private byte[] clip;
	private HpClip.Index index;
	private State state = State.LOADING;
	private long positionMs;
	private double playStartedAt;
	private long playStartPositionMs;
	private boolean audioPlaying;

	private volatile BufferedImage frame;
	private volatile int frameIndex = -1;
	private volatile boolean newFrame, failed, closed;
	private final AtomicInteger wanted = new AtomicInteger(-1);
	/** Com o vídeo no vidro, quantas vezes por segundo a barra de progresso e o tempo (desenhados pelo PhoneOS) andam. */
	static final int GLASS_UI_HZ = 5;
	private long lastUiTick = -1;
	private State lastState;
	private Thread decoder;

	ClipPlayer(long id) {
		this.id = id;
	}

	State state() {
		return state;
	}

	long positionMs() {
		return positionMs;
	}

	long durationMs() {
		return index == null ? 0 : index.info().durationMs();
	}

	boolean hasAudio() {
		return index != null && index.info().hasAudio();
	}

	/** O quadro da vez (ou null enquanto o primeiro não sai). */
	BufferedImage frame() {
		return frame;
	}

	/** O arquivo chegou e foi conferido: começa a decodificar o primeiro quadro. */
	void load(byte[] bytes, HpClip.Info info) {
		if (closed) {
			return;
		}
		clip = bytes;
		index = HpClip.index(bytes, info);
		state = State.READY;
		positionMs = 0;
		decoder = new Thread(this::decodeLoop, "HandyPhone-ClipPlay");
		decoder.setDaemon(true);
		decoder.setPriority(Thread.NORM_PRIORITY - 1);
		decoder.start();
		wanted.set(0);
		LockSupport.unpark(decoder);
	}

	void fail() {
		state = State.ERROR;
	}

	void play(PhoneOS os, ClipAudio audio) {
		if (index == null || state == State.ERROR || state == State.PLAYING) {
			return;
		}
		if (state == State.ENDED || positionMs >= durationMs()) {
			positionMs = 0;
		}
		state = State.PLAYING;
		playStartedAt = os.time;
		playStartPositionMs = positionMs;
		audioPlaying = hasAudio();
		if (audioPlaying) {
			audio.play(clip, index, positionMs);
		}
	}

	void pause(ClipAudio audio) {
		if (state != State.PLAYING) {
			return;
		}
		state = State.PAUSED;
		stopAudio(audio);
	}

	void toggle(PhoneOS os, ClipAudio audio) {
		if (state == State.PLAYING) {
			pause(audio);
		} else {
			play(os, audio);
		}
	}

	/** Vai para {@code ms} (tocar continua tocando dali; parado mostra o quadro). */
	void seek(PhoneOS os, ClipAudio audio, long ms) {
		if (index == null || state == State.ERROR) {
			return;
		}
		boolean wasPlaying = state == State.PLAYING;
		stopAudio(audio);
		positionMs = Math.max(0, Math.min(ms, durationMs()));
		state = wasPlaying ? State.PAUSED : state == State.ENDED ? State.PAUSED : state;
		request(index.frameAt(positionMs));
		if (wasPlaying) {
			play(os, audio);
		}
	}

	/**
	 * A cada passo do celular: anda o relógio, pede o quadro da vez; true se a tela precisa ser redesenhada.
	 *
	 * @param onGlass o vídeo sai pelo vidro (o jogo desenha o quadro): um quadro novo não pede redesenho, só a barra e o tempo, a
	 *                {@link #GLASS_UI_HZ} por segundo; fora do vidro, cada quadro novo (20 por segundo) pede
	 */
	boolean update(PhoneOS os, ClipAudio audio, boolean onGlass) {
		if (failed && state != State.ERROR) {
			state = State.ERROR;
			stopAudio(audio);
			return true;
		}
		boolean redraw = newFrame && !onGlass;
		newFrame = false;
		if (state != lastState) {
			lastState = state;
			redraw = true;
		}
		if (state == State.PLAYING) {
			long heard = audioPlaying ? audio.positionMs() : -1;
			positionMs = heard >= 0 ? heard : playStartPositionMs + (long) ((os.time - playStartedAt) * 1000);
			if (positionMs >= durationMs()) {
				positionMs = durationMs();
				state = State.ENDED;
				stopAudio(audio);
			}
			request(index.frameAt(positionMs));
			// A barra e o tempo andam a GLASS_UI_HZ; fora do vidro o quadro novo já pede o redesenho (antes era um a cada passo, ~60/s).
			long tick = positionMs * GLASS_UI_HZ / 1000;
			if (tick != lastUiTick || state != State.PLAYING) {
				lastUiTick = tick;
				redraw = true;
			}
		}
		return redraw;
	}

	private void stopAudio(ClipAudio audio) {
		if (audioPlaying) {
			audio.stop();
			audioPlaying = false;
		}
	}

	/** Fecha: para o som e a thread de decodificação. */
	void close(ClipAudio audio) {
		closed = true;
		stopAudio(audio);
		Thread t = decoder;
		if (t != null) {
			LockSupport.unpark(t);
		}
		frame = null;
	}

	private void request(int frameNumber) {
		if (wanted.getAndSet(frameNumber) != frameNumber && decoder != null) {
			LockSupport.unpark(decoder);
		}
	}

	private void decodeLoop() {
		while (!closed) {
			int w = wanted.get();
			if (w < 0 || w == frameIndex) {
				LockSupport.parkNanos(20_000_000L);
				continue;
			}
			try {
				long t0 = System.nanoTime();
				int off = index.frameOffset()[w];
				BufferedImage img = PhotoCodec.decodeStored(Arrays.copyOfRange(clip, off, off + index.frameSize()[w]));
				if (System.nanoTime() - t0 > FRAME_DEADLINE_NANOS) {
					failed = true;
					return;
				}
				frame = img;
				frameIndex = w;
				newFrame = true;
			} catch (Throwable t) {
				// Um quadro ilegível (ou qualquer erro do decodificador) para o clipe; nunca derruba a thread do celular.
				failed = true;
				return;
			}
		}
	}
}
