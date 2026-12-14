package sune.app.mediadown.index.plugin.novaplus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.program.EpisodeLister;

class NovaPlusEpisodeListerTest {

	private static final URI NOVA = URI.create("https://tv.nova.cz/porad/ordinace-v-ruzove-zahrade-2");

	private final List<URI> requested = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = NovaPlusEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static TVSeries series(URI uri) {
		TVSeries series = new TVSeries();
		series.uri(uri);
		return series;
	}

	private NovaPlusEpisodeLister lister(URI page, String pageHtml, String moreHtml, String... paths) {
		return NovaPlusEpisodeLister.of((uri) -> {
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
	void episodesOnAnotherWebsiteAreSkipped() throws Exception {
		URI page = URI.create(NOVA + "/videa/cele-dily");
		var lister = lister(page, resource("nova-page.html"), resource("nova-more.html"), "videa/cele-dily");

		EpisodeLister.Listing listing = lister.list(series(NOVA), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(1, listing.episodes().size());
		Episode episode = listing.episodes().get(0);
		assertEquals(URI.create(
			"https://tv.nova.cz/porad/ordinace-v-ruzove-zahrade-2/video-epizoda/241564-1060-dil-zivoty-druhych"
		), episode.uri());
		assertEquals("1060. díl - Životy druhých", episode.title());
		assertEquals(1060, episode.number());
		assertNull(episode.season());
		assertEquals(EpisodeAvailability.FREE, episode.availability());
		assertEquals(Duration.ofMinutes(49).plusSeconds(48), episode.duration());
		assertEquals("2026-12-08", episode.datePublished().toLocalDate().toString());
		assertEquals("241564", episode.extra().getString("ids.id"));
		assertTrue(listing.full());
	}

	@Test
	void loadMorePagesAdvanceByTheirSizeUntilEmpty() throws Exception {
		URI page = URI.create(NOVA + "/videa/cele-dily");
		var lister = lister(page, resource("nova-page.html"), resource("nova-more.html"), "videa/cele-dily");

		lister.list(series(NOVA), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(List.of(
			page,
			URI.create("https://tv.nova.cz/api/v1/mixed/more?page=0&offset=0&content=9145"),
			URI.create("https://tv.nova.cz/api/v1/mixed/more?page=0&offset=6&content=9145")
		), requested);
	}

	@Test
	void missingPagesAreSkipped() throws Exception {
		var lister = lister(URI.create(NOVA + "/videa/cele-dily"), resource("nova-page.html"), "", "videa/reprizy", "videa/cele-dily");

		EpisodeLister.Listing listing = lister.list(series(NOVA), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(1, listing.episodes().size());
	}
}
