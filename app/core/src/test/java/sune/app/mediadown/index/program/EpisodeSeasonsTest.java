package sune.app.mediadown.index.program;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;

class EpisodeSeasonsTest {

	private static Episode episode(String name, Integer season, Integer number) {
		Episode episode = new Episode();
		episode.uri(URI.create("https://test.example/" + name));
		episode.season(season);
		episode.number(number);
		return episode;
	}

	@Test
	void numberedEpisodesGetTheFirstSeasonAndAMark() {
		Episode numbered = episode("a", null, 5), plain = episode("b", null, null);

		assertFalse(EpisodeSeasons.assume(List.of(numbered, plain), false));
		assertEquals(1, numbered.season());
		assertTrue(numbered.extra().getBoolean("seasonAssumed"));
		assertNull(plain.season());
		assertFalse(plain.extra().has("seasonAssumed"));
	}

	@Test
	void aStatedSeasonOfTheSliceOrOfAnEarlierOneStopsTheAssumption() {
		Episode first = episode("a", 3, 1), second = episode("b", null, 2);

		assertTrue(EpisodeSeasons.assume(List.of(first, second), false));
		assertNull(second.season());

		Episode third = episode("c", null, 1);
		assertTrue(EpisodeSeasons.assume(List.of(third), true));
		assertNull(third.season());
	}

	@Test
	void repeatedNumbersTellOfSeasonsTheSourceDoesNotName() {
		Episode first = episode("a", null, 1), second = episode("b", null, 1);

		assertFalse(EpisodeSeasons.assume(List.of(first, second), false));
		assertNull(first.season());
		assertNull(second.season());
	}
}
