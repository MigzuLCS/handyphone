package dev.migzu.handyphone.client.os;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * A fila do app Música (1.7): o que toca, a ordem (aleatória ou não), repetir, e as pausas automáticas (ligação, gravação de clipe). Só
 * estado e regras; o som em si é do {@link MusicOut}. Usado com a trava do celular.
 */
final class MusicPlayer {
	static final int REPEAT_OFF = 0, REPEAT_ALL = 1, REPEAT_ONE = 2;
	/** Voltar (⏮) com mais que isto tocado recomeça a música em vez de ir para a anterior. */
	static final long RESTART_MS = 3_000;

	private MusicOut out = MusicOut.NONE;
	private List<MusicTrack> list = List.of();
	/** Ordem de tocar: índices em {@link #list}. */
	private List<Integer> order = List.of();
	private int pos = -1;
	private boolean playing;
	/** Pausado pelo celular (ligação, gravação), não pelo jogador: volta sozinho. */
	private boolean autoPaused;
	private boolean shuffle;
	private int repeat = REPEAT_OFF;
	private final Random random;
	/** Algo mudou que a tela precisa redesenhar (a cada troca de faixa, pausa, fim). */
	private boolean changed;

	MusicPlayer(long seed) {
		random = new Random(seed);
	}

	void setOut(MusicOut out) {
		stopAll();
		this.out = out == null ? MusicOut.NONE : out;
	}

	MusicOut out() {
		return out;
	}

	MusicTrack current() {
		return pos >= 0 && pos < order.size() ? list.get(order.get(pos)) : null;
	}

	/** Tocando (ou pausado sozinho, que volta): para a tela inicial mostrar a barra. */
	boolean active() {
		return current() != null;
	}

	boolean playing() {
		return playing && !autoPaused;
	}

	boolean shuffle() {
		return shuffle;
	}

	int repeat() {
		return repeat;
	}

	List<MusicTrack> list() {
		return list;
	}

	/** Começa a tocar {@code tracks}, a partir da faixa {@code index} (com aleatório, ela primeiro e o resto sorteado). */
	void playList(List<MusicTrack> tracks, int index) {
		if (tracks.isEmpty() || index < 0 || index >= tracks.size()) {
			return;
		}
		list = List.copyOf(tracks);
		buildOrder(index);
		pos = 0;
		start(0);
	}

	private void buildOrder(int first) {
		List<Integer> o = new ArrayList<>();
		for (int i = 0; i < list.size(); i++) {
			o.add(i);
		}
		if (shuffle) {
			o.remove(Integer.valueOf(first));
			Collections.shuffle(o, random);
			o.add(0, first);
		} else {
			Collections.rotate(o, -first);
		}
		order = o;
	}

	void setShuffle(boolean on) {
		if (on == shuffle) {
			return;
		}
		shuffle = on;
		MusicTrack cur = current();
		if (cur != null) {
			buildOrder(order.get(pos));
			pos = 0;
		}
		changed = true;
	}

	void setRepeat(int mode) {
		repeat = Math.max(REPEAT_OFF, Math.min(REPEAT_ONE, mode));
		changed = true;
	}

	void toggle() {
		MusicTrack cur = current();
		if (cur == null) {
			return;
		}
		if (playing) {
			playing = false;
			if (!autoPaused) {
				out.pause();
			}
		} else {
			playing = true;
			if (!autoPaused) {
				out.resume();
			}
		}
		changed = true;
	}

	void next() {
		if (current() == null) {
			return;
		}
		if (pos + 1 < order.size()) {
			pos++;
		} else {
			pos = 0;
		}
		playing = true;
		start(0);
	}

	void previous() {
		if (current() == null) {
			return;
		}
		if (out.positionMs() > RESTART_MS || order.size() == 1) {
			start(0);
		} else {
			pos = pos > 0 ? pos - 1 : order.size() - 1;
			start(0);
		}
		playing = true;
	}

	void seek(long ms) {
		MusicTrack cur = current();
		if (cur == null) {
			return;
		}
		long max = cur.durationMs() > 0 ? cur.durationMs() - 500 : Long.MAX_VALUE;
		boolean wasPlaying = playing;
		start(Math.max(0, Math.min(max, ms)));
		if (!wasPlaying && !autoPaused) {
			out.pause();
		}
		playing = wasPlaying;
	}

	void stopAll() {
		if (current() != null) {
			out.stop();
		}
		pos = -1;
		order = List.of();
		list = List.of();
		playing = false;
		autoPaused = false;
		changed = true;
	}

	private void start(long ms) {
		playing = true;
		out.play(current(), ms);
		if (autoPaused) {
			out.pause();
		}
		changed = true;
	}

	/**
	 * A cada tick do jogo: pausa sozinho enquanto {@code hold} (ligação, gravação de clipe) e volta depois; no fim de uma faixa, a próxima
	 * (ou para, sem repetir, na última); som perdido = para, sem pular.
	 */
	void tick(boolean hold) {
		if (current() == null) {
			return;
		}
		if (hold != autoPaused) {
			autoPaused = hold;
			if (playing) {
				if (hold) {
					out.pause();
				} else {
					out.resume();
				}
			}
			changed = true;
		}
		if (out.lost()) {
			out.stop();
			playing = false;
			pos = -1;
			changed = true;
			return;
		}
		if (out.finished()) {
			if (repeat == REPEAT_ONE) {
				start(0);
			} else if (pos + 1 < order.size()) {
				pos++;
				start(0);
			} else if (repeat == REPEAT_ALL) {
				if (shuffle) {
					buildOrder(order.get(random.nextInt(order.size())));
				}
				pos = 0;
				start(0);
			} else {
				// Fim da lista: para no começo da última, pausado (a barra fica, como num celular).
				start(0);
				out.pause();
				playing = false;
			}
		}
	}

	/** Verdadeiro uma vez depois de cada mudança (a tela pede redesenho). */
	boolean takeChanged() {
		boolean c = changed;
		changed = false;
		return c;
	}
}
