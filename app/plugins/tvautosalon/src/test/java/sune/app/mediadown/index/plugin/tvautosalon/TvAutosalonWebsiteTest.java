package sune.app.mediadown.index.plugin.tvautosalon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.JSON;

class TvAutosalonWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheHomePage() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		TvAutosalonWebsite website = new TvAutosalonWebsite(
			TestSupport.common(), TestSupport.normalizer(), new ProgramRepository(null, null, null, null), new EpisodeRepository(null)
		);

		website.register(new EntryRegistrar() {

			@Override
			public void handler(String kind, EntryHandler handler) {
				handlers.put(kind, handler);
			}

			@Override
			public void seed(String kind, URI uri) {
				seeds.put(kind, uri);
			}
		});

		assertEquals("tvautosalon", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, ProgramEntryHandler.KIND_EPISODES, TvAutosalonWebsite.KIND_PROGRAMS),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(TvAutosalonWebsite.KIND_PROGRAMS));
		assertEquals(Map.of(TvAutosalonWebsite.KIND_PROGRAMS, TvAutosalonWebsite.URI_HOME), seeds);
	}

	@Test
	void listsTheProgramsOfTheMenu() throws Exception {
		String html;

		try(InputStream stream = TvAutosalonWebsiteTest.class.getResourceAsStream("home.html")) {
			assertNotNull(stream, "Missing fixture");
			html = new String(stream.readAllBytes(), Shared.CHARSET);
		}

		assertEquals(
			List.of(
				URI.create("https://autosalon.tv/epizody"),
				URI.create("https://autosalon.tv/extra"),
				URI.create("https://www.fotrnatripu.tv/epizody"),
				URI.create("https://autosalon.tv/blondyna-kutil-a-zabijak/videa")
			),
			TvAutosalonWebsite.programs(HTML.parse(html, TvAutosalonWebsite.URI_HOME))
		);
	}

	@Test
	void titleComesFromThePageTitle() {
		assertEquals("Autosalon", TvAutosalonHydrator.title("Epizody | Autosalon TV"));
		assertEquals("Autosalon Extra", TvAutosalonHydrator.title("Autosalon Extra - Videa | Autosalon TV"));
		assertEquals("Fotr na tripu", TvAutosalonHydrator.title("Epizody | Fotr na tripu"));
		assertEquals(
			"Blondýna, Kutil a Zabiják",
			TvAutosalonHydrator.title("Blondýna, Kutil a Zabiják - Videa | Autosalon TV")
		);
	}

	private static TVSeries map(String uri, String title) throws Exception {
		TvAutosalonHydrator hydrator = new TvAutosalonHydrator(TestSupport.normalizer());
		TVSeries series = new TVSeries();
		series.uri(URI.create(uri));
		hydrator.map(series, JSON.read("{\"og\": {}, \"title\": \"" + title + "\"}"));
		return series;
	}

	@Test
	void slugIsTheProgramPathWithoutItsSection() throws Exception {
		TVSeries series = map("https://autosalon.tv/blondyna-kutil-a-zabijak/videa", "X");
		assertEquals("blondyna-kutil-a-zabijak", series.extra().getString("ids.slug"));
		assertEquals("autosalon.tv", series.extra().getString("siteHost"));

		assertEquals("extra", map("https://autosalon.tv/extra", "X").extra().getString("ids.slug"));
	}

	@Test
	void theSitesOwnProgramIsNamedByItsHost() throws Exception {
		TVSeries main = map("https://autosalon.tv/epizody", "Autosalon");
		TVSeries fotr = map("https://www.fotrnatripu.tv/epizody", "Fotr na tripu");

		assertEquals("autosalon.tv", main.extra().getString("ids.slug"));
		assertEquals("fotrnatripu.tv", fotr.extra().getString("ids.slug"));
		assertEquals("fotrnatripu.tv", fotr.extra().getString("siteHost"));
		assertEquals(TestSupport.nfkd("Fotr na tripu"), fotr.title());
	}
}
