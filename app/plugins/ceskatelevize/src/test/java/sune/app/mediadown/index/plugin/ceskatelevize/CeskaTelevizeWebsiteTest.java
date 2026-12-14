package sune.app.mediadown.index.plugin.ceskatelevize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.sitemap.FlatSitemapIndexEntryHandler;
import sune.app.mediadown.index.sitemap.SitemapIndexEntryHandler;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;

class CeskaTelevizeWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheIndex() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		CeskaTelevizeWebsite website = new CeskaTelevizeWebsite(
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

		assertEquals("ceskatelevize", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_PROGRAM, ProgramEntryHandler.KIND_EPISODES, CeskaTelevizeWebsite.KIND_SITEMAP_INDEX),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_PROGRAM));
		assertInstanceOf(FlatSitemapIndexEntryHandler.class, handlers.get(CeskaTelevizeWebsite.KIND_SITEMAP_INDEX));
		assertEquals(
			Map.of(
				CeskaTelevizeWebsite.KIND_SITEMAP_INDEX,
				URI.create("https://www.ceskatelevize.cz/ivysilani/sitemap/sitemap.xml")
			),
			seeds
		);
	}

	@Test
	void indexFilterSelectsTheProgrammeSitemaps() {
		Predicate<URI> filter = SitemapIndexEntryHandler.withFileName(CeskaTelevizeWebsite.SITEMAP_FILE_NAME);
		String base = "https://www.ceskatelevize.cz/ivysilani/sitemap/1795217657/";

		assertTrue(filter.test(URI.create(base + "sitemap_programme_1.xml")));
		assertTrue(filter.test(URI.create(base + "sitemap_programme_2.xml")));
		assertFalse(filter.test(URI.create(base + "sitemap_episode_1.xml")));
		assertFalse(filter.test(URI.create("https://www.ceskatelevize.cz/ivysilani/sitemap/sitemap.xml")));
	}

	@Test
	void programUrlPatternAcceptsOnlyProgramPages() {
		Predicate<String> program = (url) -> CeskaTelevizeWebsite.PROGRAM_URL.matcher(url).matches();

		assertTrue(program.test("https://www.ceskatelevize.cz/porady/16699-hrbac/"));
		assertTrue(program.test("https://www.ceskatelevize.cz/porady/10319089407-kult_off/"));
		assertFalse(program.test(
			"https://ctfs.ceskatelevize.cz/img/JAt0DHYwmUPVT-KIaRvHVxf17fbNxmjCynhDI0K-BCw/rs:fit:1200:630/f:jpg/plain"
				+ "/s3/porady-s3/12026085531-byznys-ct24/images/karta-poradu.jpg"
		));
		assertFalse(program.test("https://www.ceskatelevize.cz/porady/12026085531-byznys-ct24/224411058020208/"));
	}
}
