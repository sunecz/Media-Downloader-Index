package sune.app.mediadown.index.plugin.stvr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.util.JSON;

class StvrLinkedDataHydratorTest {

	private static final String BASE = "https://www.stvr.sk/televizia/archiv/";

	private static StvrLinkedDataHydrator hydrator;

	@BeforeAll
	static void setUp() throws Exception {
		hydrator = new StvrLinkedDataHydrator(TestSupport.common(), TestSupport.normalizer());
	}

	private static Document page(String name) throws IOException {
		try(InputStream stream = StvrLinkedDataHydratorTest.class.getResourceAsStream(name + ".html")) {
			assertNotNull(stream, "Missing fixture " + name);
			return Jsoup.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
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
}
