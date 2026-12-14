package sune.app.mediadown.index.plugin.markizavoyo;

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

class MarkizaVoyoWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheIndex() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		MarkizaVoyoWebsite website = new MarkizaVoyoWebsite(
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

		assertEquals("markizavoyo", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_PROGRAM, ProgramEntryHandler.KIND_EPISODES, MarkizaVoyoWebsite.KIND_SITEMAP_INDEX),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_PROGRAM));
		assertInstanceOf(FlatSitemapIndexEntryHandler.class, handlers.get(MarkizaVoyoWebsite.KIND_SITEMAP_INDEX));
		assertEquals(
			Map.of(MarkizaVoyoWebsite.KIND_SITEMAP_INDEX, URI.create("https://voyo.markiza.sk/api/v1/sitemap-index")),
			seeds
		);
	}

	@Test
	void indexFilterSelectsTheShowSitemaps() {
		Predicate<URI> filter = SitemapIndexEntryHandler.withQueryParameter(
			MarkizaVoyoWebsite.SITEMAP_TYPE, MarkizaVoyoWebsite.SITEMAP_TYPE_SHOW
		);
		String base = "https://voyo.markiza.sk/api/v1/sitemap?";

		assertTrue(filter.test(URI.create(base + "type=show&category=voyo-3")));
		assertTrue(filter.test(URI.create(base + "type=show&category=voyo-10")));
		assertFalse(filter.test(URI.create(base + "type=episode&category=voyo-3")));
		assertFalse(filter.test(URI.create(base + "type=trailer&category=voyo-3")));
		assertFalse(filter.test(URI.create(base + "type=actor&category=voyo-21")));
	}

	@Test
	void programPathAcceptsOnlyProgramPages() {
		Predicate<String> program = (path) -> MarkizaVoyoWebsite.PROGRAM_PATH.matcher(path).matches();

		assertTrue(program.test("/serialy/120-dobry-doktor"));
		assertTrue(program.test("/filmy/viacdielne-filmy/4267-janosik"));
		assertTrue(program.test("/pre-deti/1-nieco"));
		assertTrue(program.test("/pre-deti/serialy-a-relacie/2-nieco"));
		assertTrue(program.test("/sport/relacie/3334-nhl"));
		assertFalse(program.test("/filmy/kolekcie/6169-rambo-kolekcia"));
		assertFalse(program.test("/pre-deti/kolekcie/8-nieco-kolekcia"));
		assertFalse(program.test("/sport/kolekcie/7306-nike-liga"));
		assertFalse(program.test("/serialy/120-dobry-doktor/cele-diely/263/asc"));
		assertFalse(program.test("/serialy"));
		assertFalse(program.test("/moj-profil"));
	}
}
