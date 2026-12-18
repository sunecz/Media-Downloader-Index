package sune.app.mediadown.index.plugin.stvr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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

class StvrEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://www.stvr.sk/televizia/archiv/10870");

	private final List<URI> requests = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = StvrEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private StvrEpisodeLister lister() {
		return StvrEpisodeLister.of((uri) -> {
			requests.add(uri);
			return JSON.read(resource(requests.size() == 1 ? "page1.json" : "page2.json"));
		});
	}

	private static TVSeries series(String id) {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);

		if(id != null) {
			series.extra().set("ids", JSONCollection.ofObject("id", id));
		}

		return series;
	}

	@Test
	void fullListingFollowsThePagesToTheEnd() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("10870"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(4, listing.episodes().size());
		assertEquals(2, requests.size());
		assertEquals(
			URI.create("https://www.stvr.sk/json/tv/archiv?e=1&archive=1&o=desc&s=10870&p=1&l=500"),
			requests.get(0)
		);
		assertEquals(
			URI.create("https://www.stvr.sk/json/tv/archiv?e=1&archive=1&o=desc&s=10870&p=2&l=500"),
			requests.get(1)
		);
	}

	@Test
	void theLastPageHasNoContinuation() throws Exception {
		StvrEpisodeLister lister = lister();
		TVSeries series = series("10870");

		EpisodeLister.Page first = lister.page(series, null);
		EpisodeLister.Page last = lister.page(series, first.next());

		assertEquals(2, first.next().getInt("page"));
		assertNull(last.next());
	}

	@Test
	void anEpisodeHasItsFields() throws Exception {
		Episode first = lister().list(series("10870"), null, EpisodeLister.Mode.FULL, Set.of()).episodes().get(0);

		assertEquals(URI.create("https://www.stvr.sk/televizia/archiv/10870/104176"), first.uri());
		assertEquals("Šoféri a ich riaditelia", first.title());
		assertTrue(first.description().startsWith("V troch autách"));
		assertEquals("2016-09-02T21:50+02:00", first.datePublished().toString());
		assertTrue(first.image().toString().startsWith("https://www.stvr.sk/media/"));
		assertEquals(EpisodeAvailability.FREE, first.availability());
		assertNull(first.season());
		assertNull(first.number());
		assertNull(first.duration());
		assertEquals("104176", first.extra().getString("ids.id"));
		assertTrue(first.extra().getBoolean("premiere"));
		assertFalse(first.extra().has("licensedUntil"));
	}

	@Test
	void theShowsNameIsTheTitleWithoutASubtitle() throws Exception {
		Episode episode = lister().list(series("10870"), null, EpisodeLister.Mode.FULL, Set.of()).episodes().get(2);

		assertTrue(episode.title().startsWith("Informácie pre tipujúcich"));
		assertNull(episode.description());
		assertEquals("2026-12-24T23:59:59+01:00", episode.extra().getString("licensedUntil"));
	}

	@Test
	void aRepeatIsNotAPremiere() throws Exception {
		JSONCollection item = JSON.read("""
			{"ID": 7, "name": "Show", "subtitle": "", "air": "2020-07-01 10:00:00", "status_premiere": "N"}""");

		Episode episode = StvrEpisodeLister.episode("1", item);

		assertFalse(episode.extra().getBoolean("premiere", true));
		assertEquals("2020-07-01T10:00+02:00", episode.datePublished().toString());
	}

	@Test
	void anItemWithoutAnIdOrATitleIsSkipped() {
		assertNull(StvrEpisodeLister.episode("1", JSON.read("{\"name\": \"Show\"}")));
		assertNull(StvrEpisodeLister.episode("1", JSON.read("{\"ID\": 7, \"name\": \"\", \"subtitle\": \"\"}")));
	}

	@Test
	void incrementalListingStopsAtTheFirstKnownPage() throws Exception {
		Set<URI> known = Set.of(
			URI.create("https://www.stvr.sk/televizia/archiv/10870/104176"),
			URI.create("https://www.stvr.sk/televizia/archiv/10870/103969"),
			URI.create("https://www.stvr.sk/televizia/archiv/10870/635777")
		);

		EpisodeLister.Listing listing = lister().list(series("10870"), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertFalse(listing.full());
		assertEquals(1, requests.size());
	}

	@Test
	void programsWithoutAnIdHaveNoEpisodes() throws Exception {
		EpisodeLister.Listing listing = lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.episodes().isEmpty());
		assertTrue(requests.isEmpty());
	}

	@Test
	void aResponseWithoutEpisodesIsInvalid() {
		StvrEpisodeLister lister = StvrEpisodeLister.of((uri) -> JSON.read("{\"paging\": {}}"));

		assertThrows(IOException.class, () -> lister.page(series("10870"), null));
	}
}
