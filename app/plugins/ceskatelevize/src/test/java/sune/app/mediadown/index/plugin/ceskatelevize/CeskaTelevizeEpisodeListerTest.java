package sune.app.mediadown.index.plugin.ceskatelevize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class CeskaTelevizeEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://www.ceskatelevize.cz/porady/10195164142-vypravej/");

	private final List<JSONCollection> requests = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = CeskaTelevizeEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private CeskaTelevizeEpisodeLister lister() {
		return CeskaTelevizeEpisodeLister.of((body) -> {
			JSONCollection request = JSON.read(body);
			requests.add(request);
			assertEquals("10195164142", request.getString("variables.id"));
			return JSON.read(resource(request.getString("variables.after") == null ? "page1.json" : "page2.json"));
		});
	}

	private static TVSeries series(String sidp) {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);

		if(sidp != null) {
			series.extra().set("ids", JSONCollection.ofObject("sidp", sidp));
		}

		return series;
	}

	private List<Episode> episodes() throws Exception {
		return lister().list(series("10195164142"), null, EpisodeLister.Mode.INCREMENTAL, Set.of()).episodes();
	}

	@Test
	void pagesUntilAllTheEpisodesAreListed() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("10195164142"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(3 + 3, listing.episodes().size());
		assertEquals(2, requests.size());
		assertNull(requests.get(0).getString("variables.after"));
		assertEquals("c1", requests.get(1).getString("variables.after"));
		assertEquals(100, requests.get(1).getInt("variables.limit"));
	}

	@Test
	void anIncrementalPassStopsAtAPageOfKnownEpisodes() throws Exception {
		Set<URI> known = Set.copyOf(episodes().stream().map(Episode::uri).toList());
		requests.clear();

		EpisodeLister.Listing listing = lister().list(series("10195164142"), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertFalse(listing.full());
		assertEquals(1, requests.size());
	}

	@Test
	void anEpisodeHasItsFields() throws Exception {
		Episode first = episodes().get(0);

		assertEquals(URI.create("https://www.ceskatelevize.cz/porady/10195164142-vypravej/208522161400001/"), first.uri());
		assertEquals("Od začátku", first.title());
		assertEquals(1, first.season());
		assertEquals(1, first.number());
		assertEquals(Duration.ofSeconds(3125), first.duration());
		assertEquals("2026-01-09T09:35Z", first.datePublished().toString());
		assertTrue(first.description().startsWith("Píše se září roku 1964"));
		assertTrue(first.image().toString().startsWith("https://ctfs.ceskatelevize.cz/img/"));
		assertEquals(EpisodeAvailability.FREE, first.availability());
		assertEquals("208522161400001", first.extra().getString("ids.id"));
		assertEquals("I. řada", first.extra().getString("group"));
		assertEquals(26, first.extra().getInt("seasonEpisodes"));
	}

	@Test
	void anUnplayableEpisodeIsUnavailableAndMissingFieldsStayUnknown() throws Exception {
		Episode special = episodes().get(3);

		assertEquals("Speciál", special.title());
		assertEquals(EpisodeAvailability.UNAVAILABLE, special.availability());
		assertNull(special.season());
		assertNull(special.number());
		assertNull(special.duration());
		assertNull(special.description());
		assertNull(special.image());

		Episode plain = episodes().get(5);
		assertEquals("Bez čísla", plain.title());
		assertNull(plain.season());
		assertNull(plain.number());
		assertNull(plain.duration());
		assertNull(plain.description());
	}

	@Test
	void seasonsAreNumberedFromTheirNames() throws Exception {
		assertEquals(2, episodes().get(4).season());
		assertEquals(41, episodes().get(4).number());
		assertEquals(3, CeskaTelevizeEpisodeLister.season("III. řada"));
		assertEquals(14, CeskaTelevizeEpisodeLister.season("XIV. řada"));
		assertEquals(9, CeskaTelevizeEpisodeLister.season("9. řada"));
		assertEquals(2, CeskaTelevizeEpisodeLister.season("2. série"));
		assertNull(CeskaTelevizeEpisodeLister.season("Bonusy"));
		assertNull(CeskaTelevizeEpisodeLister.season(null));
	}

	@Test
	void aNumberMayHaveAWordInFrontAndNoTitleAfter() {
		Episode episode = CeskaTelevizeEpisodeLister.episode(
			"https://www.ceskatelevize.cz/porady/1-a/",
			JSON.read("{\"id\":\"2\",\"title\":\"Epizoda 3/10\",\"playable\":true}")
		);

		assertEquals(3, episode.number());
		assertEquals("Epizoda 3/10", episode.title());
		assertEquals(10, episode.extra().getInt("seasonEpisodes"));
	}

	@Test
	void programsWithoutASidpHaveNoEpisodes() throws Exception {
		assertTrue(lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of()).episodes().isEmpty());
		assertTrue(requests.isEmpty());
	}

	@Test
	void anEmptyTitleIsKeptAndAMissingOneIsNot() {
		assertEquals("", CeskaTelevizeEpisodeLister.episode(
			"https://www.ceskatelevize.cz/porady/x/", JSON.read("{\"id\": \"1\", \"title\": \"\"}")
		).title());
		assertNull(CeskaTelevizeEpisodeLister.episode(
			"https://www.ceskatelevize.cz/porady/x/", JSON.read("{\"id\": \"1\"}")
		));
	}
}
