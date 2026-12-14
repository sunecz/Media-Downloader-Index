package sune.app.mediadown.index.plugin.novaplus;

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

class NovaPlusWebsiteTest {

	private static final NovaPlusHydrator HYDRATOR = hydrator();

	private static NovaPlusHydrator hydrator() {
		try {
			return new NovaPlusHydrator(TestSupport.normalizer());
		} catch(Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static TVSeries series() {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://tv.nova.cz/porad/bozi-plan"));
		return series;
	}

	@Test
	void registersHandlersAndSeedsTheListing() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		NovaPlusWebsite website = new NovaPlusWebsite(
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

		assertEquals("novaplus", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, ProgramEntryHandler.KIND_EPISODES, NovaPlusWebsite.KIND_PROGRAMS),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(NovaPlusWebsite.KIND_PROGRAMS));
		assertEquals(Map.of(NovaPlusWebsite.KIND_PROGRAMS, NovaPlusWebsite.URI_PROGRAMS), seeds);
	}

	@Test
	void listsTheProgramsOfThePage() throws Exception {
		String html;

		try(InputStream stream = NovaPlusWebsiteTest.class.getResourceAsStream("porady.html")) {
			assertNotNull(stream, "Missing fixture");
			html = new String(stream.readAllBytes(), Shared.CHARSET);
		}

		List<URI> programs = NovaPlusWebsite.programs(HTML.parse(html, NovaPlusWebsite.URI_PROGRAMS));

		// The page has 206 links, 8 of them are the sister channels and campaigns
		assertEquals(198, programs.size());
		assertEquals(198, programs.stream().distinct().count());
		assertEquals(URI.create("https://tv.nova.cz/porad/americka-manzelka"), programs.get(0));
		assertTrue(programs.stream().allMatch((uri) -> "tv.nova.cz".equals(uri.getHost())));
		assertTrue(programs.stream().allMatch((uri) -> NovaPlusWebsite.PROGRAM_PATH.matcher(uri.getPath()).matches()));
		assertTrue(programs.stream().noneMatch((uri) -> List.of("/action", "/cinema", "/fun", "/krimi", "/lady",
			"/festivalchuti", "/nova-vas-bavi", "/vikend20").contains(uri.getPath())));
	}

	@Test
	void hydratorStripsTheSiteFromTheTitleAndReadsTheId() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Boží plán | TV Nova\"}}"));

		assertEquals(TestSupport.nfkd("Boží plán"), series.title());
		assertNull(series.extra().getString("ids.id"));
		assertEquals("bozi-plan", series.extra().getString("ids.slug"));
	}

	@Test
	void dropsTheGenericDescription() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Boží plán\", \"description\": \"Sledujte nejnovější epizody, bonusová videa a ukázky. Články, program, novinky a zajímavosti z Boží plán\"}}"));

		assertNull(series.description());
	}

	@Test
	void keepsASpecificDescription() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Boží plán\", \"description\": \"Popis pořadu.\"}}"));

		assertEquals(TestSupport.nfkd("Popis pořadu."), series.description());
	}
}
