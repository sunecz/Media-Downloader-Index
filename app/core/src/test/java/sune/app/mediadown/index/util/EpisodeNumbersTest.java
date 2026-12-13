package sune.app.mediadown.index.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class EpisodeNumbersTest {

	@Test
	void findsTheEpisodeNumber() {
		assertEquals(1060, EpisodeNumbers.number("1060. díl - Životy druhých"));
		assertEquals(41, EpisodeNumbers.number("41. epizóda | 7. 12. 2026"));
		assertEquals(7, EpisodeNumbers.number("Díl 7"));
		assertEquals(12, EpisodeNumbers.number("Farma Vojty Kotka - 12 díl"));
		assertEquals(3, EpisodeNumbers.number("3. časť"));
	}

	@Test
	void doesNotMistakeDatesAndOtherNumbersForEpisodes() {
		assertNull(EpisodeNumbers.number("Televizní noviny - pátek 11. prosince"));
		assertNull(EpisodeNumbers.number("7. 12. 2026"));
		assertNull(EpisodeNumbers.number("Díl 7.12.2026"));
		assertNull(EpisodeNumbers.number(null));
	}

	@Test
	void findsTheSeason() {
		assertEquals(3, EpisodeNumbers.season("3. série"));
		assertEquals(10, EpisodeNumbers.season("Série 10 - 4. díl"));
		assertEquals(2, EpisodeNumbers.season("Sezóna 2"));
		assertEquals(1, EpisodeNumbers.season("1. séria 109"));
		assertNull(EpisodeNumbers.season("1060. díl"));
	}

	@Test
	void findsTheSeasonInRomanNumerals() {
		assertEquals(3, EpisodeNumbers.season("III. řada"));
		assertEquals(14, EpisodeNumbers.season("XIV. řada"));
		assertEquals(4, EpisodeNumbers.season("Série IV"));
		assertEquals(9, EpisodeNumbers.season("9. řada"));
		assertNull(EpisodeNumbers.season("Vila řada"));
		assertNull(EpisodeNumbers.season("Bonusy"));
	}

	@Test
	void findsTheSeasonAndNumberOfShortForm() {
		assertArrayEquals(new int[] { 1, 3 }, EpisodeNumbers.seasonAndNumber("S1:E3"));
		assertArrayEquals(new int[] { 12, 104 }, EpisodeNumbers.seasonAndNumber("S12E104 Název"));
		assertNull(EpisodeNumbers.seasonAndNumber("Sezóna 1"));
	}
}
