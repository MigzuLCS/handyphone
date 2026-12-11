package dev.migzu.handyphone.server;

/**
 * O tempo do mundo onde um jogador está (1.7), lido do jogo pela plataforma ({@link PhonePlayer#weather()}). Só leitura: o HandyPhone nunca
 * muda o clima (decisão do Migzu; mods e plugins de clima continuam donos dele). Os relógios são os do próprio jogo, em tiques.
 *
 * @param hasWeather    a dimensão tem clima (o Nether e o End não têm)
 * @param cycle         a regra de jogo do ciclo do clima está ligada
 * @param clearTime     relógio do "tempo limpo" forçado ({@code /weather clear}); maior que zero = ninguém sorteia
 * @param rainTime      tiques até a chuva mudar (0 = será sorteado no próximo tique)
 * @param thunderTime   tiques até a trovoada mudar (idem)
 * @param dayTime       a hora do mundo (0 = 6h; um dia = 24000)
 * @param daylightCycle a regra de jogo do ciclo do dia está ligada
 * @param precipitation o que cai do céu onde o jogador está ({@code PhonePayloads.PRECIP_*})
 */
public record WeatherSnapshot(boolean hasWeather, boolean cycle, boolean raining, boolean thundering, int clearTime, int rainTime,
	int thunderTime, long dayTime, boolean daylightCycle, int precipitation) {
}
