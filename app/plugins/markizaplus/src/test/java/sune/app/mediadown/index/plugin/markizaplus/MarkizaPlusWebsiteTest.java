package sune.app.mediadown.index.plugin.markizaplus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

class MarkizaPlusWebsiteTest {

	private static final MarkizaPlusHydrator HYDRATOR = hydrator();

	private static MarkizaPlusHydrator hydrator() {
		try {
			return new MarkizaPlusHydrator(TestSupport.normalizer());
		} catch(Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static TVSeries series() {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://www.markiza.sk/relacie/autoskola"));
		return series;
	}

	@Test
	void registersHandlersAndSeedsTheListing() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		MarkizaPlusWebsite website = new MarkizaPlusWebsite(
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

		assertEquals("markizaplus", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, ProgramEntryHandler.KIND_EPISODES, MarkizaPlusWebsite.KIND_PROGRAMS),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(MarkizaPlusWebsite.KIND_PROGRAMS));
		assertEquals(Map.of(MarkizaPlusWebsite.KIND_PROGRAMS, MarkizaPlusWebsite.URI_PROGRAMS), seeds);
	}

	@Test
	void listsTheProgramsOfThePage() throws Exception {
		String html;

		try(InputStream stream = MarkizaPlusWebsiteTest.class.getResourceAsStream("relacie.html")) {
			assertNotNull(stream, "Missing fixture");
			html = new String(stream.readAllBytes(), Shared.CHARSET);
		}

		List<URI> programs = MarkizaPlusWebsite.programs(HTML.parse(html, MarkizaPlusWebsite.URI_PROGRAMS));

		assertEquals(157, programs.size());
		assertEquals(157, programs.stream().distinct().count());
		assertEquals(URI.create("https://www.markiza.sk/relacie/aj-mudry-schybi"), programs.get(0));
		assertTrue(programs.stream().allMatch((uri) -> "www.markiza.sk".equals(uri.getHost())));
	}

	@Test
	void hydratorStripsTheSiteFromTheTitleAndReadsTheId() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Autoškola | TV Markíza\"}}"));

		assertEquals(TestSupport.nfkd("Autoškola"), series.title());
		assertNull(series.extra().getString("ids.id"));
		assertEquals("autoskola", series.extra().getString("ids.slug"));
	}

	@Test
	void dropsTheGenericDescription() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Autoškola\", \"description\": \"Sledujte najnovšie epizódy, bonusové videá a ukážky. Články, program, novinky a zaujímavosti z Autoškola\"}}"));

		assertNull(series.description());
	}

	@Test
	void keepsASpecificDescription() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Autoškola\", \"description\": \"Popis pořadu.\"}}"));

		assertEquals(TestSupport.nfkd("Popis pořadu."), series.description());
	}
}
