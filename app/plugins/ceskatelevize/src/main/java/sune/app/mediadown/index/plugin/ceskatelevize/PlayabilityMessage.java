package sune.app.mediadown.index.plugin.ceskatelevize;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The times a playability message announces, e.g. {@code Video půjde přehrát od 1. 12. 00:00}. */
final class PlayabilityMessage {

	static final ZoneId ZONE = ZoneId.of("Europe/Prague");

	private static final List<String> PREFIXES = List.of("Video půjde přehrát", "Půjde sledovat pouze v TV vysílání");

	private static final String TOMORROW = "zítra";

	// "(dnes|zítra) od HH:MM" or "(od|vysílání) D. M. [YYYY] HH:MM", optionally "do HH:MM"
	private static final Pattern REGEX_TIMES = Pattern.compile(
		"(?:(dnes|zítra)\\s+od\\s+|(?:od|vysílání)\\s+(\\d{1,2})\\.\\s*(\\d{1,2})\\.(?:\\s*(\\d{4}))?\\s+)"
			+ "(\\d{1,2}):(\\d{2})(?:\\s+do\\s+(\\d{1,2}):(\\d{2}))?"
	);

	private PlayabilityMessage() {
	}

	private static int integer(Matcher matcher, int group) {
		return Integer.parseInt(matcher.group(group));
	}

	// For a date without a year, the nearest one
	private static LocalDate nearest(int day, int month, LocalDate today) {
		LocalDate nearest = null;
		long distance = Long.MAX_VALUE;

		for(int year = today.getYear() - 1; year <= today.getYear() + 1; ++year) {
			try {
				LocalDate date = LocalDate.of(year, month, day);
				long days = Math.abs(Duration.between(date.atStartOfDay(), today.atStartOfDay()).toDays());

				if(days < distance) {
					nearest = date;
					distance = days;
				}
			} catch(DateTimeException ex) {
				// E.g. 29. 2. of a common year
			}
		}

		return nearest;
	}

	private static OffsetDateTime at(LocalDate date, LocalTime time) {
		return ZonedDateTime.of(date, time, ZONE).toOffsetDateTime();
	}

	/** @return the announced times, empty if not understood */
	static List<OffsetDateTime> times(String message, ZonedDateTime now) {
		if(message == null) {
			return List.of();
		}

		String text = message.replace(' ', ' ').strip();

		if(PREFIXES.stream().noneMatch(text::startsWith)) {
			return List.of();
		}

		Matcher matcher = REGEX_TIMES.matcher(text);

		if(!matcher.find()) {
			return List.of();
		}

		try {
			LocalDate today = now.withZoneSameInstant(ZONE).toLocalDate();
			String relative = matcher.group(1);
			LocalDate date;

			if(relative != null) {
				date = TOMORROW.equals(relative) ? today.plusDays(1) : today;
			} else if(matcher.group(4) != null) {
				date = LocalDate.of(integer(matcher, 4), integer(matcher, 3), integer(matcher, 2));
			} else {
				date = nearest(integer(matcher, 2), integer(matcher, 3), today);
			}

			if(date == null) {
				return List.of();
			}

			LocalTime start = LocalTime.of(integer(matcher, 5), integer(matcher, 6));
			List<OffsetDateTime> times = new ArrayList<>(2);
			times.add(at(date, start));

			if(matcher.group(7) != null) {
				LocalTime end = LocalTime.of(integer(matcher, 7), integer(matcher, 8));
				times.add(at(end.isBefore(start) ? date.plusDays(1) : date, end));
			}

			return times;
		} catch(DateTimeException ex) {
			return List.of();
		}
	}
}
