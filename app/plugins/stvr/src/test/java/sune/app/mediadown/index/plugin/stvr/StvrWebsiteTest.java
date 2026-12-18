package sune.app.mediadown.index.plugin.stvr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.sitemap.FlatSitemapIndexEntryHandler;
import sune.app.mediadown.index.sitemap.SitemapIndexEntryHandler;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;

class StvrWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheIndex() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		StvrWebsite website = new StvrWebsite(
			TestSupport.common(), TestSupport.normalizer(), new ProgramRepository(null, null, null, null),
			new EpisodeRepository(null)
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

		assertEquals("stvr", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_PROGRAM, ProgramEntryHandler.KIND_EPISODES, StvrWebsite.KIND_SITEMAP_INDEX),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_PROGRAM));
		assertInstanceOf(EpisodesEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_EPISODES));
		assertInstanceOf(FlatSitemapIndexEntryHandler.class, handlers.get(StvrWebsite.KIND_SITEMAP_INDEX));
		assertEquals(Map.of(StvrWebsite.KIND_SITEMAP_INDEX, URI.create("https://www.stvr.sk/sitemap_index.xml")), seeds);
	}

	@Test
	void indexFilterSelectsTheTelevisionArchiveSitemaps() {
		Predicate<URI> filter = SitemapIndexEntryHandler.withFileName(StvrWebsite.SITEMAP_FILE_NAME);

		assertTrue(filter.test(URI.create("https://www.stvr.sk/sitemap_a510a.xml")));
		assertTrue(filter.test(URI.create("https://www.stvr.sk/sitemap_a510a_0.xml")));
		assertTrue(filter.test(URI.create("https://www.stvr.sk/sitemap_a510a_1.xml")));
		assertFalse(filter.test(URI.create("https://www.stvr.sk/sitemap_a520a_0.xml")));
		assertFalse(filter.test(URI.create("https://www.stvr.sk/sitemap_a520_1.xml")));
		assertFalse(filter.test(URI.create("https://www.stvr.sk/sitemap_a210.xml")));
		assertFalse(filter.test(URI.create("https://www.stvr.sk/sitemap_a401.xml")));
	}

	@Test
	void episodesAreListedAsTheirShows() {
		URI show = URI.create("https://www.stvr.sk/televizia/archiv/13983");

		assertEquals(show, StvrWebsite.show(URI.create("https://www.stvr.sk/televizia/archiv/13983/320063")));
		assertEquals(show, StvrWebsite.show(URI.create("https://www.stvr.sk/televizia/archiv/13983/1")));
	}

	@Test
	void otherUrlsAreSkipped() {
		assertNull(StvrWebsite.show(URI.create("https://www.stvr.sk/televizia/archiv/13983")));
		assertNull(StvrWebsite.show(URI.create("https://www.stvr.sk/radio/archiv/1484/897323")));
		assertNull(StvrWebsite.show(URI.create("https://www.stvr.sk/televizia/live-2")));
		assertNull(StvrWebsite.show(URI.create("https://fm.stvr.sk/televizia/archiv/13983/320063")));
		assertNull(StvrWebsite.show(URI.create("https://www.stvr.sk/televizia/archiv/13983/320063/extra")));
	}
}
