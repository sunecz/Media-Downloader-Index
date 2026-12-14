package sune.app.mediadown.index.plugin.tncz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

class TnCzWebsiteTest {

	private static final TnCzHydrator HYDRATOR = hydrator();

	private static TnCzHydrator hydrator() {
		try {
			return new TnCzHydrator(TestSupport.normalizer());
		} catch(Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static TVSeries series() {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://tn.nova.cz/video/4894-televizni-noviny"));
		return series;
	}

	@Test
	void registersHandlersAndSeedsTheListing() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		TnCzWebsite website = new TnCzWebsite(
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

		assertEquals("tncz", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, ProgramEntryHandler.KIND_EPISODES, TnCzWebsite.KIND_PROGRAMS),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(TnCzWebsite.KIND_PROGRAMS));
		assertEquals(Map.of(TnCzWebsite.KIND_PROGRAMS, TnCzWebsite.URI_PROGRAMS), seeds);
	}

	@Test
	void listsTheProgramsOfThePage() throws Exception {
		String html;

		try(InputStream stream = TnCzWebsiteTest.class.getResourceAsStream("videa.html")) {
			assertNotNull(stream, "Missing fixture");
			html = new String(stream.readAllBytes(), Shared.CHARSET);
		}

		List<URI> programs = TnCzWebsite.programs(HTML.parse(html, TnCzWebsite.URI_PROGRAMS));

		assertEquals(31, programs.size());
		assertEquals(31, programs.stream().distinct().count());
		assertEquals(URI.create("https://tn.nova.cz/video/4894-televizni-noviny"), programs.get(0));
		assertTrue(programs.stream().allMatch((uri) -> "tn.nova.cz".equals(uri.getHost())));
	}

	@Test
	void hydratorStripsTheSiteFromTheTitleAndReadsTheId() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Televizní noviny | Videa | TN.cz\"}}"));

		assertEquals(TestSupport.nfkd("Televizní noviny"), series.title());
		assertEquals("4894", series.extra().getString("ids.id"));
		assertEquals("4894-televizni-noviny", series.extra().getString("ids.slug"));
	}
}
