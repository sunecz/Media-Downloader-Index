package sune.app.mediadown.index.plugin.tvbarrandov;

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
import sune.app.mediadown.index.util.JSON.JSONCollection;

class TvBarrandovWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheListing() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		TvBarrandovWebsite website = new TvBarrandovWebsite(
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

		assertEquals("tvbarrandov", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, TvBarrandovWebsite.KIND_PROGRAMS, ProgramEntryHandler.KIND_EPISODES),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(TvBarrandovWebsite.KIND_PROGRAMS));
		assertEquals(Map.of(
			TvBarrandovWebsite.KIND_PROGRAMS, TvBarrandovWebsite.URI_PROGRAMS,
			ProgramEntryHandler.KIND_EPISODES, TvBarrandovWebsite.URI_PROGRAMS
		), seeds);
	}

	private static String fixture(String name) throws Exception {
		try(InputStream stream = TvBarrandovWebsiteTest.class.getResourceAsStream(name)) {
			assertNotNull(stream, "Missing fixture");
			return new String(stream.readAllBytes(), Shared.CHARSET);
		}
	}

	@Test
	void listsTheShowPages() throws Exception {
		List<URI> programs = TvBarrandovWebsite.programs(
			HTML.parse(fixture("porady.html"), TvBarrandovWebsite.URI_PROGRAMS)
		);

		assertEquals(19, programs.size());
		assertEquals(19, programs.stream().distinct().count());
		assertEquals(URI.create("https://barrandov.tv/porad/babica-vs-sapik/"), programs.get(0));
		assertEquals(URI.create("https://barrandov.tv/porad/zlocin-5/"), programs.get(18));
		assertTrue(programs.stream().allMatch((uri) -> uri.getPath().startsWith("/porad/")));
		assertTrue(programs.stream().allMatch((uri) -> "barrandov.tv".equals(uri.getHost())));
	}

	@Test
	void hydratorReadsTheShowPage() throws Exception {
		URI uri = URI.create("https://barrandov.tv/porad/vip-svet/");
		TvBarrandovHydrator hydrator = new TvBarrandovHydrator(TestSupport.normalizer());
		TVSeries series = new TVSeries();
		series.uri(uri);

		JSONCollection data = JSONCollection.empty();
		data.set("og", JSONCollection.empty());
		hydrator.sourceExtra(HTML.parse(fixture("show.html"), uri), data);
		hydrator.map(series, data);

		assertEquals(TestSupport.nfkd("VIP svět"), series.title());
		assertEquals(TestSupport.nfkd("Novinky ze světa českého showbyznysu."), series.description());
		assertEquals(URI.create("https://barrandov.tv/content/images/2026/11/show-vip-svet.jpg"), series.image());
		assertEquals("vip-svet", series.extra().getString("ids.slug"));
	}
}
