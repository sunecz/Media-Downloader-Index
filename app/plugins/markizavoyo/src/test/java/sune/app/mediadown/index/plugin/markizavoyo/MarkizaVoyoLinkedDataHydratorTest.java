package sune.app.mediadown.index.plugin.markizavoyo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class MarkizaVoyoLinkedDataHydratorTest {

	private static final URI MOVIE_URI = URI.create("https://voyo.markiza.sk/filmy/viacdielne-filmy/4267-janosik");
	private static final URI SERIES_URI = URI.create("https://voyo.markiza.sk/serialy/120-dobry-doktor");

	private static MarkizaVoyoLinkedDataHydrator hydrator;

	@BeforeAll
	static void setUp() throws Exception {
		hydrator = new MarkizaVoyoLinkedDataHydrator(TestSupport.common(), TestSupport.normalizer());
	}

	private static Document page(String name) throws IOException {
		try(InputStream stream = MarkizaVoyoLinkedDataHydratorTest.class.getResourceAsStream(name + ".html")) {
			assertNotNull(stream, "Missing fixture " + name);
			return Jsoup.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static List<String> keys(List<Person> people) {
		return people.stream().map(Person::key).toList();
	}

	@Test
	void extractsAMovie() throws Exception {
		Program program = hydrator.extract(MOVIE_URI, page("janosik"));

		assertInstanceOf(Movie.class, program);
		assertEquals(MOVIE_URI, program.uri());
		assertEquals(TestSupport.nfkd("Jánošík"), program.title());
		assertTrue(program.description().startsWith(TestSupport.nfkd("Roku Pána 1711")));
		assertEquals(
			URI.create("https://cmesk-ott-images-svod.ssl.cdn.cra.cz/r800x1160n/a3bfb386-f52b-422c-93f6-42d7c8e51ad1"),
			program.image()
		);
		assertEquals(List.of("CSHH"), program.countries().stream().map((c) -> c.code()).toList());
		assertEquals(1, program.directors().size());
		assertTrue(keys(program.actors()).size() > 1);
		assertEquals(MarkizaVoyoLinkedDataHydrator.FORMAT, program.sourceData().format());
		assertEquals("4267", program.extra().getString("ids.id"));
	}

	@Test
	void extractsASeries() throws Exception {
		Program program = hydrator.extract(SERIES_URI, page("dobry-doktor"));

		TVSeries series = assertInstanceOf(TVSeries.class, program);
		assertEquals(TestSupport.nfkd("Dobrý doktor"), series.title());
		assertEquals(Integer.valueOf(18), series.numberOfEpisodes());
		assertEquals(List.of("US"), series.countries().stream().map((c) -> c.code()).toList());
		assertEquals("120", series.extra().getString("ids.id"));
	}

	@Test
	void remappingTheSourceDataGivesTheSameProgram() throws Exception {
		Program program = hydrator.extract(SERIES_URI, page("dobry-doktor"));
		String title = program.title();
		program.title("Stale");
		program.extra().set("ids", "stale");

		hydrator.map(program, JSON.read(program.sourceData().json()));

		assertEquals(title, program.title());
		assertEquals("120", program.extra().getString("ids.id"));
	}

	@Test
	void mapsPlainLinkedData() throws Exception {
		JSONCollection data = JSON.read("""
			{"@type": "TVSeries", "name": "Seriál", "numberOfEpisodes": 3}
			""");
		TVSeries series = new TVSeries();
		series.uri(SERIES_URI);

		hydrator.map(series, data);

		assertEquals(TestSupport.nfkd("Seriál"), series.title());
		assertEquals(Integer.valueOf(3), series.numberOfEpisodes());
	}

	@Test
	void pageWithoutProgramLinkedDataFails() {
		assertThrows(
			MissingLinkedDataException.class,
			() -> hydrator.extract(SERIES_URI, Jsoup.parse("<html><head></head><body>Moved</body></html>"))
		);
	}
}
