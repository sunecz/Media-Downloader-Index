package sune.app.mediadown.index.plugin.oneplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.sitemap.SitemapEntryHandler;
import sune.app.mediadown.index.sitemap.SitemapIndexEntryHandler;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;

class OneplayWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheIndexOncePerKind() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		OneplayWebsite website = new OneplayWebsite(TestSupport.common(), TestSupport.normalizer(), new ProgramRepository(null, null, null, null));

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

		assertEquals("oneplay", website.name());
		assertEquals(List.of(
			ProgramEntryHandler.KIND_MOVIE, ProgramEntryHandler.KIND_TV_SERIES,
			"sitemap_index_movie", "sitemap_index_tv_series", "sitemap_movie", "sitemap_tv_series"
		), List.copyOf(handlers.keySet()));
		assertInstanceOf(SitemapIndexEntryHandler.class, handlers.get("sitemap_index_movie"));
		assertInstanceOf(SitemapIndexEntryHandler.class, handlers.get("sitemap_index_tv_series"));
		assertInstanceOf(SitemapEntryHandler.class, handlers.get("sitemap_movie"));
		assertInstanceOf(SitemapEntryHandler.class, handlers.get("sitemap_tv_series"));

		URI index = URI.create("https://www.oneplay.cz/api/v1/sitemap-index");
		assertEquals(Map.of("sitemap_index_movie", index, "sitemap_index_tv_series", index), seeds);
	}

	@Test
	void indexFiltersSelectTheSitemapTypes() {
		var movies = SitemapIndexEntryHandler.withQueryParameter(
			OneplayWebsite.SITEMAP_TYPE, OneplayWebsite.SITEMAP_TYPE_MOVIES
		);
		var shows = SitemapIndexEntryHandler.withQueryParameter(
			OneplayWebsite.SITEMAP_TYPE, OneplayWebsite.SITEMAP_TYPE_TVSERIES
		);
		URI movie = URI.create("https://www.oneplay.cz/api/v1/sitemap?type=movie&category=oneplay-2");
		URI show = URI.create("https://www.oneplay.cz/api/v1/sitemap?type=show&category=oneplay-4");
		URI episode = URI.create("https://www.oneplay.cz/api/v1/sitemap?type=episode&category=oneplay-4");

		assertEquals(List.of(true, false, false), List.of(movies.test(movie), movies.test(show), movies.test(episode)));
		assertEquals(List.of(false, true, false), List.of(shows.test(movie), shows.test(show), shows.test(episode)));
	}
}
