package sune.app.mediadown.index.plugin.oneplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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

class OneplayEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://www.oneplay.cz/porad/1-ordinace-v-ruzove-zahrade-2");

	private final List<String> requests = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = OneplayEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	// The show's page with its first carousel padded to a full page
	private static JSONCollection show() throws IOException {
		JSONCollection data = JSON.read(resource("show.json")).getCollection("data");
		JSONCollection tiles = data.getCollection("layout.blocks.0.carousels.0.tiles");
		String tile = tiles.getCollection(0).toString(true);

		for(int i = tiles.length(); i < OneplayEpisodeLister.PAGE_SIZE; ++i) {
			tiles.add(JSON.read(tile.replace("4243074", String.valueOf(900 + i))));
		}

		return data;
	}

	private OneplayEpisodeLister lister() {
		return OneplayEpisodeLister.of((path, payload) -> {
			requests.add(path + " " + payload.toString(true));

			if(path.equals(OneplayEpisodeLister.PATH_CONTENT)) {
				assertEquals("show.1", payload.getString("contentId"));
				return show();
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
	void fullListingPagesUntilAShortPageAndSkipsTheSimilarShows() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("show.1"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(12 + 4, listing.episodes().size());
		assertEquals(2, requests.size());
		assertTrue(requests.get(1).contains("\"position\":13"));
	}

	// A full page of the given episodes
	private static JSONCollection page(int from) throws IOException {
		JSONCollection tiles = JSONCollection.emptyArray();
		String tile = JSON.read(resource("show.json")).getCollection("data.layout.blocks.0.carousels.0.tiles.0").toString(true);

		for(int i = 0; i < OneplayEpisodeLister.PAGE_SIZE; ++i) {
			tiles.add(JSON.read(tile.replace("4243074", String.valueOf(from + i))));
		}

		return JSONCollection.ofObject("carousel", JSONCollection.ofObject("tiles", tiles));
	}

	@Test
	void aFailureRightAfterAFullPageIsTheEndWhenNothingFollows() throws Exception {
		OneplayEpisodeLister lister = OneplayEpisodeLister.of((path, payload) -> {
			requests.add(path + " " + payload.toString(true));

			if(path.equals(OneplayEpisodeLister.PATH_CONTENT)) {
				return show();
			}

			return switch(payload.getInt("paging.position")) {
				case 13 -> page(100);
				case 24 -> {
					JSONCollection one = JSONCollection.emptyArray();
					one.add(page(100).getCollection("carousel.tiles").getCollection(11));
					yield JSONCollection.ofObject("carousel", JSONCollection.ofObject("tiles", one));
				}
				default -> throw new OneplayEpisodeLister.StatusException(path, "Error");
			};
		});

		EpisodeLister.Listing listing = lister.list(series("show.1"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(12 + 12, listing.episodes().size());
		assertEquals(4, requests.size());
		assertTrue(requests.get(3).contains("\"count\":2"));
	}

	@Test
	void aPageThatIsNotFullIsTheLastWithoutAnotherRequest() throws Exception {
		OneplayEpisodeLister lister = OneplayEpisodeLister.of((path, payload) -> {
			requests.add(path);
			return JSON.read(resource("show.json")).getCollection("data");
		});

		EpisodeLister.Listing listing = lister.list(series("show.1"), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(5, listing.episodes().size());
		assertEquals(1, requests.size());
	}

	@Test
	void aFailureWithMoreTilesAfterwardsIsNotTheEnd() throws Exception {
		OneplayEpisodeLister lister = OneplayEpisodeLister.of((path, payload) -> {
			if(path.equals(OneplayEpisodeLister.PATH_CONTENT)) {
				return show();
			}

			return switch(payload.getInt("paging.position")) {
				case 13 -> page(100);
				case 24 -> {
					JSONCollection two = JSONCollection.emptyArray();
					page(100).getCollection("carousel.tiles").collectionsIterable().forEach((tile) -> {
						if(two.length() < 2) {
							two.add(tile);
						}
					});
					yield JSONCollection.ofObject("carousel", JSONCollection.ofObject("tiles", two));
				}
				default -> throw new OneplayEpisodeLister.StatusException(path, "Error");
			};
		});

		assertThrows(
			OneplayEpisodeLister.StatusException.class,
			() -> lister.list(series("show.1"), null, EpisodeLister.Mode.FULL, Set.of())
		);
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
