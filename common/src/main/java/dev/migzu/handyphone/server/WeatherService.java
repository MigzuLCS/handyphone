package dev.migzu.handyphone.server;

import dev.migzu.handyphone.net.PhonePayloads;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * App Clima (1.7): o servidor só lê o clima do mundo ({@link PhonePlayer#weather()}) e manda ao celular, que calcula a previsão. Nunca muda o
 * clima. Manda na entrada (o celular sabe que o app existe aqui) e, a quem está com o app aberto ({@code WeatherGet}, vale um minuto), de
 * novo quando algo sai do esperado: o tempo mudou, alguém usou {@code /weather} ou {@code /time}, outro mod mexeu, o jogador mudou de bioma
 * ou de dimensão. Na thread do servidor; nada vai ao disco.
 */
final class WeatherService {
	/** Por quanto tempo um pedido vale (o celular repete a cada 30 s com o app aberto). */
	static final int SUBSCRIBE_TICKS = 1200;
	/** A cada quantos ticks quem está com o app aberto é conferido. */
	static final int CHECK_TICKS = 20;
	/** Diferença (em tiques) entre o esperado e o lido que já conta como "mudou" (folga para o tick em que se lê). */
	static final int SLACK = 40;

	private final PhoneService service;
	/** Quem está com o app aberto: UUID -> tick em que o pedido vence. */
	private final Map<UUID, Long> subscribers = new HashMap<>();
	/** O último retrato mandado a cada um e o tick em que foi mandado (para saber o que era esperado agora). */
	private final Map<UUID, Sent> sent = new HashMap<>();
	private long ticks;

	private record Sent(PhonePayloads.WeatherInfo info, long tick) {
	}

	WeatherService(PhoneService service) {
		this.service = service;
	}

	/** O retrato do clima para este jogador (ou "indisponível"), com a previsão escondida se o dono quiser. */
	PhonePayloads.WeatherInfo info(PhonePlayer player) {
		PhoneConfig config = service.settings();
		// Desligado: nem olha o mundo do jogador (bioma, temperatura).
		WeatherSnapshot w = config.weatherEnabled ? player.weather() : null;
		if (w == null) {
			return new PhonePayloads.WeatherInfo(0, 0, -1, -1, -1, 0);
		}
		boolean forecast = config.weatherForecast;
		int flags = PhonePayloads.WEATHER_AVAILABLE
			| (w.hasWeather() ? PhonePayloads.WEATHER_HAS_WEATHER : 0)
			| (w.cycle() ? PhonePayloads.WEATHER_CYCLE : 0)
			| (w.raining() ? PhonePayloads.WEATHER_RAINING : 0)
			| (w.thundering() ? PhonePayloads.WEATHER_THUNDERING : 0)
			| (forecast ? PhonePayloads.WEATHER_FORECAST : 0)
			| (w.daylightCycle() ? PhonePayloads.WEATHER_DAYLIGHT : 0);
		int precip = Math.max(PhonePayloads.PRECIP_NONE, Math.min(PhonePayloads.PRECIP_SNOW, w.precipitation()));
		return new PhonePayloads.WeatherInfo(flags, precip, forecast ? Math.max(0, w.clearTime()) : -1, forecast ? Math.max(0, w.rainTime()) : -1,
			forecast ? Math.max(0, w.thunderTime()) : -1, w.dayTime());
	}

	void onJoin(PhonePlayer player) {
		push(player);
	}

	void onDisconnect(UUID uuid) {
		subscribers.remove(uuid);
		sent.remove(uuid);
	}

	/** O app Clima abriu (ou segue aberto): manda agora e acompanha por um minuto. */
	void onGet(PhonePlayer player) {
		// Com o clima desligado só responde "indisponível": ninguém fica acompanhando por um minuto.
		if (service.settings().weatherEnabled) {
			subscribers.put(player.getUUID(), ticks + SUBSCRIBE_TICKS);
		}
		push(player);
	}

	private void push(PhonePlayer player) {
		PhonePayloads.WeatherInfo info = info(player);
		sent.put(player.getUUID(), new Sent(info, ticks));
		PhoneService.send(player, info);
	}

	void tick() {
		ticks++;
		if (ticks % CHECK_TICKS != 0 || subscribers.isEmpty()) {
			return;
		}
		for (Iterator<Map.Entry<UUID, Long>> it = subscribers.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<UUID, Long> e = it.next();
			PhonePlayer player = service.server().player(e.getKey());
			if (player == null || e.getValue() < ticks) {
				it.remove();
				continue;
			}
			Sent last = sent.get(e.getKey());
			PhonePayloads.WeatherInfo now = info(player);
			if (last == null || changed(last.info(), now, ticks - last.tick())) {
				sent.put(e.getKey(), new Sent(now, ticks));
				PhoneService.send(player, now);
			}
		}
	}

	/**
	 * O retrato de agora sai do que o celular espera a partir do anterior (os relógios andam um por tique com o ciclo ligado; a hora anda com
	 * o ciclo do dia)? Mudou o estado, o bioma, as regras, alguém mexeu num relógio ou na hora.
	 */
	static boolean changed(PhonePayloads.WeatherInfo before, PhonePayloads.WeatherInfo now, long elapsed) {
		if (before.flags() != now.flags() || before.precipitation() != now.precipitation()) {
			return true;
		}
		boolean daylight = (now.flags() & PhonePayloads.WEATHER_DAYLIGHT) != 0;
		long expectedDay = before.dayTime() + (daylight ? elapsed : 0);
		if (Math.abs(now.dayTime() - expectedDay) > SLACK) {
			return true;
		}
		if ((now.flags() & PhonePayloads.WEATHER_CYCLE) == 0 || now.clearTime() < 0) {
			// Sem ciclo os relógios ficam parados; sem previsão não são mandados.
			return before.clearTime() != now.clearTime() || before.rainTime() != now.rainTime() || before.thunderTime() != now.thunderTime();
		}
		if (before.clearTime() > 0 || now.clearTime() > 0) {
			return Math.abs(now.clearTime() - (before.clearTime() - elapsed)) > SLACK && !(before.clearTime() <= elapsed && now.clearTime() == 0);
		}
		return timerJumped(before.rainTime(), now.rainTime(), elapsed) || timerJumped(before.thunderTime(), now.thunderTime(), elapsed);
	}

	/** Um relógio do clima saiu da contagem: foi sorteado de novo (a mudança já aparece no estado) ou alguém o mexeu. */
	private static boolean timerJumped(int before, int now, long elapsed) {
		if (before > elapsed) {
			return Math.abs(now - (before - elapsed)) > SLACK;
		}
		// Venceu no meio: o estado virou (já pegou pelos bits) e o relógio novo foi sorteado; mandar de novo para o celular saber o novo.
		return true;
	}
}
