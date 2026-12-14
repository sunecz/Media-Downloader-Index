package sune.app.mediadown.index.plugin.oneplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

class OneplayEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://www.oneplay.cz/porad/1-ordinace-v-ruzove-zahrade-2");

	private final List<String> requests = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = OneplayEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private OneplayEpisodeLister lister() {
		return OneplayEpisodeLister.of((path, payload) -> {
			requests.add(path + " " + payload.toString(true));

			if(path.equals(OneplayEpisodeLister.PATH_CONTENT)) {
				assertEquals("show.1", payload.getString("contentId"));
				return JSON.read(resource("show.json")).getCollection("data");
			}

			assertEquals("show:1;parent:64;carousel:65", payload.getString("carouselId"));
			assertEquals(12, payload.getInt("paging.count"));

			return switch(payload.getInt("paging.position")) {
				case 13 -> JSON.read(resource("page2.json")).getCollection("data");
				default -> JSON.read("{\"data\":{\"carousel\":{\"tiles\":[]}}}").getCollection("data");
			};
		});
	}

	private static TVSeries series(String contentId) {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);

		if(contentId != null) {
			series.extra().set("ids", JSONCollection.ofObject("contentId", contentId));
		}

		return series;
	}

	@Test
	void fullListingPagesUntilAnEmptyPageAndSkipsTheSimilarShows() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("show.1"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(5 + 4, listing.episodes().size());
		assertEquals(3, requests.size());
		assertTrue(requests.get(2).contains("\"position\":25"));
	}

	@Test
	void anEpisodeHasItsSeasonNumberAndAvailability() throws Exception {
		Episode newest = lister().list(series("show.1"), null, EpisodeLister.Mode.FULL, Set.of()).episodes().get(0);

		assertEquals("1271. díl - Střelená holka", newest.title());
		assertEquals(
			URI.create("https://www.oneplay.cz/porad/1-ordinace-v-ruzove-zahrade-2/epizoda/4243074-1271-dil-strelena-holka"),
			newest.uri()
		);
		assertEquals(27, newest.season());
		assertEquals(1271, newest.number());
		assertEquals(EpisodeAvailability.PAID, newest.availability());
		assertEquals("4243074", newest.extra().getString("ids.id"));
		assertEquals("27. série", newest.extra().getString("group"));
		assertFalse(newest.image().toString().contains("{WIDTH}"));
	}

	@Test
	void anEpisodeWithoutPremiumIsFreeAndWithoutTheFlagUnknown() throws Exception {
		JSONCollection show = JSON.read(resource("show.json").replace("\"isPremium\": true", "\"isPremium\": false"));
		JSONCollection tile = show.getCollection("data.layout.blocks.0.carousels.0.tiles.0");

		assertEquals(EpisodeAvailability.FREE, OneplayEpisodeLister.episode(tile).availability());
		assertNull(OneplayEpisodeLister.availability(JSONCollection.ofObject("id", "x")));
		assertEquals(
			EpisodeAvailability.PAID,
			OneplayEpisodeLister.availability(JSONCollection.ofObject("isPremium", true))
		);
	}

	@Test
	void incrementalListingStopsAtTheFirstKnownPage() throws Exception {
		OneplayEpisodeLister lister = lister();
		Set<URI> known = Set.copyOf(
			lister.list(series("show.1"), null, EpisodeLister.Mode.FULL, Set.of())
				.episodes().stream().map(Episode::uri).toList()
		);
		requests.clear();

		EpisodeLister.Listing listing = lister.list(series("show.1"), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertFalse(listing.full());
		assertEquals(1, requests.size());
	}

	@Test
	void programsWithoutAContentIdHaveNoEpisodes() throws Exception {
		assertTrue(lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of()).episodes().isEmpty());
		assertTrue(requests.isEmpty());
	}

	@Test
	void theRequestBodyIsStableAndTheRequestIdFollowsTheCall() {
		JSONCollection first = JSONCollection.ofObject("contentId", "show.1");

		assertEquals(
			OneplayEpisodeLister.body(OneplayEpisodeLister.PATH_CONTENT, first),
			OneplayEpisodeLister.body(
				OneplayEpisodeLister.PATH_CONTENT, JSONCollection.ofObject("contentId", "show.1")
			)
		);
		assertNotEquals(
			OneplayEpisodeLister.body(OneplayEpisodeLister.PATH_CONTENT, first),
			OneplayEpisodeLister.body(
				OneplayEpisodeLister.PATH_CONTENT, JSONCollection.ofObject("contentId", "show.2")
			)
		);
	}
}
