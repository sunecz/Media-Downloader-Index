package sune.app.mediadown.index.plugin.tvprimadoma;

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

class TvPrimaDomaWebsiteTest {

	private static final TvPrimaDomaHydrator HYDRATOR = hydrator();

	private static TvPrimaDomaHydrator hydrator() {
		try {
			return new TvPrimaDomaHydrator(TestSupport.normalizer());
		} catch(Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static TVSeries series() {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://primadoma.tv/porad-98844-minutovy-manzel"));
		return series;
	}

	@Test
	void registersHandlersAndSeedsTheListing() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		TvPrimaDomaWebsite website = new TvPrimaDomaWebsite(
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

		assertEquals("tvprimadoma", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, ProgramEntryHandler.KIND_EPISODES, TvPrimaDomaWebsite.KIND_PROGRAMS),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(TvPrimaDomaWebsite.KIND_PROGRAMS));
		assertEquals(Map.of(TvPrimaDomaWebsite.KIND_PROGRAMS, TvPrimaDomaWebsite.URI_PROGRAMS), seeds);
	}

	@Test
	void listsTheProgramsOfThePage() throws Exception {
		String html;

		try(InputStream stream = TvPrimaDomaWebsiteTest.class.getResourceAsStream("porady.html")) {
			assertNotNull(stream, "Missing fixture");
			html = new String(stream.readAllBytes(), Shared.CHARSET);
		}

		List<URI> programs = TvPrimaDomaWebsite.programs(HTML.parse(html, TvPrimaDomaWebsite.URI_PROGRAMS));

		assertEquals(26, programs.size());
		assertEquals(26, programs.stream().distinct().count());
		assertEquals(URI.create("https://primadoma.tv/porad-297505-receptar-prima-napadu"), programs.get(0));
		assertTrue(programs.stream().allMatch((uri) -> "primadoma.tv".equals(uri.getHost())));
	}

	@Test
	void hydratorStripsTheSiteFromTheTitleAndReadsTheId() throws Exception {
		TVSeries series = series();

		HYDRATOR.map(series, JSON.read("{\"og\": {\"title\": \"Minutový manžel |  PrimadomaTV\"}}"));

		assertEquals(TestSupport.nfkd("Minutový manžel"), series.title());
		assertEquals("98844", series.extra().getString("ids.id"));
		assertEquals("porad-98844-minutovy-manzel", series.extra().getString("ids.slug"));
	}

	// As the page of Žena za ponkem, whose OpenGraph title is only the site
	private static TVSeries map(String title, String heading) {
		JSON.JSONCollection data = JSON.read("{\"og\": {\"title\": \"" + title + "\"}}");
		HYDRATOR.sourceExtra(HTML.parse("<h1 class=\"fs-24\">" + heading + "</h1>"), data);
		TVSeries series = series();
		HYDRATOR.map(series, data);
		return series;
	}

	@Test
	void titleFallsBackToTheHeadingWhenTheOpenGraphTitleIsOnlyTheSite() {
		assertEquals(TestSupport.nfkd("Žena za ponkem"), map(" |  PrimadomaTV", "Žena za ponkem").title());
	}

	@Test
	void openGraphTitleWinsOverTheHeading() {
		assertEquals(TestSupport.nfkd("Minutový manžel"), map("Minutový manžel |  PrimadomaTV", "Jiný název").title());
	}
}
