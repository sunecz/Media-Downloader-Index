package sune.app.mediadown.index.plugin.tncz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.program.EpisodeLister;

class TnCzEpisodeListerTest {

	
	private final List<URI> requested = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = TnCzEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static TVSeries series(URI uri) {
		TVSeries series = new TVSeries();
		series.uri(uri);
		return series;
	}

	@Test
	void pageNumberedPagesLoadUntilThereIsNoMoreButton() throws Exception {
		URI tn = URI.create("https://tn.nova.cz/video/11081-tn-live-do-hloubky");
		String page = resource("tn-page.html"), more = resource("tn-more.html");
		var lister = TnCzEpisodeLister.ofPages((uri) -> {
			requested.add(uri);

			if(uri.equals(tn)) {
				return HTML.parse(page, uri);
			}

			return uri.getRawQuery().contains("page=2&") ? HTML.parse(more, uri) : HTML.parse("", uri);
		});

		EpisodeLister.Listing listing = lister.list(series(tn), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(18 + 25, listing.episodes().size());
		assertEquals(3, requested.size());
		assertTrue(requested.get(2).getRawQuery().contains("page=3&"));
		Episode first = listing.episodes().get(0);
		assertNull(first.number());
		assertNull(first.season());
		assertEquals(EpisodeAvailability.FREE, first.availability());
		assertTrue(first.duration() != null && !first.duration().isZero());
	}
}
