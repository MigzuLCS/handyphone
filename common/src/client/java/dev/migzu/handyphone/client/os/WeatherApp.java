package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.net.PhonePayloads;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.time.LocalTime;

/**
 * App Clima (1.7): o tempo de agora onde o jogador está, a próxima mudança (certa: vem dos relógios do jogo) e, depois dela, a chance de
 * chuva e de tempestade nas próximas horas e dias do jogo ({@link WeatherForecast}). Só lê: o servidor nunca muda o clima por causa do celular.
 */
final class WeatherApp extends AppContent {
	private static final float MARGIN = 10f;
	/** Teto da chance mostrada nos dias à frente (hoje pode ser 100%: está chovendo ou é certo pela próxima mudança). */
	static final float DAY_CAP = 0.9f;
	static final int SUN = 0, MOON = 1, CLOUD = 2, RAIN = 3, SNOW = 4, STORM = 5, CLOUD_SUN = 6, CLOUD_MOON = 7;
	private float scrollY, contentH;

	/**
	 * O ícone do tempo de agora onde o jogador está (para os widgets da tela inicial e o app), ou -1 se o servidor não mandou o clima ou a
	 * dimensão não tem clima. Conta com a próxima mudança já passada enquanto o retrato novo não chega.
	 */
	static int currentIcon(PhoneOS os) {
		PhoneData d = os.data;
		int flags = d.weatherFlags;
		if ((flags & PhonePayloads.WEATHER_AVAILABLE) == 0 || (flags & PhonePayloads.WEATHER_HAS_WEATHER) == 0) {
			return -1;
		}
		long elapsed = os.weatherElapsedTicks();
		boolean daylight = (flags & PhonePayloads.WEATHER_DAYLIGHT) != 0;
		int tod = (int) Math.floorMod(d.weatherDayTime + (daylight ? elapsed : 0), (long) WeatherForecast.DAY);
		boolean raining = (flags & PhonePayloads.WEATHER_RAINING) != 0, thundering = raining && (flags & PhonePayloads.WEATHER_THUNDERING) != 0;
		WeatherForecast.Result f = d.forecast;
		if (f != null && f.nextChangeIn() >= 0 && f.nextChangeIn() <= elapsed) {
			raining = f.nextKind() != WeatherForecast.KIND_CLEAR;
			thundering = f.nextKind() == WeatherForecast.KIND_STORM;
		}
		int precip = d.weatherPrecip;
		return thundering ? STORM : raining ? (precip == PhonePayloads.PRECIP_SNOW ? SNOW : precip == PhonePayloads.PRECIP_NONE ? CLOUD : RAIN)
			: isNight(tod) ? MOON : SUN;
	}

	@Override
	void opened(PhoneOS os) {
		scrollY = 0;
		os.weatherOpened();
	}

	@Override
	void resumed(PhoneOS os) {
		os.weatherOpened();
	}

	@Override
	void scroll(PhoneOS os, float amount) {
		scrollY -= amount * SCROLL_STEP;
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		PhoneData d = os.data;
		int flags = d.weatherFlags;
		scrollY = Math.max(0, Math.min(scrollY, Math.max(0, contentH - h)));
		Shape oldClip = g.getClip();
		g.clip(new Rectangle2D.Float(x, y, w, h));
		float rx = x + MARGIN, rw = w - 2 * MARGIN, top = y + 8f - scrollY, ry = top;
		long elapsed = os.weatherElapsedTicks();
		boolean has = (flags & PhonePayloads.WEATHER_HAS_WEATHER) != 0;
		boolean daylight = (flags & PhonePayloads.WEATHER_DAYLIGHT) != 0;
		long dayTime = d.weatherDayTime + (daylight ? elapsed : 0);
		int tod = (int) Math.floorMod(dayTime, (long) WeatherForecast.DAY);

		if (!has) {
			ry = hero(g, rx, ry, rw, -1, new Color(0x4C5566), new Color(0x7A8496), Lang.t("handyphone.weather.unavailable"),
				Lang.t("handyphone.weather.unavailable.hint"), null);
			finish(g, oldClip, ry, top);
			return;
		}
		WeatherForecast.Result f = d.forecast;
		boolean forecastOn = (flags & PhonePayloads.WEATHER_FORECAST) != 0 && d.weatherRain >= 0;
		boolean cycle = (flags & PhonePayloads.WEATHER_CYCLE) != 0;
		boolean raining = (flags & PhonePayloads.WEATHER_RAINING) != 0, thundering = raining && (flags & PhonePayloads.WEATHER_THUNDERING) != 0;
		int left = -1, nextKind = -1;
		if (f != null && f.nextChangeIn() >= 0) {
			left = (int) Math.max(0, f.nextChangeIn() - elapsed);
			nextKind = f.nextKind();
			if (left == 0) {
				// A mudança já passou e o retrato novo ainda não chegou: mostra o que ela trouxe.
				raining = nextKind != WeatherForecast.KIND_CLEAR;
				thundering = nextKind == WeatherForecast.KIND_STORM;
				nextKind = -1;
			}
		}
		int precip = d.weatherPrecip;
		int icon = currentIcon(os);
		String name = Lang.t(switch (icon) {
			case STORM -> "handyphone.weather.storm";
			case SNOW -> "handyphone.weather.snow";
			case CLOUD -> "handyphone.weather.cloudy";
			case RAIN -> "handyphone.weather.rain";
			case MOON -> "handyphone.weather.clear_night";
			default -> "handyphone.weather.clear";
		});
		Color[] sky = sky(icon);
		String time = daylight || d.weatherDayTime != 0
			? Lang.t("handyphone.weather.time", clock(tod), String.valueOf(Math.floorDiv(dayTime + 6000, WeatherForecast.DAY) + 1)) : null;
		String next;
		if (!cycle) {
			next = Lang.t("handyphone.weather.fixed");
		} else if (!forecastOn) {
			next = null;
		} else if (f == null) {
			next = Lang.t("handyphone.weather.computing");
		} else if (nextKind < 0) {
			next = Lang.t("handyphone.weather.next.none");
		} else {
			String in = minutes(left);
			boolean snow = precip == PhonePayloads.PRECIP_SNOW;
			if (nextKind == WeatherForecast.KIND_CLEAR) {
				next = Lang.t(snow ? "handyphone.weather.next.clear_snow" : "handyphone.weather.next.clear", in);
			} else if (nextKind == WeatherForecast.KIND_STORM) {
				next = Lang.t("handyphone.weather.next.storm", in);
			} else if (raining) {
				next = Lang.t("handyphone.weather.next.calm", in);
			} else {
				next = Lang.t(snow ? "handyphone.weather.next.snow" : "handyphone.weather.next.rain", in);
			}
		}
		ry = hero(g, rx, ry, rw, icon, sky[0], sky[1], name, time, next);

		if (!cycle) {
			ry = note(g, rx, ry + 8f, rw, Lang.t("handyphone.weather.fixed.hint"));
		} else if (!forecastOn) {
			ry = note(g, rx, ry + 8f, rw, Lang.t("handyphone.weather.hidden"));
		} else if (f != null) {
			ry = hours(g, rx, ry + 8f, rw, f, (int) elapsed, tod, daylight, precip);
			ry = days(g, rx, ry + 8f, rw, f, (int) elapsed, dayTime, daylight, precip);
		}
		if (daylight) {
			ry = sun(g, rx, ry + 8f, rw, tod);
		}
		if (precip == PhonePayloads.PRECIP_NONE) {
			ry = note(g, rx, ry + 8f, rw, Lang.t("handyphone.weather.dry"));
		}
		if (cycle && forecastOn && f != null) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7f));
			for (String line : wrapLines(g, Lang.t("handyphone.weather.hint"), rw - 4)) {
				ry += 10f;
				Ui.text(g, line, rx + 2, ry + 2);
			}
			ry += 4f;
		}
		finish(g, oldClip, ry, top);
	}

	private void finish(Graphics2D g, Shape oldClip, float bottom, float top) {
		contentH = bottom - top + 16f;
		g.setClip(oldClip);
	}

	// ------------------------------------------------------------------ partes da tela

	/** Cartão do alto: o céu de agora, o nome, a hora do jogo e a próxima mudança. */
	private float hero(Graphics2D g, float rx, float ry, float rw, int icon, Color c1, Color c2, String name, String sub, String next) {
		float hh = next != null ? 86f : 70f;
		RoundRectangle2D card = new RoundRectangle2D.Float(rx, ry, rw, hh, 14, 14);
		g.setPaint(new GradientPaint(0, ry, c1, 0, ry + hh, c2));
		g.fill(card);
		float textW = icon >= 0 ? rw - 64 : rw - 22;
		if (icon >= 0) {
			icon(g, icon, rx + rw - 30f, ry + 30f, 38f, true);
		}
		g.setColor(Color.WHITE);
		g.setFont(Ui.font(Font.BOLD, 13f));
		if (Ui.textWidth(g, name) > textW) {
			g.setFont(Ui.font(Font.BOLD, 11f));
		}
		Ui.text(g, fit(g, name, textW), rx + 11, ry + 27);
		if (sub != null) {
			g.setColor(new Color(255, 255, 255, 215));
			g.setFont(Ui.font(Font.PLAIN, 8f));
			java.util.List<String> lines = wrapLines(g, sub, textW);
			for (int i = 0; i < Math.min(2, lines.size()); i++) {
				Ui.text(g, lines.get(i), rx + 11, ry + 41 + i * 10f);
			}
		}
		if (next != null) {
			float ny = ry + hh - 20f;
			g.setColor(new Color(255, 255, 255, 46));
			g.fill(new RoundRectangle2D.Float(rx + 7, ny - 2, rw - 14, 16, 8, 8));
			g.setColor(Color.WHITE);
			g.setFont(Ui.font(Font.BOLD, 8.2f));
			Ui.text(g, fit(g, next, rw - 26), rx + 13, ny + 9);
		}
		return ry + hh;
	}

	/** Próximas horas: 6 colunas, uma a cada 2 horas do jogo (100 segundos reais). */
	private float hours(Graphics2D g, float rx, float ry, float rw, WeatherForecast.Result f, int elapsed, int tod, boolean daylight, int precip) {
		ry = title(g, rx, ry, Lang.t("handyphone.weather.hours"));
		float ch = 62f;
		card(g, rx, ry, rw, ch);
		int cols = 6;
		float cw = rw / cols;
		for (int k = 0; k < cols; k++) {
			int t = k * 2 * WeatherForecast.HOUR;
			float cx = rx + cw * k + cw / 2f;
			float rain = f.rainAt(elapsed + t), storm = f.stormAt(elapsed + t);
			String label;
			if (k == 0) {
				label = Lang.t("handyphone.weather.now");
			} else if (daylight) {
				label = clock(Math.floorMod(tod + t, WeatherForecast.DAY) / WeatherForecast.HOUR * WeatherForecast.HOUR);
			} else {
				label = Lang.t("handyphone.weather.in_hours", String.valueOf(k * 2));
			}
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7f));
			Ui.centered(g, fit(g, label, cw - 2), cx, ry + 13);
			boolean night = daylight && isNight(Math.floorMod(tod + t, WeatherForecast.DAY));
			icon(g, iconFor(rain, storm, night, precip), cx, ry + 30, 18f, false);
			g.setColor(rain >= 0.05f ? new Color(0x2F6FD8) : MUTED);
			g.setFont(Ui.font(Font.BOLD, 7.4f));
			Ui.centered(g, percent(rain), cx, ry + 52);
		}
		return ry + ch;
	}

	/** Próximos dias: hoje (o que resta), amanhã e mais três, com a maior chance de chuva e de tempestade em cada um. */
	private float days(Graphics2D g, float rx, float ry, float rw, WeatherForecast.Result f, int elapsed, long dayTime, boolean daylight, int precip) {
		ry = title(g, rx, ry, Lang.t("handyphone.weather.days"));
		int rows = 5;
		float rh = 22f;
		card(g, rx, ry, rw, rows * rh);
		long midnight = WeatherForecast.DAY - Math.floorMod(dayTime + 6000, (long) WeatherForecast.DAY);
		long dayNumber = Math.floorDiv(dayTime + 6000, WeatherForecast.DAY) + 1;
		for (int i = 0; i < rows; i++) {
			long from, to;
			String label;
			if (daylight) {
				from = i == 0 ? 0 : midnight + (long) (i - 1) * WeatherForecast.DAY;
				to = midnight + (long) i * WeatherForecast.DAY;
				label = i == 0 ? Lang.t("handyphone.weather.today") : i == 1 ? Lang.t("handyphone.weather.tomorrow")
					: Lang.t("handyphone.weather.day", String.valueOf(dayNumber + i));
			} else {
				// Sem o ciclo do dia, os "dias" seriam todos iguais: fatias de 20 minutos reais.
				from = (long) i * WeatherForecast.DAY;
				to = from + WeatherForecast.DAY;
				label = Lang.t("handyphone.weather.span", String.valueOf(from / WeatherForecast.REAL_MINUTE), String.valueOf(to / WeatherForecast.REAL_MINUTE));
			}
			float rain = f.maxRain((int) Math.min(Integer.MAX_VALUE, elapsed + from), (int) Math.min(Integer.MAX_VALUE, elapsed + to));
			float storm = f.maxStorm((int) Math.min(Integer.MAX_VALUE, elapsed + from), (int) Math.min(Integer.MAX_VALUE, elapsed + to));
			if (i > 0) {
				// Dias à frente nunca aparecem como certeza (pedido do Migzu): no máximo 90%.
				rain = Math.min(rain, DAY_CAP);
				storm = Math.min(storm, DAY_CAP);
			}
			float rowY = ry + i * rh;
			if (i > 0) {
				g.setColor(LINE);
				g.setStroke(new BasicStroke(0.6f));
				g.draw(new Line2D.Float(rx + 8, rowY, rx + rw - 8, rowY));
			}
			g.setColor(INK);
			g.setFont(Ui.font(i == 0 ? Font.BOLD : Font.PLAIN, 8.2f));
			Ui.text(g, fit(g, label, rw * 0.36f), rx + 9, rowY + rh / 2f + 3f);
			icon(g, iconFor(rain, storm, false, precip), rx + rw * 0.45f, rowY + rh / 2f, 15f, false);
			g.setFont(Ui.font(Font.BOLD, 7.6f));
			String rainText = percent(rain);
			float stormW = 0;
			if (storm >= 0.05f) {
				String st = "⚡" + percent(storm);
				g.setColor(new Color(0xB07A00));
				stormW = Ui.textWidth(g, st) + 8;
				Ui.text(g, st, rx + rw - 9 - Ui.textWidth(g, st), rowY + rh / 2f + 3f);
			}
			g.setColor(rain >= 0.05f ? new Color(0x2F6FD8) : MUTED);
			drop(g, rx + rw - 9 - stormW - Ui.textWidth(g, rainText) - 7, rowY + rh / 2f - 1, rain >= 0.05f ? new Color(0x2F6FD8) : MUTED);
			Ui.text(g, rainText, rx + rw - 9 - stormW - Ui.textWidth(g, rainText), rowY + rh / 2f + 3f);
		}
		return ry + rows * rh;
	}

	/** Pôr ou nascer do sol: quanto falta, em minutos reais. */
	private float sun(Graphics2D g, float rx, float ry, float rw, int tod) {
		boolean day = tod < 12_000;
		int left = day ? 12_000 - tod : WeatherForecast.DAY - tod;
		float ch = 26f;
		card(g, rx, ry, rw, ch);
		icon(g, SUN, rx + 15, ry + ch / 2f, 15f, false);
		g.setColor(INK);
		g.setFont(Ui.font(Font.PLAIN, 8.2f));
		Ui.text(g, fit(g, Lang.t(day ? "handyphone.weather.sunset" : "handyphone.weather.sunrise", minutes(left)), rw - 36), rx + 28, ry + ch / 2f + 3f);
		return ry + ch;
	}

	/** Aviso em cinza dentro de um cartão (tempo fixo, previsão escondida, bioma seco). */
	private float note(Graphics2D g, float rx, float ry, float rw, String text) {
		g.setFont(Ui.font(Font.PLAIN, 8f));
		java.util.List<String> lines = wrapLines(g, text, rw - 18);
		float ch = 10f + lines.size() * 11f;
		card(g, rx, ry, rw, ch);
		g.setColor(MUTED);
		float ly = ry + 15f;
		for (String line : lines) {
			Ui.text(g, line, rx + 9, ly);
			ly += 11f;
		}
		return ry + ch;
	}

	private float title(Graphics2D g, float rx, float ry, String text) {
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.BOLD, 7.6f));
		Ui.text(g, text.toUpperCase(Lang.locale()), rx + 3, ry + 9);
		return ry + 13f;
	}

	private static void card(Graphics2D g, float x, float y, float w, float h) {
		g.setColor(Color.WHITE);
		g.fill(new RoundRectangle2D.Float(x, y, w, h, 10, 10));
	}

	// ------------------------------------------------------------------ contas

	/** Noite no jogo: do fim do pôr do sol ao começo do nascer (13.000 a 23.000 tiques). */
	static boolean isNight(int tod) {
		return tod >= 13_000 && tod < 23_000;
	}

	/** Hora do jogo no formato do idioma (tiques do dia: 0 = 06:00). */
	static String clock(int tod) {
		int minutes = (int) ((Math.floorMod(tod + 6000, WeatherForecast.DAY)) * 60L / WeatherForecast.HOUR);
		return LocalTime.of(minutes / 60 % 24, minutes % 60).format(PhoneOS.timeFormat());
	}

	/** Tiques do jogo em minutos reais, arredondados para cima ("menos de 1 min", "~5 min", "~1 h 20 min"). */
	static String minutes(long ticks) {
		if (ticks < WeatherForecast.REAL_MINUTE) {
			return Lang.t("handyphone.weather.soon");
		}
		long m = (ticks + WeatherForecast.REAL_MINUTE - 1) / WeatherForecast.REAL_MINUTE;
		if (m < 60) {
			return Lang.t("handyphone.weather.minutes", String.valueOf(m));
		}
		return Lang.t("handyphone.weather.hours_minutes", String.valueOf(m / 60), String.valueOf(m % 60));
	}

	/** Chance em porcentagem, de 5 em 5 (a simulação não tem mais precisão que isso). */
	static String percent(float p) {
		int v = Math.round(p * 20) * 5;
		return v + "%";
	}

	static int iconFor(float rain, float storm, boolean night, int precip) {
		if (rain >= 0.5f) {
			if (storm >= 0.5f) {
				return STORM;
			}
			return precip == PhonePayloads.PRECIP_SNOW ? SNOW : precip == PhonePayloads.PRECIP_NONE ? CLOUD : RAIN;
		}
		if (rain >= 0.2f) {
			return night ? CLOUD_MOON : CLOUD_SUN;
		}
		return night ? MOON : SUN;
	}

	/** Cores do céu do cartão do alto, de cima para baixo. */
	static Color[] sky(int icon) {
		return switch (icon) {
			case MOON -> new Color[] {new Color(0x1B2350), new Color(0x3B4C8A)};
			case RAIN -> new Color[] {new Color(0x4E5C74), new Color(0x8494AB)};
			case CLOUD -> new Color[] {new Color(0x6E7686), new Color(0xA2A9B6)};
			case SNOW -> new Color[] {new Color(0x7F97BA), new Color(0xBFD0E6)};
			case STORM -> new Color[] {new Color(0x2A2E45), new Color(0x585E7C)};
			default -> new Color[] {new Color(0x2F86E8), new Color(0x8FD0FF)};
		};
	}

	private static java.util.List<String> wrapLines(Graphics2D g, String text, float width) {
		java.util.List<String> out = new java.util.ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String tryLine = line.length() == 0 ? word : line + " " + word;
			if (line.length() > 0 && Ui.textWidth(g, tryLine) > width) {
				out.add(line.toString());
				line.setLength(0);
				line.append(word);
			} else {
				line.setLength(0);
				line.append(tryLine);
			}
		}
		if (line.length() > 0) {
			out.add(line.toString());
		}
		return out;
	}

	// ------------------------------------------------------------------ ícones

	/** Nuvem de largura {@code w} com o canto de cima à esquerda em (x, top); altura uns 55% da largura. */
	static Path2D cloud(float x, float top, float w) {
		float h = w * 0.55f;
		Area a = new Area(new RoundRectangle2D.Float(x, top + h * 0.45f, w, h * 0.55f, h * 0.55f, h * 0.55f));
		a.add(new Area(new Ellipse2D.Float(x + w * 0.14f, top + h * 0.22f, w * 0.4f, w * 0.4f)));
		a.add(new Area(new Ellipse2D.Float(x + w * 0.38f, top, w * 0.48f, w * 0.48f)));
		return new Path2D.Float(a);
	}

	private static void drop(Graphics2D g, float cx, float cy, Color c) {
		Path2D p = new Path2D.Float();
		p.moveTo(cx, cy - 3.6f);
		p.curveTo(cx + 2.8f, cy, cx + 2.6f, cy + 3.2f, cx, cy + 3.2f);
		p.curveTo(cx - 2.6f, cy + 3.2f, cx - 2.8f, cy, cx, cy - 3.6f);
		g.setColor(c);
		g.fill(p);
	}

	/** Ícone do tempo centrado em (cx, cy), com uns {@code s} pontos de lado; {@code onSky} = desenhado sobre o céu (nuvem branca). */
	static void icon(Graphics2D g, int kind, float cx, float cy, float s, boolean onSky) {
		Color sun = new Color(0xFFC53D), sunRay = new Color(0xFFB000);
		Color cloud = onSky ? Color.WHITE : new Color(0xB9C2D0), darkCloud = onSky ? new Color(0xE3E7EE) : new Color(0x8C96A8);
		Color moon = onSky ? new Color(0xF4F1DE) : new Color(0x7D86B8);
		float u = s / 34f;
		java.awt.geom.AffineTransform t = g.getTransform();
		g.translate(cx - 17 * u, cy - 17 * u);
		g.scale(u, u);
		g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		switch (kind) {
			case SUN -> {
				g.setColor(sunRay);
				for (int i = 0; i < 8; i++) {
					double ang = i * Math.PI / 4;
					g.draw(new Line2D.Double(17 + Math.cos(ang) * 10, 17 + Math.sin(ang) * 10, 17 + Math.cos(ang) * 13.5, 17 + Math.sin(ang) * 13.5));
				}
				g.setColor(sun);
				g.fill(new Ellipse2D.Float(10, 10, 14, 14));
			}
			case MOON -> moon(g, 17, 17, 12, moon, onSky);
			case CLOUD_SUN, CLOUD_MOON -> {
				if (kind == CLOUD_SUN) {
					g.setColor(sunRay);
					for (int i = 0; i < 8; i++) {
						double ang = i * Math.PI / 4;
						g.draw(new Line2D.Double(21 + Math.cos(ang) * 7.6, 12 + Math.sin(ang) * 7.6, 21 + Math.cos(ang) * 10, 12 + Math.sin(ang) * 10));
					}
					g.setColor(sun);
					g.fill(new Ellipse2D.Float(15.5f, 6.5f, 11, 11));
				} else {
					moon(g, 21, 12, 8.5f, moon, onSky);
				}
				g.setColor(cloud);
				g.fill(cloud(4, 13, 23));
			}
			default -> {
				// Nuvem com o que cai dela.
				g.setColor(kind == CLOUD ? cloud : darkCloud);
				g.fill(cloud(4, 4, 26));
				if (kind == RAIN || kind == STORM) {
					g.setColor(onSky ? new Color(0xBFE0FF) : new Color(0x2F6FD8));
					g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
					for (int i = 0; i < 3; i++) {
						float dx = 10 + i * 7;
						g.draw(new Line2D.Float(dx, 23, dx - 2, 29));
					}
				}
				if (kind == SNOW) {
					g.setColor(onSky ? Color.WHITE : new Color(0x7FA6D8));
					for (int i = 0; i < 3; i++) {
						g.fill(new Ellipse2D.Float(8.5f + i * 7, 24.5f + (i % 2) * 2.5f, 3.6f, 3.6f));
					}
				}
				if (kind == STORM) {
					Path2D bolt = new Path2D.Float();
					bolt.moveTo(18.5f, 19);
					bolt.lineTo(14, 26.5f);
					bolt.lineTo(17.5f, 26.5f);
					bolt.lineTo(15.5f, 33);
					bolt.lineTo(22, 24);
					bolt.lineTo(18.5f, 24);
					bolt.lineTo(20.5f, 19);
					bolt.closePath();
					g.setColor(new Color(0xFFD23D));
					g.fill(bolt);
				}
			}
		}
		g.setTransform(t);
	}

	/** Lua crescente: um círculo menos outro deslocado. */
	private static void moon(Graphics2D g, float cx, float cy, float r, Color c, boolean onSky) {
		Area a = new Area(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
		a.subtract(new Area(new Ellipse2D.Float(cx - r * 0.35f, cy - r * 1.25f, 2 * r, 2 * r)));
		g.setColor(c);
		g.fill(a);
	}
}
