package sune.app.mediadown.index.plugin.ceskatelevize;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

class PlayabilityMessageTest {

	private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 11, 22, 13, 0, 0, 0, PlayabilityMessage.ZONE);

	private static OffsetDateTime prague(int year, int month, int day, int hour, int minute) {
		return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, PlayabilityMessage.ZONE).toOffsetDateTime();
	}

	private static List<OffsetDateTime> times(String message) {
		return PlayabilityMessage.times(message, NOW);
	}

	private static List<OffsetDateTime> times(String message, ZonedDateTime now) {
		return PlayabilityMessage.times(message, now);
	}

	@Test
	void playableFrom() {
		assertEquals(List.of(prague(2026, 12, 1, 0, 0)), times("Video půjde přehrát od 1. 12. 00:00"));
	}

	@Test
	void broadcastOnly() {
		assertEquals(
			List.of(prague(2026, 12, 1, 14, 40)),
			times("Půjde sledovat pouze v TV vysílání 1. 12. 14:40 na ČT1")
		);
		assertEquals(
			List.of(prague(2026, 12, 2, 20, 15)),
			times("Půjde sledovat pouze v TV vysílání 2. 12. 20:15 na ČT art")
		);
	}

	@Test
	void playableFromUntil() {
		assertEquals(
			List.of(prague(2026, 11, 28, 19, 45), prague(2026, 11, 28, 19, 48)),
			times("Video půjde přehrát od 28. 11. 19:45 do 19:48")
		);
	}

	@Test
	void untilAfterMidnightIsTheNextDay() {
		assertEquals(
			List.of(prague(2026, 11, 28, 23, 30), prague(2026, 11, 29, 1, 15)),
			times("Video půjde přehrát od 28. 11. 23:30 do 01:15")
		);
	}

	@Test
	void todayAndTomorrow() {
		assertEquals(List.of(prague(2026, 11, 22, 6, 0)), times("Video půjde přehrát dnes od 06:00"));
		assertEquals(
			List.of(prague(2026, 11, 22, 9, 20), prague(2026, 11, 22, 10, 58)),
			times("Video půjde přehrát dnes od 09:20 do 10:58")
		);
		assertEquals(List.of(prague(2026, 11, 23, 20, 15)), times("Video půjde přehrát zítra od 20:15"));
	}

	@Test
	void dateWithYear() {
		assertEquals(List.of(prague(2027, 1, 1, 1, 0)), times("Video půjde přehrát od 1. 1. 2027 01:00"));
		assertEquals(
			List.of(prague(2027, 1, 10, 22, 15), prague(2027, 1, 11, 0, 0)),
			times("Video půjde přehrát od 10. 1. 2027 22:15 do 00:00")
		);
		assertEquals(
			List.of(prague(2027, 1, 3, 14, 15)),
			times("Půjde sledovat pouze v TV vysílání 3. 1. 2027 14:15 na ČT1")
		);
		// The given year wins over the nearest one
		assertEquals(List.of(prague(2028, 12, 1, 0, 0)), times("Video půjde přehrát od 1. 12. 2028 00:00"));
		assertEquals(List.of(), times("Video půjde přehrát od 29. 2. 2027 10:00"));
	}

	@Test
	void theYearIsTheNearestOne() {
		ZonedDateTime december = ZonedDateTime.of(2026, 12, 28, 12, 0, 0, 0, PlayabilityMessage.ZONE);
		ZonedDateTime january = ZonedDateTime.of(2027, 1, 2, 12, 0, 0, 0, PlayabilityMessage.ZONE);

		assertEquals(List.of(prague(2027, 1, 3, 0, 0)), times("Video půjde přehrát od 3. 1. 00:00", december));
		assertEquals(List.of(prague(2026, 12, 30, 20, 0)), times("Video půjde přehrát od 30. 12. 20:00", january));
		// A stale message stays in the past, not a year ahead
		ZonedDateTime dayAfter = ZonedDateTime.of(2026, 12, 2, 12, 0, 0, 0, PlayabilityMessage.ZONE);
		assertEquals(List.of(prague(2026, 12, 1, 0, 0)), times("Video půjde přehrát od 1. 12. 00:00", dayAfter));
	}

	@Test
	void nonBreakingSpacesAreSpaces() {
		assertEquals(List.of(prague(2026, 12, 1, 0, 0)), times("Video půjde přehrát od 1. 12. 00:00"));
	}

	@Test
	void otherMessagesAnnounceNothing() {
		assertEquals(List.of(), times(null));
		assertEquals(List.of(), times("ČT nemá práva pro internet"));
		assertEquals(List.of(), times("Omlouváme se, ale video nemáme k dispozici. Vyberte si prosím jiné video z naší nabídky."));
		assertEquals(List.of(), times("Pořad nemá stanovený termín publikace. Vyberte si prosím jiné video z naší nabídky."));
		assertEquals(List.of(), times("Vysílání od 1. 12. 00:00"));
	}

	@Test
	void messageWithoutATimeAnnouncesNothing() {
		assertEquals(List.of(), times("Video půjde přehrát brzy"));
		assertEquals(List.of(), times("Video půjde přehrát od 1. 12."));
		assertEquals(List.of(), times("Video půjde přehrát od 31. 2. 10:00"));
		assertEquals(List.of(), times("Video půjde přehrát od 1. 12. 25:00"));
	}
}
