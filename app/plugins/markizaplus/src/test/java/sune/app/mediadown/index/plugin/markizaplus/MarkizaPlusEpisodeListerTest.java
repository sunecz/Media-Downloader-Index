package sune.app.mediadown.index.plugin.markizaplus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.program.EpisodeLister;

class MarkizaPlusEpisodeListerTest {

	private static final URI MARKIZA = URI.create("https://www.markiza.sk/relacie/bavme-sa-o-lige");

	private final List<URI> requested = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = MarkizaPlusEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static TVSeries series(URI uri) {
		TVSeries series = new TVSeries();
		series.uri(uri);
		return series;
	}

	private MarkizaPlusEpisodeLister lister(URI page, String pageHtml, String moreHtml, String... paths) {
		return MarkizaPlusEpisodeLister.of((uri) -> {
			requested.add(uri);

			if(uri.equals(page)) {
				return HTML.parse(pageHtml, uri);
			}

			if(uri.getPath().startsWith("/api/v1/mixed/more")) {
				String query = uri.getRawQuery();
				return query.contains("offset=0&") ? HTML.parse(moreHtml, uri) : HTML.parse("", uri);
			}

			return null;
		}, List.of(paths));
	}

	@Test
	void incrementalListingStopsAtTheFirstPageOfKnownEpisodes() throws Exception {
		URI page = URI.create(MARKIZA + "/videa/cele-epizody");
		var lister = lister(page, resource("markiza-page.html"), "", "videa/cele-epizody");
		List<Episode> all = lister.list(series(MARKIZA), null, EpisodeLister.Mode.FULL, Set.of()).episodes();
		requested.clear();

		EpisodeLister.Listing listing = lister.list(
			series(MARKIZA), null, EpisodeLister.Mode.INCREMENTAL, Set.copyOf(all.stream().map(Episode::uri).toList())
		);

		assertEquals(List.of(page), requested);
		assertFalse(listing.full());
	}

	@Test
	void incrementalListingContinuesWhileThereAreNewEpisodes() throws Exception {
		URI page = URI.create(MARKIZA + "/videa/cele-epizody");
		var lister = lister(page, resource("markiza-page.html"), "", "videa/cele-epizody");

		lister.list(series(MARKIZA), null, EpisodeLister.Mode.INCREMENTAL, Set.of());

		assertEquals(2, requested.size());
		assertEquals("/api/v1/mixed/more", requested.get(1).getPath());
	}

	@Test
	void numbersAndDatesComeFromTheArticle() throws Exception {
		URI page = URI.create(MARKIZA + "/videa/cele-epizody");
		var lister = lister(page, resource("markiza-page.html"), "", "videa/cele-epizody");

		List<Episode> episodes = lister.list(series(MARKIZA), null, EpisodeLister.Mode.FULL, Set.of()).episodes();

		assertEquals(6, episodes.size());
		assertEquals(41, episodes.get(0).number());
		assertEquals(Duration.ofHours(1).plusMinutes(45).plusSeconds(27), episodes.get(0).duration());
		assertEquals("2026-12-07", episodes.get(0).datePublished().toLocalDate().toString());
		assertEquals(36, episodes.get(5).number());
	}
}
