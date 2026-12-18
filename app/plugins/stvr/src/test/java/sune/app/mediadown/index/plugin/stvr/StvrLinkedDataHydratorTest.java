package sune.app.mediadown.index.plugin.stvr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class StvrLinkedDataHydratorTest {

	private static final String BASE = "https://www.stvr.sk/televizia/archiv/";

	private static StvrLinkedDataHydrator hydrator;

	// The episodes the show lists, newest first
	private static List<String[]> listed = List.of();

	@BeforeAll
	static void setUp() throws Exception {
		hydrator = new StvrLinkedDataHydrator(
			TestSupport.common(), TestSupport.normalizer(), StvrEpisodeLister.of((_) -> listing())
		);
	}

	@BeforeEach
	void reset() {
		listed = List.of();
	}

	private static JSONCollection listing() {
		StringBuilder json = new StringBuilder("{\"paging\":{\"results\":\"" + listed.size() + "\"},\"program\":[");

		for(int i = 0; i < listed.size(); ++i) {
			json.append(i > 0 ? "," : "").append(
				"{\"ID\":" + listed.get(i)[0] + ",\"name\":\"" + listed.get(i)[1] + "\",\"air\":\"" + listed.get(i)[2] + "\"}"
			);
		}

		return JSON.read(json.append("]}").toString());
	}

	private static Document page(String name) throws IOException {
		try(InputStream stream = StvrLinkedDataHydratorTest.class.getResourceAsStream(name + ".html")) {
			assertNotNull(stream, "Missing fixture " + name);
			return Jsoup.parse(new String(stream.readAllBytes(), Shared.CHARSET));
		}
	}

	// As hydrate(), without the request
	private static TVSeries hydrate(String id, String fixture) throws Exception {
		TVSeries series = new TVSeries();
		series.uri(URI.create(BASE + id));
		series.sourceData(hydrator.source(series, page(fixture)));
		hydrator.map(series, JSON.read(series.sourceData().json()));
		return series;
	}

	@Test
	void mapsTheSeriesOfTheGraph() throws Exception {
		TVSeries series = hydrate("21305", "nezabudni-na-mna");

		assertEquals(TestSupport.nfkd("Nezabudni na mňa"), series.title());
		assertEquals(TestSupport.nfkd("Dokumentárny film."), series.description());
		assertEquals(URI.create("https://www.stvr.sk/media/a501/image/file/2/0996/nezabudni-na-mna.png"), series.image());
		assertEquals(StvrLinkedDataHydrator.FORMAT, series.sourceData().format());
		assertEquals("21305", series.extra().getString("ids.id"));
		assertNull(series.availability());
	}

	@Test
	void mapsAnotherSeries() throws Exception {
		TVSeries series = hydrate("10870", "fetise-televizie");

		assertEquals(TestSupport.nfkd("Fetiše televízie"), series.title());
		assertEquals(TestSupport.nfkd("Dokumentárny cyklus o fenoménoch Slovenskej televízie."), series.description());
		assertEquals("10870", series.extra().getString("ids.id"));
	}

	@Test
	void sourceDataKeepsTheResolvedImageAndNoReference() throws Exception {
		TVSeries series = hydrate("21305", "nezabudni-na-mna");

		assertEquals(
			"https://www.stvr.sk/media/a501/image/file/2/0996/nezabudni-na-mna.png",
			JSON.read(series.sourceData().json()).getString("jsonld.image")
		);
	}

	@Test
	void remappingReplacesTheOwnedExtras() throws Exception {
		TVSeries series = hydrate("21305", "nezabudni-na-mna");
		series.extra().set("ids", "stale");

		hydrator.map(series, JSON.read(series.sourceData().json()));

		assertEquals("21305", series.extra().getString("ids.id"));
	}

	@Test
	void pageWithoutSeriesFails() {
		TVSeries series = new TVSeries();
		series.uri(URI.create(BASE + "1"));

		assertThrows(
			MissingLinkedDataException.class,
			() -> hydrator.source(series, Jsoup.parse("<html><head></head><body>Moved</body></html>"))
		);
	}

	// As hydrate(), without the request
	private static Program program(String id, String fixture) throws Exception {
		TVSeries probe = new TVSeries();
		probe.uri(URI.create(BASE + id));
		return hydrator.program(probe.uri(), hydrator.source(probe, page(fixture)));
	}

	private static List<String> genres(Program program) {
		return program.genres().stream().map(Genre::title).toList();
	}

	@Test
	void aPageInTheMoviesGenreIsAMovie() throws Exception {
		Movie movie = assertInstanceOf(Movie.class, program("24347", "pernikove-srdce"));

		assertEquals(TestSupport.nfkd("Perníkové srdce"), movie.title());
		assertEquals(Duration.parse("PT1H48M30S"), movie.duration());
		assertEquals("2026-12-17T00:00Z", movie.datePublished().toString());
		assertEquals(List.of("Rodinný"), genres(movie));
		assertEquals("24347", movie.extra().getString("ids.id"));
		assertEquals(StvrLinkedDataHydrator.FORMAT, movie.sourceData().format());
	}

	@Test
	void aPageInAnotherGenreIsASeries() throws Exception {
		TVSeries series = assertInstanceOf(TVSeries.class, program("23856", "cestou-necestou"));

		assertEquals(TestSupport.nfkd("Cestou necestou"), series.title());
		assertEquals(List.of("Publicistika", "Cestovanie"), genres(series));
	}

	@Test
	void aPageWithoutGenresIsASeriesWithoutThem() throws Exception {
		TVSeries series = assertInstanceOf(TVSeries.class, program("10870", "fetise-televizie"));

		assertTrue(series.genres().isEmpty());
	}

	@Test
	void theMoviesGenreAloneMakesAMovieWithoutGenres() {
		SourceData source = new SourceData(
			StvrLinkedDataHydrator.FORMAT,
			"{\"jsonld\":{\"@type\":\"TVSeries\",\"name\":\"F\"},\"genres\":[{\"path\":\"/televizia/archiv/filmy\",\"name\":\"Filmy\"}]}"
		);

		Movie movie = assertInstanceOf(Movie.class, hydrator.program(URI.create(BASE + "1"), source));

		assertTrue(movie.genres().isEmpty());
		assertNull(movie.duration());
	}

	@Test
	void sourceDataWithoutGenresIsASeries() {
		SourceData source = new SourceData(StvrLinkedDataHydrator.FORMAT, "{\"jsonld\":{\"@type\":\"TVSeries\",\"name\":\"F\"}}");

		TVSeries series = assertInstanceOf(TVSeries.class, hydrator.program(URI.create(BASE + "1"), source));

		assertEquals("F", series.title());
		assertTrue(series.genres().isEmpty());
	}

	@Test
	void aMovieInOnePartHasNoParts() throws Exception {
		listed = List.<String[]>of(new String[] { "635483", "Perníkové srdce", "2026-12-17 19:30:00" });

		Movie movie = assertInstanceOf(Movie.class, program("24347", "pernikove-srdce"));

		assertNull(movie.extra().getCollection("parts"));
		assertTrue(JSON.read(movie.sourceData().json()).getCollection("parts").isEmpty());
	}

	@Test
	void aMovieInMorePartsListsThemOldestFirst() throws Exception {
		listed = List.<String[]>of(
			new String[] { "3", "Časť 2", "2026-12-18 20:00:00" },
			new String[] { "2", "Časť 1", "2026-12-17 20:00:00" }
		);

		Movie movie = assertInstanceOf(Movie.class, program("24347", "pernikove-srdce"));
		JSONCollection parts = movie.extra().getCollection("parts");

		assertEquals(2, parts.length());
		assertEquals("Časť 1", parts.getCollection(0).getString("title"));
		assertEquals(BASE + "24347/2", parts.getCollection(0).getString("url"));
		assertEquals("2026-12-17T20:00+01:00", parts.getCollection(0).getString("datePublished"));
		assertEquals(BASE + "24347/3", parts.getCollection(1).getString("url"));
	}

	@Test
	void aSeriesIsNotListedForParts() throws Exception {
		listed = List.<String[]>of(new String[] { "1", "A", "2026-12-17 20:00:00" }, new String[] { "2", "B", "2026-12-18 20:00:00" });

		TVSeries series = assertInstanceOf(TVSeries.class, program("23856", "cestou-necestou"));

		assertNull(series.extra().getCollection("parts"));
	}

	@Test
	void remappingDropsStaleParts() throws Exception {
		listed = List.<String[]>of(new String[] { "3", "B", "2026-12-18 20:00:00" }, new String[] { "2", "A", "2026-12-17 20:00:00" });
		Movie movie = assertInstanceOf(Movie.class, program("24347", "pernikove-srdce"));
		SourceData single = new SourceData(
			StvrLinkedDataHydrator.FORMAT,
			"{\"jsonld\":{\"@type\":\"TVSeries\",\"name\":\"F\"},\"genres\":[{\"path\":\"/televizia/archiv/filmy\",\"name\":\"Filmy\"}],\"parts\":[]}"
		);

		hydrator.map(movie, JSON.read(single.json()));

		assertNull(movie.extra().getCollection("parts"));
	}
}
