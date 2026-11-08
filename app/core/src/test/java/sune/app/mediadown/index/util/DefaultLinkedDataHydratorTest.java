package sune.app.mediadown.index.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.normalization.Normalizer;

class DefaultLinkedDataHydratorTest {
	
	// Same structure as the JSON-LD of iPrima's movie pages
	private static final String MOVIE = """
		{
			"@context": "https://schema.org",
			"@type": "Movie",
			"url": "https://www.iprima.cz/filmy/example",
			"name": "Příklad",
			"image": "https://example.com/image.jpg",
			"dateCreated": "2015",
			"description": "<p>Popis filmu</p>",
			"genre": ["Komedie", "Rodinný"],
			"countryOfOrigin": ["USA / Velká Británie", "Narnie"],
			"datePublished": "2019-12-21T21:34:10+00:00",
			"actor": [
				{"@type": "Person", "name": "Cardellini L."},
				{"@type": "Person", "name": "FERRELL W."},
				{"@type": "Person", "name": "Ferrell W."}
			],
			"director": [{"@type": "Person", "name": "Anders S.", "url": "https://example.com/anders"}],
			"duration": "PT1H32M"
		}
		""";
	
	private static Normalizer normalizer() throws Exception {
		var constructor = Class.forName("sune.app.mediadown.index.normalization.DefaultNormalizer")
			.getDeclaredConstructor();
		constructor.setAccessible(true);
		return (Normalizer) constructor.newInstance();
	}
	
	private static DefaultLinkedDataHydrator hydrator() throws Exception {
		Normalizer normalizer = normalizer();
		Common common = new Common() {
			
			@Override
			public Country getCountryByName(String name) {
				return switch(name.toLowerCase(Locale.ROOT)) {
					case "usa" -> new Country("US", "Spojené státy");
					case "velká británie" -> new Country("GB", "Spojené království");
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
		return new DefaultLinkedDataHydrator(common, normalizer);
	}
	
	@Test
	void mapsMovie() throws Exception {
		Movie movie = new Movie();
		movie.uri(URI.create("https://www.iprima.cz/filmy/example"));
		hydrator().map(movie, JSON.read(MOVIE));
		
		assertEquals(java.text.Normalizer.normalize("Příklad", java.text.Normalizer.Form.NFKD), movie.title());
		assertEquals("Popis filmu", movie.description());
		assertEquals(URI.create("https://example.com/image.jpg"), movie.image());
		assertEquals(List.of("US", "GB", "ZZ"), movie.countries().stream().map(Country::code).toList());
		assertEquals(List.of("name:cardellini l.", "name:ferrell w."), movie.actors().stream().map(Person::key).toList());
		assertEquals(List.of("id:https://example.com/anders"), movie.directors().stream().map(Person::key).toList());
		assertEquals(List.of("komedie", "rodinný"), movie.genres().stream().map(Genre::slug).toList());
		assertEquals(OffsetDateTime.parse("2019-12-21T21:34:10+00:00"), movie.datePublished());
		assertEquals(Duration.ofMinutes(92), movie.duration());
		assertEquals(2015, movie.year());
	}
	
	@Test
	void mapsSeriesWithMissingAndInvalidValues() throws Exception {
		TVSeries series = new TVSeries();
		hydrator().map(series, JSON.read("""
			{"name": "S", "startDate": "2020-01-02T10:00:00Z", "endDate": "2021", "numberOfSeasons": 3,
			 "countryOfOrigin": "ČR", "genre": "Hobby"}
			"""));
		
		assertEquals(LocalDate.of(2020, 1, 2), series.startDate());
		assertNull(series.endDate());
		assertEquals(3, series.numberOfSeasons());
		assertEquals(List.of("ZZ"), series.countries().stream().map(Country::code).toList());
		assertEquals(List.of("hobby"), series.genres().stream().map(Genre::slug).toList());
		assertEquals(List.of(), series.actors());
		assertNull(series.year());
	}
	
	@Test
	void validatesYearAndAgeRatingByTheirColumns() {
		assertEquals(-32768, DefaultLinkedDataHydrator.validYear(-32768));
		assertEquals(32767, DefaultLinkedDataHydrator.validYear(32767));
		assertNull(DefaultLinkedDataHydrator.validYear(32768));
		assertNull(DefaultLinkedDataHydrator.validYear(null));
		
		assertEquals(0, DefaultLinkedDataHydrator.validAgeRating(0));
		assertEquals(18, DefaultLinkedDataHydrator.validAgeRating(18));
		assertNull(DefaultLinkedDataHydrator.validAgeRating(-1));
		assertNull(DefaultLinkedDataHydrator.validAgeRating(32768));
		assertNull(DefaultLinkedDataHydrator.validAgeRating(null));
	}
	
	@Test
	void mapsYear() throws Exception {
		DefaultLinkedDataHydrator hydrator = hydrator();
		String[][] cases = {
			{ "2015", "2015" },
			{ "\"2015\"", "2015" },
			{ "\"2015-06-01\"", "2015" },
			{ "\" 1999 \"", "1999" },
			{ "\"20155\"", "20155" },
			{ "\"812\"", "812" },
			{ "3000", "3000" },
			{ "-50", "-50" },
			{ "40000", null },
			{ "\"neznámý\"", null },
			{ "\"99999999999\"", null },
			{ "null", null },
		};
		
		for(String[] c : cases) {
			Movie movie = new Movie();
			hydrator.map(movie, JSON.read("{\"name\": \"M\", \"dateCreated\": " + c[0] + "}"));
			assertEquals(c[1] == null ? null : Integer.valueOf(c[1]), movie.year(), "dateCreated: " + c[0]);
		}
	}
}
