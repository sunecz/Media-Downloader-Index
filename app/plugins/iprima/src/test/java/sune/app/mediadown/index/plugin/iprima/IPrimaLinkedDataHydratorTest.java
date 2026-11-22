package sune.app.mediadown.index.plugin.iprima;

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
import java.util.Locale;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class IPrimaLinkedDataHydratorTest {

	private static final String URL_MOVIE_PUBLISHED = "https://www.iprima.cz/filmy/laska-hory-prenasi";
	private static final String URL_MOVIE_INACTIVE = "https://www.iprima.cz/filmy/tata-je-doma";
	private static final String URL_SERIES = "https://www.iprima.cz/serialy/kubik-a-sroubik";

	private static Normalizer normalizer() throws Exception {
		var constructor = Class.forName("sune.app.mediadown.index.normalization.DefaultNormalizer")
			.getDeclaredConstructor();
		constructor.setAccessible(true);
		return (Normalizer) constructor.newInstance();
	}

	private static IPrimaLinkedDataHydrator hydrator() throws Exception {
		Common common = new Common() {

			@Override
			public Country getCountryByName(String name) {
				return switch(name.toLowerCase(Locale.ROOT)) {
					case "usa" -> new Country("US", "Spojené státy");
					case "čr" -> new Country("CZ", "Česko");
					default -> new Country(Country.CODE_UNKNOWN, "Neznámá");
				};
			}

			@Override
			public Country getCountryByCode(String code) {
				return new Country(code, code);
			}

			@Override
			public Person getPerson(String identifier, String name) {
				return new Person(Person.keyOf(identifier, name), name);
			}

			@Override
			public Genre getGenre(String name) {
				return new Genre(Genre.slugOf(name), name);
			}
		};
		return new IPrimaLinkedDataHydrator(common, normalizer());
	}

	private static Document page(String name) throws IOException {
		try(InputStream stream = IPrimaLinkedDataHydratorTest.class.getResourceAsStream(name + ".html")) {
			assertNotNull(stream, "Missing fixture " + name);
			return Jsoup.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static <T extends Program> T program(T program, String url) {
		program.source("iprima");
		program.uri(URI.create(url));
		return program;
	}

	// As hydrate(), without the request
	private static <T extends Program> T hydrate(IPrimaLinkedDataHydrator hydrator, T program, Document page)
			throws Exception {
		program.sourceData(hydrator.source(program, page));
		hydrator.map(program, JSON.read(program.sourceData().json()));
		return program;
	}

	private static String nfkd(String text) {
		return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD);
	}
	
	private static List<String> keys(List<Person> people) {
		return people.stream().map(Person::key).toList();
	}

	@Test
	void mapsPublishedMovie() throws Exception {
		Movie movie = hydrate(hydrator(), program(new Movie(), URL_MOVIE_PUBLISHED), page("laska-hory-prenasi"));

		assertEquals(nfkd("Láska hory přenáší"), movie.title());
		assertEquals(2022, movie.year());
		assertEquals(12, movie.ageRating());
		assertEquals(Duration.ofSeconds(5128), movie.duration()); // Not the JSON-LD's PT1H25M
		assertEquals(
			List.of(
				"id:efb1a17f-ace3-4281-b9a8-cb192016e05d", "id:d9c82d4d-0c48-4336-8de3-b3c10f27e41e",
				"id:c8391152-a0dd-43a6-a914-f0060ef59534", "id:5b5ad9e6-503d-4478-b2e5-d6225f363c50",
				"id:b6c622ac-2c0a-4298-b8da-ef4ae5e9442d"
			),
			keys(movie.actors())
		);
		assertEquals(List.of("id:1e11b7de-9a11-4fcc-afe7-1e2535d3b5fa"), keys(movie.directors()));

		JSONCollection extra = movie.extra();
		assertEquals(
			"{\"id\":\"4b63c4f7-aa78-4bd0-b2c0-11eb72f1a57d\",\"playId\":\"p1095762\",\"drupalId\":\"8101657\"}",
			extra.getCollection("ids").toString(true)
		);
		assertEquals(
			"{\"state\":\"published\",\"tiers\":{\"unregistered\":null,\"free\":null,"
				+ "\"light\":\"HVOD\",\"premium\":\"SVOD\"},\"geoLock\":\"eu\"}",
			extra.getCollection("distribution").toString(true)
		);
		assertEquals(ProgramAvailability.VOD, movie.availability());
		assertFalse(extra.has("availability"));
		assertEquals("https://www.csfd.cz/film/996579", extra.getCollection("links").getString("csfd"));
		assertEquals(List.of("poster", "square", "logo"), names(extra.getCollection("images")));
	}

	@Test
	void mapsInactiveMovie() throws Exception {
		Movie movie = hydrate(hydrator(), program(new Movie(), URL_MOVIE_INACTIVE), page("tata-je-doma"));

		assertEquals(2015, movie.year());
		assertEquals(12, movie.ageRating());
		assertEquals(Duration.ofSeconds(5522), movie.duration());
		assertEquals(
			List.of(
				"id:569d22ce-6f57-48a5-a2a7-1c7e701b2bc1", "id:d719f43f-00c3-4873-be07-c4c6a5f5ed72",
				"id:bdf5876a-20c5-4691-9858-807ec1e0f3eb"
			),
			keys(movie.actors())
		);
		assertEquals(List.of("id:465e7b42-0d14-4d98-b768-594a53d73076"), keys(movie.directors()));
		assertEquals(
			"{\"state\":\"inactive\",\"tiers\":{\"unregistered\":null,\"free\":null,\"light\":null,\"premium\":null}}",
			movie.extra().getCollection("distribution").toString(true)
		);
		assertEquals(ProgramAvailability.UNAVAILABLE, movie.availability());
		// No logo in the Nuxt data
		assertEquals(List.of("poster", "square"), names(movie.extra().getCollection("images")));
	}

	@Test
	void mapsSeries() throws Exception {
		TVSeries series = hydrate(hydrator(), program(new TVSeries(), URL_SERIES), page("kubik-a-sroubik"));

		assertEquals(nfkd("Kubík a Šroubík"), series.title());
		assertEquals(2016, series.year());
		assertEquals(7, series.ageRating());
		assertEquals(1, series.numberOfSeasons());
		assertEquals(13, series.numberOfEpisodes());
		assertTrue(series.actors().isEmpty());

		JSONCollection extra = series.extra();
		assertEquals(
			List.of("ids", "distribution", "links", "images", "airStatus", "productionType", "durationRange"),
			names(extra)
		);
		assertEquals("off-air", extra.getString("airStatus"));
		assertEquals("other", extra.getString("productionType"));
		assertEquals("{\"from\":744,\"to\":818}", extra.getCollection("durationRange").toString(true));
		assertEquals("p596820", extra.getCollection("ids").getString("playId"));
	}

	@Test
	void storesCleanedUpSourceData() throws Exception {
		TVSeries series = hydrate(hydrator(), program(new TVSeries(), URL_SERIES), page("kubik-a-sroubik"));

		assertEquals(IPrimaLinkedDataHydrator.FORMAT, series.sourceData().format());
		JSONCollection data = JSON.read(series.sourceData().json());
		assertEquals(List.of("jsonld", "nuxt"), names(data));
		assertEquals("TVSeries", data.getCollection("jsonld").getString("@type"));

		String nuxt = data.getCollection("nuxt").toString(true);
		assertTrue(nuxt.contains("\"seasons\""), nuxt);
		assertFalse(nuxt.contains("\"episodes\""), nuxt);
		assertFalse(nuxt.contains("\"autoplay\""), nuxt);
	}

	@Test
	void remappingStoredSourceDataGivesTheSameProgram() throws Exception {
		IPrimaLinkedDataHydrator hydrator = hydrator();
		Movie movie = hydrate(hydrator, program(new Movie(), URL_MOVIE_PUBLISHED), page("laska-hory-prenasi"));

		Movie remapped = program(new Movie(), URL_MOVIE_PUBLISHED);
		hydrator.map(remapped, JSON.read(movie.sourceData().json()));
		// Mapping again must not keep stale values
		hydrator.map(remapped, JSON.read(movie.sourceData().json()));

		assertEquals(movie.title(), remapped.title());
		assertEquals(movie.year(), remapped.year());
		assertEquals(movie.ageRating(), remapped.ageRating());
		assertEquals(movie.duration(), remapped.duration());
		assertEquals(keys(movie.actors()), keys(remapped.actors()));
		assertEquals(movie.extra().toString(true), remapped.extra().toString(true));
	}

	@Test
	void mapsJsonLdOnlyWithoutNuxtData() throws Exception {
		Document page = page("laska-hory-prenasi");
		page.selectFirst("script#__NUXT_DATA__").remove();
		Movie movie = hydrate(hydrator(), program(new Movie(), URL_MOVIE_PUBLISHED), page);

		assertEquals(List.of("jsonld"), names(JSON.read(movie.sourceData().json())));
		assertEquals(2022, movie.year()); // From the JSON-LD's dateCreated
		assertNull(movie.ageRating());
		assertEquals(Duration.ofMinutes(85), movie.duration());
		assertEquals("name:germaniová n.", movie.actors().get(0).key());
		assertTrue(movie.extra().isEmpty());
	}

	@Test
	void ignoresNuxtDataOfAnotherProgram() throws Exception {
		Movie movie = hydrate(
			hydrator(), program(new Movie(), "https://www.iprima.cz/filmy/jiny-film"), page("laska-hory-prenasi")
		);

		assertEquals(List.of("jsonld"), names(JSON.read(movie.sourceData().json())));
		assertTrue(movie.extra().isEmpty());
	}

	private static TVSeries subdomainSeries(String url, String fixture) throws Exception {
		return hydrate(hydrator(), program(new TVSeries(), url), page(fixture));
	}

	@Test
	void flagsSubdomainSeriesWithEpisodes() throws Exception {
		TVSeries zoom = subdomainSeries("https://zoom.iprima.cz/porady/dinosauri-se-stephenem-fryem", "zoom-dinosauri-se-stephenem-fryem");
		assertEquals(List.of("jsonld", "hasEpisodes"), names(JSON.read(zoom.sourceData().json())));
		assertEquals(nfkd("Dinosauři se Stephenem Fryem"), nfkd(zoom.title()));
		assertTrue(zoom.extra().getBoolean("hasEpisodes", false));
		assertEquals(ProgramAvailability.VOD, zoom.availability());

		// The infinite carousel
		TVSeries cnn = subdomainSeries("https://cnn.iprima.cz/porady/partie", "cnn-partie");
		assertTrue(cnn.extra().getBoolean("hasEpisodes", false));
		assertEquals(ProgramAvailability.VOD, cnn.availability());
	}

	@Test
	void flagsEpisodesOutsideCnnCarousel() throws Exception {
		// The section's first episodes, its carousel empty
		Document page = page("cnn-muze-se-to-stat-i-vam");
		assertTrue(IPrimaLinkedDataHydrator.hasEpisodes(page));

		// Only the newest videos of other programs left
		page.selectFirst("section:has(> #episode-videos-infinite-carousel)").remove();
		assertFalse(IPrimaLinkedDataHydrator.hasEpisodes(page));
	}

	@Test
	void flagsSubdomainSeriesWithoutEpisodes() throws Exception {
		// Only bonuses (trailers, clips)
		TVSeries bonuses = subdomainSeries("https://zoom.iprima.cz/porady/10-koncu-sveta", "zoom-10-koncu-sveta");
		assertFalse(bonuses.extra().getBoolean("hasEpisodes", true));
		assertEquals(ProgramAvailability.UNAVAILABLE, bonuses.availability());

		// No videos at all
		TVSeries none = subdomainSeries("https://zoom.iprima.cz/porady/divoky-balt", "zoom-divoky-balt");
		assertFalse(none.extra().getBoolean("hasEpisodes", true));
		assertEquals(List.of("hasEpisodes"), names(none.extra()));
		assertEquals(ProgramAvailability.UNAVAILABLE, none.availability());
	}

	@Test
	void remappingClearsEpisodesFlag() throws Exception {
		IPrimaLinkedDataHydrator hydrator = hydrator();
		TVSeries series = hydrate(hydrator, program(new TVSeries(), "https://zoom.iprima.cz/porady/divoky-balt"), page("zoom-divoky-balt"));
		JSONCollection data = JSON.read(series.sourceData().json());
		data.remove("hasEpisodes");
		hydrator.map(series, data);
		assertNull(series.extra().getObject("hasEpisodes"));
		assertNull(series.availability());
	}

	private static List<String> names(JSONCollection collection) {
		List<String> names = new java.util.ArrayList<>();
		collection.forEach((node) -> names.add(node.name()));
		return names;
	}
}
