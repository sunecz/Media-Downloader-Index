package sune.app.mediadown.index.plugin.streamcz;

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

class StreamCzEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://www.stream.cz/na-dne");

	private final List<JSONCollection> requests = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = StreamCzEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private StreamCzEpisodeLister lister() {
		return StreamCzEpisodeLister.of((body) -> {
			JSONCollection request = JSON.read(body);
			requests.add(request);
			assertEquals("VGFnOjEyODE4MTI", request.getString("variables.id"));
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
	void fullListingFollowsTheCursorToTheEnd() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(5, listing.episodes().size());
		assertEquals(2, requests.size());
		assertEquals("", requests.get(0).getString("variables.after"));
		assertEquals("c1", requests.get(1).getString("variables.after"));
	}

	@Test
	void anEpisodeHasItsFields() throws Exception {
		Episode first = lister().list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of())
			.episodes().get(0);

		assertEquals(URI.create("https://www.stream.cz/na-dne/6-o-konci-a-zacatku-65615886"), first.uri());
		assertEquals("6. O konci a začátku", first.title());
		assertEquals(1, first.season());
		assertEquals(6, first.number());
		assertEquals(Duration.ofSeconds(1734), first.duration());
		assertEquals("2026-11-27T19:30Z", first.datePublished().toString());
		assertTrue(first.description().startsWith("Divadelní sezóna končí"));
		assertTrue(first.image().toString().startsWith("https://"));
		assertEquals(EpisodeAvailability.FREE, first.availability());
	}

	@Test
	void numbersAreOnlyKnownFromThePrefix() throws Exception {
		Episode second = lister().list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of())
			.episodes().get(1);

		assertNull(second.season());
		assertNull(second.number());
	}

	@Test
	void incrementalListingStopsAtTheFirstKnownPage() throws Exception {
		StreamCzEpisodeLister lister = lister();
		Set<URI> known = Set.copyOf(
			lister.list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of())
				.episodes().stream().map(Episode::uri).toList()
		);
		requests.clear();

		EpisodeLister.Listing listing = StreamCzEpisodeLister.of((body) -> {
			requests.add(JSON.read(body));
			return JSON.read(resource("page1.json"));
		}).list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertFalse(listing.full());
		assertEquals(1, requests.size());
	}

	@Test
	void aShowTooLongToListIsNotListedAsWhole() throws Exception {
		EpisodeLister.Listing listing = StreamCzEpisodeLister.of((body) -> {
			requests.add(JSON.read(body));
			return JSON.read(resource("page1.json"));
		}).list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of());

		assertFalse(listing.full());
		assertEquals(StreamCzEpisodeLister.MAX_PAGES, requests.size());
	}

	@Test
	void programsWithoutAnIdHaveNoEpisodes() throws Exception {
		assertTrue(lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of()).episodes().isEmpty());
		assertTrue(requests.isEmpty());
	}
}
