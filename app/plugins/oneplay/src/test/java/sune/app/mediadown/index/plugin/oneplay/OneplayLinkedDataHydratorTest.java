package sune.app.mediadown.index.plugin.oneplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class OneplayLinkedDataHydratorTest {

	private static final String URL_MOVIE_AVAILABLE = "https://www.oneplay.cz/film/700-a-zase-ta-lucie";
	private static final String URL_MOVIE_UNAVAILABLE = "https://www.oneplay.cz/film/99299-star-trek-4-navrat-domu";
	private static final String URL_SERIES_VOD = "https://www.oneplay.cz/porad/15002-bomby-na-ledu";
	private static final String URL_SERIES_TV_ONLY = "https://www.oneplay.cz/porad/9949-smrt-v-raji";

	private static OneplayLinkedDataHydrator hydrator() throws Exception {
		return new OneplayLinkedDataHydrator(TestSupport.common(), TestSupport.normalizer());
	}

	private static String nfc(String text) {
		return TestSupport.nfc(text);
	}

	private static String nfkd(String text) {
		return TestSupport.nfkd(text);
	}

	private static Document page(String name) throws IOException {
		try(InputStream stream = OneplayLinkedDataHydratorTest.class.getResourceAsStream(name + ".html")) {
			assertNotNull(stream, "Missing fixture " + name);
			return Jsoup.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static <T extends Program> T program(T program, String url) {
		program.source("oneplay");
		program.uri(URI.create(url));
		return program;
	}

	// As hydrate(), without the request
	private static <T extends Program> T hydrate(OneplayLinkedDataHydrator hydrator, T program, Document page)
			throws Exception {
		program.sourceData(hydrator.source(program, page));
		hydrator.map(program, JSON.read(program.sourceData().json()));
		return program;
	}

	private static List<String> keys(List<Person> people) {
		return people.stream().map(Person::key).toList();
	}

	private static List<String> genres(Program program) {
		return program.genres().stream().map((g) -> nfc(g.title())).toList();
	}

	private static List<String> countries(Program program) {
		return program.countries().stream().map(Country::code).toList();
	}

	@Test
	void mapsAvailableMovie() throws Exception {
		Movie movie = hydrate(hydrator(), program(new Movie(), URL_MOVIE_AVAILABLE), page("a-zase-ta-lucie"));

		assertEquals(OneplayLinkedDataHydrator.FORMAT, movie.sourceData().format());
		assertEquals(nfkd("...a zase ta Lucie!"), movie.title());
		assertNotNull(movie.description());
		assertEquals(
			URI.create("https://eboxcz-ott-images.ssl.cdn.cra.cz/r1200x/83135a7c-5917-4ccd-879b-2e4bae25050a"),
			movie.image()
		);
		assertEquals(1983, movie.year());
		assertNull(movie.ageRating());
		assertEquals(Duration.ofMinutes(83), movie.duration());
		assertEquals(List.of("Rodinný", "Komediální", "Fantasy", "České filmy", "Z Evropy"), genres(movie));
		assertEquals(List.of(Country.CODE_UNKNOWN, "DE"), countries(movie)); // Československo is not in the stub
		assertEquals(List.of("id:2503"), keys(movie.directors()));
		assertEquals(
			List.of("id:2504", "id:2410", "id:30", "id:2506", "id:2507", "id:2453", "id:30796"),
			keys(movie.actors())
		);

		JSONCollection extra = movie.extra();
		assertEquals("700", extra.getCollection("ids").getString("id"));
		assertEquals("movie.700", extra.getCollection("ids").getString("contentId"));
		assertEquals(64, extra.getInt("rating"));
		assertEquals("Čeština", nfc(extra.getCollection("audioLanguages").getString(0)));
		assertEquals("https://www.csfd.cz/film/7387", extra.getCollection("links").getString("csfd"));
		assertEquals("Movie", extra.getString("category"));
		assertNotNull(extra.getCollection("images").getString("background"));
		assertNotNull(extra.getCollection("images").getString("logo"));
		assertFalse(extra.has("yearRange"));
		assertFalse(extra.has("originalTitle"));
		assertEquals(ProgramAvailability.VOD, movie.availability());
		assertEquals("user.registration.start", extra.getCollection("distribution").getCollection("mainAction").getString("call"));
		assertFalse(extra.getCollection("distribution").has("tileTypes"));
		assertFalse(extra.has("availability"));
	}

	@Test
	void mapsUnavailableMovie() throws Exception {
		Movie movie = hydrate(hydrator(), program(new Movie(), URL_MOVIE_UNAVAILABLE), page("star-trek-4-navrat-domu"));

		assertEquals(nfkd("Star Trek 4: Návrat domů"), movie.title());
		assertEquals(1986, movie.year());
		assertEquals(12, movie.ageRating());
		assertNull(movie.duration());
		assertEquals(List.of("Akční", "Dobrodružný", "Sci-fi"), genres(movie));
		assertEquals(List.of("US"), countries(movie));
		assertEquals(List.of("id:120510"), keys(movie.directors()));
		assertEquals(
			List.of("id:2844", "id:112923", "id:127355", "id:5280", "id:8135", "id:127356"),
			keys(movie.actors())
		);
		assertEquals(73, movie.extra().getInt("rating"));
		assertFalse(movie.extra().has("links"));
		assertEquals(ProgramAvailability.UNAVAILABLE, movie.availability());
		assertFalse(movie.extra().getCollection("distribution").getCollection("mainAction").has("call"));
	}

	@Test
	void mapsSeriesWithEpisodes() throws Exception {
		TVSeries series = hydrate(hydrator(), program(new TVSeries(), URL_SERIES_VOD), page("bomby-na-ledu"));

		assertEquals(nfkd("Bomby na ledu"), series.title());
		assertEquals(2025, series.year());
		assertEquals(2, series.numberOfSeasons());
		assertEquals(List.of("Sport", "Hokej"), genres(series));
		assertEquals(List.of("CZ"), countries(series));
		assertTrue(series.actors().isEmpty());
		assertTrue(series.directors().isEmpty());
		assertEquals("show.15002", series.extra().getCollection("ids").getString("contentId"));
		assertEquals("Show", series.extra().getString("category"));
		assertEquals(ProgramAvailability.VOD, series.availability());
		assertEquals("episode", series.extra().getCollection("distribution").getCollection("tileTypes").getString(0));
	}

	@Test
	void mapsSeriesWithoutEpisodesOrBroadcasts() throws Exception {
		OneplayLinkedDataHydrator hydrator = hydrator();
		TVSeries series = hydrate(hydrator, program(new TVSeries(), URL_SERIES_VOD), page("bomby-na-ledu"));
		JSONCollection data = JSON.read(series.sourceData().json());
		data.getCollection("page").remove("tileTypes");

		hydrator.map(series, data);

		assertEquals(ProgramAvailability.UNAVAILABLE, series.availability());
		assertNotNull(series.extra().getCollection("distribution").getCollection("mainAction"));
		assertFalse(series.extra().getCollection("distribution").has("tileTypes"));
	}

	@Test
	void mapsSeriesWithBroadcastsOnly() throws Exception {
		TVSeries series = hydrate(hydrator(), program(new TVSeries(), URL_SERIES_TV_ONLY), page("smrt-v-raji"));

		assertEquals(nfkd("Smrt v ráji"), series.title());
		assertEquals(2016, series.year());
		assertNull(series.numberOfSeasons());
		assertNull(series.startDate());
		assertEquals(List.of("Krimi", "Drama", "Z Evropy"), genres(series));
		assertEquals(List.of("GB", "FR"), countries(series));
		assertEquals(14, series.directors().size());
		assertEquals(List.of("id:31770", "id:149999"), keys(series.directors()).subList(0, 2));
		// Same name, distinct identifiers
		assertEquals(13, series.actors().size());
		assertEquals("id:31764", keys(series.actors()).get(0));

		JSONCollection extra = series.extra();
		assertEquals("Death in Paradise", extra.getString("originalTitle"));
		assertEquals(74, extra.getInt("rating"));
		assertEquals(2016, extra.getCollection("yearRange").getInt("from"));
		assertEquals(2019, extra.getCollection("yearRange").getInt("to"));
		assertEquals("https://www.csfd.cz/film/307987", extra.getCollection("links").getString("csfd"));
		assertEquals("Series", extra.getString("category"));
		assertEquals(ProgramAvailability.EPG, series.availability());
		assertEquals("epgitem", extra.getCollection("distribution").getCollection("tileTypes").getString(0));
	}

	@Test
	void sourceDataHaveNoVolatileParts() throws Exception {
		TVSeries series = hydrate(hydrator(), program(new TVSeries(), URL_SERIES_TV_ONLY), page("smrt-v-raji"));
		JSONCollection data = JSON.read(series.sourceData().json());
		JSONCollection page = data.getCollection("page");
		JSONCollection header = page.getCollection("header");

		assertNotNull(data.getCollection("jsonld"));
		assertEquals("9949", page.getString("id"));
		assertEquals("show", page.getString("contentType"));
		assertFalse(header.has("subTitle"));
		assertFalse(header.has("additionalLabels"));
		assertFalse(header.has("cwElement"));
		assertFalse(header.has("refs"));
		assertFalse(header.has("id"));
		assertEquals("user.registration.start", header.getCollection("mainAction").getString("call"));
		assertFalse(header.getCollection("mainAction").has("action"));
		assertEquals("epgitem", page.getCollection("tileTypes").getString(0));
		assertEquals(1, page.getCollection("tileTypes").length());
	}

	@Test
	void remappingGivesTheSameProgram() throws Exception {
		OneplayLinkedDataHydrator hydrator = hydrator();
		Movie movie = hydrate(hydrator, program(new Movie(), URL_MOVIE_AVAILABLE), page("a-zase-ta-lucie"));
		String extra = movie.extra().toString(true);
		List<String> actors = keys(movie.actors());

		hydrator.map(movie, JSON.read(movie.sourceData().json()));

		assertEquals(extra, movie.extra().toString(true));
		assertEquals(ProgramAvailability.VOD, movie.availability());
		assertEquals(actors, keys(movie.actors()));
		assertEquals(Duration.ofMinutes(83), movie.duration());
	}

	@Test
	void mapsPageWithoutNuxtData() throws Exception {
		Document page = page("star-trek-4-navrat-domu");
		page.select("script:not([type])").remove();
		Movie movie = hydrate(hydrator(), program(new Movie(), URL_MOVIE_UNAVAILABLE), page);

		assertFalse(JSON.read(movie.sourceData().json()).has("page"));
		assertEquals(nfkd("Star Trek 4: Návrat domů"), movie.title());
		assertEquals(List.of("US"), countries(movie));
		assertNull(movie.year());
		assertNull(movie.availability());
		assertFalse(movie.extra().has("distribution"));
		// JSON-LD people, without identifiers
		assertEquals("name:leonard nimoy", movie.directors().get(0).key());
	}

	@Test
	void mapsPlainLinkedData() throws Exception {
		Movie movie = program(new Movie(), URL_MOVIE_UNAVAILABLE);
		hydrator().map(movie, JSON.read("{\"@type\":\"Movie\",\"name\":\"Film\",\"countryOfOrigin\":\"USA\"}"));

		assertEquals("Film", movie.title());
		assertEquals(List.of("US"), countries(movie));
	}

	@Test
	void parsesDurations() {
		assertEquals(Duration.ofMinutes(83), OneplayLinkedDataHydrator.parseDuration("1h 23m"));
		assertEquals(Duration.ofMinutes(45), OneplayLinkedDataHydrator.parseDuration("45m"));
		assertEquals(Duration.ofMinutes(45), OneplayLinkedDataHydrator.parseDuration("45 min"));
		assertEquals(Duration.ofHours(2), OneplayLinkedDataHydrator.parseDuration("2h"));
		assertNull(OneplayLinkedDataHydrator.parseDuration(""));
		assertNull(OneplayLinkedDataHydrator.parseDuration("0m"));
		assertNull(OneplayLinkedDataHydrator.parseDuration("long"));
		assertNull(OneplayLinkedDataHydrator.parseDuration(null));
	}
}
