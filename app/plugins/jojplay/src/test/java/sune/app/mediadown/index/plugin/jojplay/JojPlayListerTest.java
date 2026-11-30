package sune.app.mediadown.index.plugin.jojplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.plugin.jojplay.JojPlayLister.Kind;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class JojPlayListerTest {

	private static final URI SEED = URI.create("https://play.joj.sk/series");
	private static final String TIME = "2026-11-13T11:22:24.231041Z";

	private static String field(String name) {
		return "\"name\": {\"mapValue\": {\"fields\": {\"sk\": {\"stringValue\": \"" + name + "\"}}}}";
	}

	// A result of the query, the other fields are given as JSON members
	private static String result(String collection, String id, String name, String... others) {
		String fields = String.join(", ", name == null ? others : prepend(field(name), others));
		return "{\"document\": {\"name\": \"" + Firestore.DOCUMENTS + "/" + collection + "/" + id
			+ "\", \"fields\": {" + fields + "}, \"updateTime\": \"" + TIME + "\"}, \"readTime\": \"t\"}";
	}

	private static final String SEASONS
		= "\"availableSeasons\": {\"arrayValue\": {\"values\": [{\"mapValue\": {\"fields\": {\"seasonNumber\": {\"integerValue\": \"1\"}}}}]}}";

	private static String series(String id, String name) {
		return result("contents", id, name, SEASONS);
	}

	private static String[] prepend(String first, String[] rest) {
		String[] all = new String[rest.length + 1];
		all[0] = first;
		System.arraycopy(rest, 0, all, 1, rest.length);
		return all;
	}

	private static JSONCollection response(String... results) {
		return JSON.read("[" + String.join(",", results) + "]");
	}

	// Answers by the cursor of the request, "" for the first page
	private static JojPlayLister lister(Kind kind, Map<String, JSONCollection> pages, List<JSONCollection> queries) {
		return new JojPlayLister(kind, (_, query) -> {
			queries.add(query);
			JSONCollection values = query.getCollection("startAt.values");
			String cursor = values == null ? "" : values.getString("0.referenceValue");
			JSONCollection page = pages.get(cursor);

			if(page == null) {
				throw new IllegalStateException("Unexpected cursor " + cursor);
			}

			return page;
		});
	}

	private static List<String> uris(List<Listed> listed) {
		return listed.stream().map((l) -> l.uri().toString()).toList();
	}

	@Test
	void listsTheSeriesFollowingThePagesWithTheUpdateTimeAsTheVersion() throws Exception {
		List<String> first = new ArrayList<>();

		for(int i = 0; i < 300; ++i) {
			first.add(series(String.format("s%03d", i), "Seriál " + i));
		}

		Map<String, JSONCollection> pages = new HashMap<>();
		pages.put("", response(first.toArray(String[]::new)));
		pages.put(Firestore.DOCUMENTS + "/contents/s299", response(series("s300", "Poslední")));
		List<JSONCollection> queries = new ArrayList<>();

		List<Listed> listed = lister(Kind.SERIES, pages, queries).list(SEED);

		assertEquals(301, listed.size());
		assertEquals("https://play.joj.sk/series/s000", listed.get(0).uri().toString());
		assertEquals("https://play.joj.sk/series/s300", listed.get(300).uri().toString());
		assertEquals(OffsetDateTime.parse(TIME), listed.get(0).changedAt());
		assertEquals(2, queries.size());
		assertEquals("contents", queries.get(0).getCollection("from").getString("0.collectionId"));
	}

	@Test
	void seriesQueryAsksForThePublishedSeriesOfTheOrganizationAndTheNameOnly() throws Exception {
		List<JSONCollection> queries = new ArrayList<>();
		lister(Kind.SERIES, Map.of("", response(series("a", "A"))), queries).list(SEED);

		JSONCollection filters = queries.get(0).getCollection("where.compositeFilter.filters");
		String described = filters.collections().stream()
			.map((f) -> f.getString("fieldFilter.field.fieldPath") + "="
				+ Optional.ofNullable(f.getString("fieldFilter.value.stringValue"))
					.orElseGet(() -> f.getString("fieldFilter.value.referenceValue")))
			.collect(Collectors.joining(","));

		assertEquals(
			"organizationRef=" + Firestore.ORGANIZATION + ",publishedStatus=PUBLISHED,type=SERIES", described
		);
		assertEquals(
			List.of("__name__", "name", "availableSeasons"),
			queries.get(0).getCollection("select.fields").collections().stream().map((f) -> f.getString("fieldPath")).toList()
		);
	}

	@Test
	void seriesNeedSeasons() throws Exception {
		JSONCollection page = response(
			series("real", "Seriál"),
			result("contents", "person", "Keith David"),
			result("contents", "noseasons", "Bez sezón", "\"availableSeasons\": {\"arrayValue\": {}}"),
			series("nameless", null)
		);

		List<Listed> listed = lister(Kind.SERIES, Map.of("", page), new ArrayList<>()).list(SEED);

		assertEquals(List.of("https://play.joj.sk/series/real"), uris(listed));
	}

	@Test
	void moviesAreFilmsOnlyWithAName() throws Exception {
		JSONCollection page = response(
			result("videos", "film", "Film", "\"contentType\": {\"stringValue\": \"FILM\"}"),
			result("videos", "untyped", "Bez typu"),
			result("videos", "episode", "Epizóda", "\"seasonNumber\": {\"integerValue\": \"1\"}"),
			result("videos", "episode2", "Epizóda 2", "\"episodeNumber\": {\"integerValue\": \"2\"}"),
			result("videos", "clip", "Klip", "\"contentType\": {\"stringValue\": \"VIDEO\"}"),
			result("videos", "series", "Seriál", "\"contentType\": {\"stringValue\": \"SERIES\"}"),
			result("videos", "nameless", null)
		);

		List<JSONCollection> queries = new ArrayList<>();
		List<Listed> listed = lister(Kind.MOVIES, Map.of("", page), queries).list(URI.create("https://play.joj.sk/videos"));

		assertEquals(List.of("https://play.joj.sk/videos/film", "https://play.joj.sk/videos/untyped"), uris(listed));
		assertEquals("videos", queries.get(0).getCollection("from").getString("0.collectionId"));
		assertEquals(
			List.of("__name__", "name", "seasonNumber", "episodeNumber", "contentType"),
			queries.get(0).getCollection("select.fields").collections().stream().map((f) -> f.getString("fieldPath")).toList()
		);
	}

	@Test
	void moviesQueryAsksForThePublishedAndEncodedMovies() throws Exception {
		List<JSONCollection> queries = new ArrayList<>();
		lister(Kind.MOVIES, Map.of("", response(result("videos", "a", "A"))), queries).list(SEED);

		JSONCollection tags = queries.get(0).getCollection("where.compositeFilter.filters").collections().get(0);

		assertEquals("tags", tags.getString("fieldFilter.field.fieldPath"));
		assertEquals("ARRAY_CONTAINS", tags.getString("fieldFilter.op"));
		assertEquals(Firestore.TAG_MOVIE, tags.getString("fieldFilter.value.referenceValue"));
		assertEquals(4, queries.get(0).getCollection("where.compositeFilter.filters").length());
	}

	@Test
	void noProgramsFailTheListing() {
		assertThrows(
			IllegalStateException.class,
			() -> lister(Kind.SERIES, Map.of("", response("{\"readTime\": \"t\"}")), new ArrayList<>()).list(SEED)
		);
		assertThrows(
			IllegalStateException.class,
			() -> lister(Kind.SERIES, Map.of("", response(series("a", null))), new ArrayList<>()).list(SEED)
		);
		// Only series without seasons, e.g. the records of people
		assertThrows(
			IllegalStateException.class,
			() -> lister(Kind.SERIES, Map.of("", response(result("contents", "p", "Jan Novák"))), new ArrayList<>()).list(SEED)
		);
	}

	@Test
	void programsOfTheKindsHaveTheirOwnPaths() {
		assertEquals(URI.create("https://play.joj.sk/series/x"), Kind.SERIES.program("x"));
		assertEquals(URI.create("https://play.joj.sk/videos/x"), Kind.MOVIES.program("x"));
	}
}
