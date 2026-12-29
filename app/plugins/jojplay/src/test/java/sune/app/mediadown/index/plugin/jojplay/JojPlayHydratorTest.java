package sune.app.mediadown.index.plugin.jojplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class JojPlayHydratorTest {

	private static final String FILM = "5zZllZAzV99bB40ZqwK2";
	private static final String SERIES = "00Bvoh8Mku9QzSrKwbKb";

	private static JSONCollection film;
	private static JSONCollection series;
	private static JSONCollection filmTags;

	@BeforeAll
	static void setUp() throws Exception {
		film = resource("film");
		series = resource("series");
		filmTags = resource("film-tags");
	}

	private static JSONCollection resource(String name) throws IOException {
		try(InputStream stream = JojPlayHydratorTest.class.getResourceAsStream(name + ".json")) {
			assertNotNull(stream, "Missing fixture " + name);
			return JSON.read(new String(stream.readAllBytes(), Shared.CHARSET));
		}
	}

	// The tags of the film, as the query by the type of a tag answers
	private static JojPlayTags tags() {
		return new JojPlayTags((_, query) -> {
			++tagQueries;
			String type = Firestore.id(query.getString("where.fieldFilter.value.referenceValue"));
			List<String> matching = new ArrayList<>();

			for(JSONCollection tag : filmTags.collections()) {
				if(type.equals(Firestore.id(tag.getString("fields.tagTypeRef.referenceValue")))) {
					matching.add("{\"document\": " + tag + "}");
				}
			}

			return JSON.read("[" + String.join(",", matching) + "]");
		});
	}

	private static List<String> asked;
	private static int tagQueries;

	@TempDir
	Path archiveDir;

	@AfterEach
	void stopRecording() {
		Archive.configure(archiveDir, false);
	}

	private static JojPlayHydrator hydrator() throws Exception {
		asked = new ArrayList<>();
		tagQueries = 0;
		return new JojPlayHydrator(TestSupport.common(), TestSupport.normalizer(), (path) -> {
			asked.add(path);
			return path.startsWith("videos/") ? film : series;
		}, tags());
	}

	private static <T extends Program> T program(T program, String path) {
		program.uri(URI.create("https://play.joj.sk/" + path));
		return program;
	}

	@Test
	void mapsAFilm() throws Exception {
		Movie movie = hydrator().hydrate(program(new Movie(), "videos/" + FILM));

		assertEquals(List.of("videos/" + FILM), asked);
		assertEquals(TestSupport.nfkd("Skutočná Atlantída"), movie.title());
		assertTrue(movie.description().startsWith(TestSupport.nfkd("Boli prvou európskou civilizáciou")));
		assertEquals(Integer.valueOf(2006), movie.year());
		assertEquals(Integer.valueOf(7), movie.ageRating());
		assertEquals(Duration.ofMillis(3123000), movie.duration());
		assertEquals(ProgramAvailability.VOD, movie.availability());
		assertEquals(
			URI.create("https://assets.tivio.studio/videos/" + FILM + "/cover?scale=@1&v=271ed8c337"), movie.image()
		);
		assertEquals(
			List.of("Dokumentárny film", "Dokumentární", "Dokumentárne").stream().map(TestSupport::nfkd).toList(),
			movie.genres().stream().map(Genre::title).map(TestSupport::nfkd).toList()
		);
		assertTrue(movie.countries().isEmpty());
		assertEquals(FILM, movie.extra().getString("ids.id"));
		assertEquals("FILM", movie.extra().getString("contentType"));
		assertEquals("7+", movie.extra().getString("pgRating"));
		assertEquals(
			"https://assets.tivio.studio/videos/" + FILM + "/portrait?scale=@1&v=271ed8c337",
			movie.extra().getString("images.portrait")
		);
	}

	@Test
	void mapsASeries() throws Exception {
		TVSeries tvSeries = hydrator().hydrate(program(new TVSeries(), "series/" + SERIES));

		assertEquals(List.of("contents/" + SERIES), asked);
		assertEquals(TestSupport.nfkd("História Červenej armády"), tvSeries.title());
		assertTrue(tvSeries.description().startsWith(TestSupport.nfkd("Dvojdielny dokumentárny seriál")));
		assertEquals(Integer.valueOf(1), tvSeries.numberOfSeasons());
		assertEquals(ProgramAvailability.VOD, tvSeries.availability());
		assertNull(tvSeries.year());
		assertNull(tvSeries.ageRating());
		assertTrue(tvSeries.genres().isEmpty());
		assertEquals(
			URI.create("https://assets.tivio.studio/contents/" + SERIES + "/tag_landscape_cover?scale=@1&v=tag-c665d50268"),
			tvSeries.image()
		);
		assertEquals(SERIES, tvSeries.extra().getString("ids.id"));
		assertEquals("BSGdOiaEZULjbev6t61r", tvSeries.extra().getString("ids.tagId"));
		assertEquals("2026-09-18T09:21:19.766Z", tvSeries.extra().getString("created"));
	}

	@Test
	void sourceDataHasTheReducedFirestoreDocumentAndTheResolvedTags() throws Exception {
		Movie movie = hydrator().hydrate(program(new Movie(), "videos/" + FILM));
		JSONCollection data = JSON.read(movie.sourceData().json());

		assertEquals(JojPlayHydrator.FORMAT, movie.sourceData().format());
		assertEquals("jojplay/1", movie.sourceData().format());
		assertEquals(2006L, data.getObject("firestore.year").longValue());
		assertEquals("FILM", data.getString("firestore.contentType"));
		// Volatile or unused fields are dropped
		for(String dropped : List.of("sources", "profiles", "markers", "monetizations", "organizationRef", "linkedVideos")) {
			assertNull(data.getCollection("firestore." + dropped), dropped);
		}
		// Only the tags of the mapped types are resolved, e.g. not the age rating or the settings
		assertEquals(3, data.getCollection("tags").length());
		assertEquals("genre", data.getString("tags.0.type"));
		assertEquals("Dokumentárny film", data.getString("tags.0.name"));
		assertEquals("4haYQEXF5hfk49SJzrGR", data.getString("tags.0.id"));
	}

	@Test
	void remappingTheSourceDataGivesTheSameProgram() throws Exception {
		JojPlayHydrator hydrator = hydrator();
		Movie movie = hydrator.hydrate(program(new Movie(), "videos/" + FILM));
		String title = movie.title();
		movie.title("Stale");
		movie.extra().set("contentType", "stale");
		movie.extra().set("rating", 5);

		hydrator.map(movie, JSON.read(movie.sourceData().json()));

		assertEquals(title, movie.title());
		assertEquals("FILM", movie.extra().getString("contentType"));
		assertNull(movie.extra().getObject("rating"));
		assertEquals(3, movie.genres().size());
	}

	@Test
	void ageRatingIsTheNumberOfThePgRating() throws Exception {
		JojPlayHydrator hydrator = hydrator();
		Movie movie = program(new Movie(), "videos/x");

		for(String[] rating : new String[][] { { "12+", "12" }, { "18", "18" }, { "bez věkového omezení", null }, { "LG", null } }) {
			hydrator.map(movie, JSON.read("{\"firestore\": {\"name\": {\"sk\": \"X\"}, \"pgRating\": \"" + rating[0] + "\"}}"));
			assertEquals(rating[1] == null ? null : Integer.valueOf(rating[1]), movie.ageRating(), rating[0]);
		}
	}

	@Test
	void filmWithoutImageAssetUsesItsCoverAndSeriesWithoutSeasonsIsNotAvailable() throws Exception {
		JojPlayHydrator hydrator = hydrator();
		Movie movie = program(new Movie(), "videos/x");
		hydrator.map(movie, JSON.read("{\"firestore\": {\"name\": {\"sk\": \"X\"}, \"cover\": \"https://c/x.jpg\"}}"));
		TVSeries tvSeries = program(new TVSeries(), "series/y");
		hydrator.map(tvSeries, JSON.read("{\"firestore\": {\"name\": {\"sk\": \"Y\"}, \"availableSeasons\": []}}"));

		assertEquals(URI.create("https://c/x.jpg"), movie.image());
		assertNull(tvSeries.availability());
		assertNull(tvSeries.numberOfSeasons());
		assertNull(tvSeries.image());
	}

	@Test
	void theTagIsTheOriginalOfTheReferenceNotTheSlug() throws Exception {
		TVSeries series = program(new TVSeries(), "series/y");
		hydrator().map(series, JSON.read("""
			{"firestore": {"originalTagId": "slug", "originalSeriesTagRef": "organizations/o/tags/abc"}}
			"""));

		assertEquals("abc", series.extra().getString("ids.tagId"));
	}

	@Test
	void seriesImageFallsBackToTheSeriesCoverThenThePortrait() throws Exception {
		JojPlayHydrator hydrator = hydrator();
		TVSeries small = program(new TVSeries(), "series/a");
		hydrator.map(small, JSON.read("""
			{"firestore": {"name": {"sk": "A"}, "assets": {"series_cover": {"@1": {"background": "https://c/small.jpg"}}}}}
			"""));
		TVSeries portrait = program(new TVSeries(), "series/b");
		hydrator.map(portrait, JSON.read("""
			{"firestore": {"name": {"sk": "B"}, "assets": {"tag_portrait_cover": {"@1": {"background": "https://c/p.jpg"}}}}}
			"""));

		assertEquals(URI.create("https://c/small.jpg"), small.image());
		assertEquals("https://c/small.jpg", small.extra().getString("images.cover"));
		assertEquals(URI.create("https://c/p.jpg"), portrait.image());
	}

	@Test
	void pathIsTheCollectionAndTheIdOfTheProgram() {
		assertEquals("videos/abc", JojPlayHydrator.path(program(new Movie(), "videos/abc")));
		assertEquals("contents/abc", JojPlayHydrator.path(program(new TVSeries(), "series/abc")));
	}

	@Test
	void recordedTagsReplayWithoutTheDictionary() throws Exception {
		Archive.configure(archiveDir, true);
		URI key = URI.create("https://play.joj.sk/videos/" + FILM);
		Movie recorded;

		try(Archive.Scope _ = Archive.record(key)) {
			recorded = hydrator().hydrate(program(new Movie(), "videos/" + FILM));
			Archive.markSucceeded();
		}

		Archive.awaitWrites();
		assertTrue(tagQueries > 0);

		try(Archive.Scope scope = Archive.replay(key)) {
			assertNotNull(scope);
			assertTrue(scope.names().contains("jojplay/tags.json"));

			Movie replayed = hydrator().hydrate(program(new Movie(), "videos/" + FILM));

			assertEquals(0, tagQueries);
			assertEquals(recorded.sourceData().json(), replayed.sourceData().json());
		}
	}

	@Test
	void snapshotWithoutTagsUsesTheDictionary() throws Exception {
		Archive.configure(archiveDir, true);
		URI key = URI.create("https://play.joj.sk/videos/" + FILM);

		try(Archive.Scope scope = Archive.record(key)) {
			scope.put("other", new byte[] { 1 });
			Archive.markSucceeded();
		}

		Archive.awaitWrites();

		try(Archive.Scope _ = Archive.replay(key)) {
			Movie replayed = hydrator().hydrate(program(new Movie(), "videos/" + FILM));

			assertTrue(tagQueries > 0);
			assertEquals(3, JSON.read(replayed.sourceData().json()).getCollection("tags").length());
		}
	}
}
