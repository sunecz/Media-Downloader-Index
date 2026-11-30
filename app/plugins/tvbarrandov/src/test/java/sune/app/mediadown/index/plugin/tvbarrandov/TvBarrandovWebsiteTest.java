package sune.app.mediadown.index.plugin.tvbarrandov;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.JSON;

class TvBarrandovWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheListing() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		TvBarrandovWebsite website = new TvBarrandovWebsite(
			TestSupport.common(), TestSupport.normalizer(), new ProgramRepository(null, null, null, null)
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

		assertEquals("tvbarrandov", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, TvBarrandovWebsite.KIND_PROGRAMS),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(TvBarrandovWebsite.KIND_PROGRAMS));
		assertEquals(Map.of(TvBarrandovWebsite.KIND_PROGRAMS, TvBarrandovWebsite.URI_PROGRAMS), seeds);
	}

	@Test
	void listsTheProgramsWithoutTheDividers() throws Exception {
		String html;

		try(InputStream stream = TvBarrandovWebsiteTest.class.getResourceAsStream("porady.html")) {
			assertNotNull(stream, "Missing fixture");
			html = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}

		List<URI> programs = TvBarrandovWebsite.programs(HTML.parse(html, TvBarrandovWebsite.URI_PROGRAMS));

		// A program may be listed twice, the listing removes the duplicates
		assertEquals(99, programs.size());
		assertEquals(98, programs.stream().distinct().count());
		assertEquals(URI.create("https://www.barrandov.tv/vip-svet"), programs.get(0));
		assertEquals(URI.create("https://www.barrandov.tv/nase-zpravy"), programs.get(1));
		assertTrue(programs.stream().allMatch((uri) -> "www.barrandov.tv".equals(uri.getHost())));
	}

	@Test
	void hydratorStripsTheSiteFromTheTitle() throws Exception {
		TvBarrandovHydrator hydrator = new TvBarrandovHydrator(TestSupport.normalizer());
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://www.barrandov.tv/vip-svet"));

		hydrator.map(series, JSON.read("""
			{"og": {"title": "VIP svět | Barrandov.tv", "type": "article"}}
			"""));

		assertEquals(TestSupport.nfkd("VIP svět"), series.title());
		assertEquals("vip-svet", series.extra().getString("ids.slug"));
		assertEquals("article", series.extra().getString("ogType"));
	}
}
