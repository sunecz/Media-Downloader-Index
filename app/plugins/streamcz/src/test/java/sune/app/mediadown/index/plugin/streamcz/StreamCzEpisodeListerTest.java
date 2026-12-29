package sune.app.mediadown.index.plugin.streamcz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import sune.app.mediadown.index.program.EpisodePass;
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

	// Tags of the show as name to id
	private final java.util.Map<String, String> tags = new java.util.LinkedHashMap<>();
	private int seasonRequests;

	private static String tagsResponse(java.util.Map<String, String> tags) {
		JSONCollection edges = JSONCollection.emptyArray();
		tags.forEach((name, id) -> edges.add(JSONCollection.ofObject("node", JSONCollection.ofObject("id", id, "name", name))));
		return JSONCollection.ofObject(
			"data", JSONCollection.ofObject(
				"tagData", JSONCollection.ofObject("directTagsConnection", JSONCollection.ofObject("edges", edges))
			)
		).toString(true);
	}

	private StreamCzEpisodeLister lister() {
		return StreamCzEpisodeLister.of((body) -> {
			JSONCollection request = JSON.read(body);

			if(request.getString("query").contains("LoadSeasons")) {
				++seasonRequests;
				assertEquals("VGFnOjEyODE4MTI", request.getString("variables.id"));
				return JSON.read(tagsResponse(tags));
			}

			requests.add(request);

			if(tags.isEmpty()) {
				assertEquals("VGFnOjEyODE4MTI", request.getString("variables.id"));
			}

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
		assertNull(first.extra().getString("group"));
	}

	@Test
	void anEpisodeKnowsTheTagItIsListedIn() throws Exception {
		tags.put("Epizody", "episodes");

		Episode first = lister().list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of())
			.episodes().get(0);

		assertEquals("Epizody", first.extra().getString("group"));
		assertNotNull(first.extra().getString("ids.id"));
		assertEquals("65615886", first.extra().getString("ids.dotId"));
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
			JSONCollection request = JSON.read(body);

			if(!request.getString("query").contains("LoadSeasons")) {
				requests.add(request);
			}

			return JSON.read(resource("page1.json"));
		}).list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertFalse(listing.full());
		assertEquals(1, requests.size());
	}

	@Test
	void aShowWithoutAnEndIsStoppedByThePageLimit() {
		assertThrows(IllegalStateException.class, () -> StreamCzEpisodeLister.of((body) -> {
			JSONCollection request = JSON.read(body);

			if(!request.getString("query").contains("LoadSeasons")) {
				requests.add(request);
			}

			return JSON.read(resource("page1.json"));
		}).list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of()));

		assertEquals(EpisodePass.MAX_PAGES, requests.size());
	}

	@Test
	void programsWithoutAnIdHaveNoEpisodes() throws Exception {
		assertTrue(lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of()).episodes().isEmpty());
		assertTrue(requests.isEmpty());
	}

	private List<String> listedTags(EpisodeLister.Mode mode, Set<URI> known) throws Exception {
		lister().list(series("VGFnOjEyODE4MTI"), null, mode, known);
		return requests.stream().map((r) -> r.getString("variables.id")).distinct().toList();
	}

	@Test
	void aShowWithoutTagsIsListedWhole() throws Exception {
		assertEquals(List.of("VGFnOjEyODE4MTI"), listedTags(EpisodeLister.Mode.FULL, Set.of()));
		assertEquals(1, seasonRequests);
	}

	@Test
	void onlyTheEpisodesTagIsListedWhenThereIsOne() throws Exception {
		tags.put("Bonusy", "bonus");
		tags.put("Epizody", "episodes");
		tags.put("1. série", "s1");
		tags.put("Noční obloha", "other");

		assertEquals(List.of("episodes"), listedTags(EpisodeLister.Mode.FULL, Set.of()));
	}

	@Test
	void theSeasonsAreListedWithoutTheBonuses() throws Exception {
		tags.put("5. série", "s5");
		tags.put("Bonusy", "bonus");
		tags.put("První řada", "s1");
		tags.put("Film Prezident Blaník", "film");

		assertEquals(List.of("s5", "s1"), listedTags(EpisodeLister.Mode.FULL, Set.of()));
	}

	@Test
	void theTagsAreKnownAfterTheFirstPage() throws Exception {
		tags.put("5. série", "s5");
		tags.put("1. série", "s1");
		StreamCzEpisodeLister lister = lister();
		TVSeries series = series("VGFnOjEyODE4MTI");

		EpisodeLister.Page first = lister.page(series, null);
		EpisodeLister.Page second = lister.page(series, first.next());

		assertEquals(1, seasonRequests);
		assertEquals(2, requests.size());
		assertEquals("s5", requests.get(0).getString("variables.id"));
		assertEquals("c1", first.next().getString("after"));
		assertEquals("s1", second.next().getCollection("sources").getCollection(1).getString("id"));
		assertEquals(1, second.next().getInt("index"));
	}

	@Test
	void anIncrementalPassChecksEachTagBeforeStopping() throws Exception {
		tags.put("2. série", "s2");
		tags.put("1. série", "s1");
		Set<URI> known = Set.copyOf(
			lister().list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.FULL, Set.of())
				.episodes().stream().map(Episode::uri).toList()
		);
		requests.clear();

		lister().list(series("VGFnOjEyODE4MTI"), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertEquals(List.of("s2", "s1"), requests.stream().map((r) -> r.getString("variables.id")).toList());
	}

	@Test
	void anEmptyNameIsKeptAndAMissingOneIsNot() {
		assertEquals("", StreamCzEpisodeLister.episode(
			PROGRAM, JSON.read("{\"id\": \"1\", \"name\": \"\", \"urlName\": \"x\"}")
		).title());
		assertNull(StreamCzEpisodeLister.episode(PROGRAM, JSON.read("{\"id\": \"1\", \"urlName\": \"x\"}")));
	}
}
