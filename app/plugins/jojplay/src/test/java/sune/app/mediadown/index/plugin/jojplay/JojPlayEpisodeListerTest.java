package sune.app.mediadown.index.plugin.jojplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

class JojPlayEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://play.joj.sk/series/00Bvoh8Mku9QzSrKwbKb");

	private final List<JSONCollection> queries = new ArrayList<>();

	private static String resource() throws IOException {
		try(var stream = JojPlayEpisodeListerTest.class.getResourceAsStream("episodes-videos.json")) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private JojPlayEpisodeLister lister() {
		return new JojPlayEpisodeLister((parent, query) -> {
			assertEquals(Firestore.DOCUMENTS, parent);
			queries.add(query);
			return JSON.read(resource());
		});
	}

	private static TVSeries series(String tagId) {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);

		if(tagId != null) {
			series.extra().set("ids", JSONCollection.ofObject("tagId", tagId));
		}

		return series;
	}

	@Test
	void queriesThePublishedVideosOfTheSeriesTag() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("BSGdOiaEZULjbev6t61r"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(2, listing.episodes().size());
		assertEquals(1, queries.size());
		assertEquals("videos", queries.get(0).getString("from.0.collectionId"));
		assertTrue(queries.get(0).toString(true).contains("tags/BSGdOiaEZULjbev6t61r"));
		assertTrue(queries.get(0).toString(true).contains("ENCODING_DONE"));
	}

	@Test
	void anEpisodeHasItsFields() throws Exception {
		Episode first = lister().list(series("BSGdOiaEZULjbev6t61r"), null, EpisodeLister.Mode.FULL, Set.of())
			.episodes().get(0);

		assertEquals(URI.create("https://play.joj.sk/player/U95g6yR0A1tukG3hkAio"), first.uri());
		assertEquals("Studená vojna", first.title());
		assertEquals(1, first.season());
		assertEquals(2, first.number());
		assertEquals(Duration.ofMillis(3552560), first.duration());
		assertTrue(first.description().startsWith("Od konca 40. rokov"));
		assertTrue(first.image().toString().startsWith("https://assets.tivio.studio/videos/U95g6yR0A1tukG3hkAio/cover"));
		assertEquals("U95g6yR0A1tukG3hkAio", first.extra().getString("ids.id"));
	}

	@Test
	void anEpisodeWithoutNumbersIsKeptAndReadFromItsName() throws Exception {
		String documents = resource().replace("\"seasonNumber\"", "\"x1\"").replace("\"episodeNumber\"", "\"x2\"")
			.replace("2. Studená vojna", "2. Epizóda");
		JojPlayEpisodeLister lister = new JojPlayEpisodeLister((parent, query) -> JSON.read(documents));

		Episode first = lister.list(series("BSGdOiaEZULjbev6t61r"), null, EpisodeLister.Mode.FULL, Set.of())
			.episodes().get(0);

		assertNull(first.season());
		assertEquals(2, first.number());
	}

	@Test
	void aSubscriptionVideoIsPaidAndAnAdvertisementOnlyOneIsFree() throws Exception {
		assertEquals(
			EpisodeAvailability.PAID,
			lister().list(series("BSGdOiaEZULjbev6t61r"), null, EpisodeLister.Mode.FULL, Set.of())
				.episodes().get(0).availability()
		);

		JSONCollection ads = JSON.read("[{\"type\":\"advertisement\"},{\"type\":\"advertisement\"}]");
		assertEquals(EpisodeAvailability.FREE, JojPlayEpisodeLister.availability(ads));
		assertNull(JojPlayEpisodeLister.availability(JSON.read("[]")));
		assertNull(JojPlayEpisodeLister.availability(JSON.read("[{\"type\":\"other\"}]")));
		assertNull(JojPlayEpisodeLister.availability(null));
	}

	@Test
	void pagesFollowTheLastDocumentName() throws Exception {
		JSONCollection page = JSON.read(resource());
		StringBuilder full = new StringBuilder("[");

		for(int i = 0; i < JojPlayEpisodeLister.PAGE_SIZE; ++i) {
			JSONCollection document = page.getCollection(i % 2 + ".document").copy();
			document.set("name", "projects/tivio-production/databases/(default)/documents/videos/v" + i);
			full.append(i == 0 ? "" : ",").append(JSONCollection.ofObject("document", document).toString(true));
		}

		String first = full.append("]").toString();
		List<String> after = new ArrayList<>();

		EpisodeLister.Listing listing = new JojPlayEpisodeLister((_, query) -> {
			JSONCollection start = query.getCollection("startAt.values.0");
			after.add(start != null ? start.getString("referenceValue") : null);
			return after.size() == 1 ? JSON.read(first) : JSON.read("[{\"readTime\":\"x\"}]");
		}).list(series("t"), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(JojPlayEpisodeLister.PAGE_SIZE, listing.episodes().size());
		assertEquals(2, after.size());
		assertNull(after.get(0));
		assertTrue(after.get(1).endsWith("/videos/v" + (JojPlayEpisodeLister.PAGE_SIZE - 1)));
	}

	@Test
	void programsWithoutATagHaveNoEpisodes() throws Exception {
		assertTrue(lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of()).episodes().isEmpty());
		assertTrue(queries.isEmpty());
	}
}
