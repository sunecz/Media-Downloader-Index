package sune.app.mediadown.index.plugin.streamcz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.tracking.Payload;
import sune.app.mediadown.index.util.JSON;

class StreamCzHydratorTest {

	private static StreamCzHydrator hydrator;

	@BeforeAll
	static void setUp() throws Exception {
		hydrator = new StreamCzHydrator(TestSupport.normalizer());
	}

	static Document page(String name) throws IOException {
		try(InputStream stream = StreamCzHydratorTest.class.getResourceAsStream(name + ".html")) {
			assertNotNull(stream, "Missing fixture " + name);
			return Jsoup.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	// As hydrate(), without the request
	private static TVSeries hydrate(String slug) throws Exception {
		return hydrate(slug, Payload.EMPTY);
	}

	private static TVSeries hydrate(String slug, Payload payload) throws Exception {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://www.stream.cz/" + slug));
		series.sourceData(hydrator.source(series, page(slug), payload));
		hydrator.map(series, JSON.read(series.sourceData().json()));
		return series;
	}

	@Test
	void mapsTheShowOfThePage() throws Exception {
		TVSeries series = hydrate("teorie-spiknuti");

		assertEquals(TestSupport.nfkd("Teorie spiknutí"), series.title());
		assertTrue(series.description().startsWith(TestSupport.nfkd("Existují stovky")));
		// The square image, its protocol-relative URL made absolute
		assertEquals(URI.create("https://d11-a.sdn.cz/d_11/c_img_H_K/EnK1g.jpeg"), series.image());
		assertEquals(Integer.valueOf(84), series.numberOfEpisodes());
		assertEquals(ProgramAvailability.VOD, series.availability());
		assertEquals(StreamCzHydrator.FORMAT, series.sourceData().format());
		assertEquals("VGFnOjIxNDI", series.extra().getString("ids.id"));
		assertEquals("2142", series.extra().getString("ids.dotId"));
		assertEquals("teorie-spiknuti", series.extra().getString("ids.urlName"));
		assertEquals("stream", series.extra().getString("service.urlName"));
		assertFalse(series.extra().has("categories"));
	}

	@Test
	void storesTheCategoriesOfThePayloadInTheSourceData() throws Exception {
		Payload payload = Payload.ofData(JSON.read("{\"categories\": [\"serial\", \"zabava\"]}"));

		TVSeries series = hydrate("vysehrad", payload);

		assertEquals("serial", JSON.read(series.sourceData().json()).getString("show.categories.0"));
		assertEquals("serial", series.extra().getString("categories.0"));
		assertEquals("zabava", series.extra().getString("categories.1"));
		assertFalse(series.extra().has("category"));
	}

	@Test
	void keepsAnAbsoluteImageUrl() throws Exception {
		TVSeries series = hydrate("vysehrad");

		assertEquals(URI.create("https://d755-a.sdn.cz/d_755/c_img_QK_B/2R2G.png"), series.image());
		assertEquals(Integer.valueOf(11), series.numberOfEpisodes());
	}

	@Test
	void remappingReplacesTheOwnedExtras() throws Exception {
		TVSeries series = hydrate("vysehrad");
		series.extra().set("categories", JSON.read("[\"stale\"]"));
		series.availability(null);

		hydrator.map(series, JSON.read(series.sourceData().json()));

		assertFalse(series.extra().has("categories"));
		assertEquals(ProgramAvailability.VOD, series.availability());
	}

	@Test
	void showWithoutEpisodesIsNotAvailable() throws Exception {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://www.stream.cz/x"));

		hydrator.map(series, JSON.read("""
			{"show": {"name": "X", "episodeCount": 0}}
			"""));

		assertNull(series.availability());
		assertEquals(Integer.valueOf(0), series.numberOfEpisodes());
	}

	@Test
	void pageWithoutShowFails() {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://www.stream.cz/nejlepsi-filmy"));

		// The page of a collection, not a show, has no show in its state
		assertThrows(MissingLinkedDataException.class, () -> hydrator.source(series, page("filmy")));
		assertThrows(
			MissingLinkedDataException.class,
			() -> hydrator.source(series, Jsoup.parse("<html><head></head><body>Not found</body></html>"))
		);
	}
}
