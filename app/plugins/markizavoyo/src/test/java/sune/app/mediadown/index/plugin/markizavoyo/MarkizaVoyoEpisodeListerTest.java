package sune.app.mediadown.index.plugin.markizavoyo;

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
import sune.app.mediadown.index.util.JSON.JSONCollection;

class MarkizaVoyoEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://voyo.markiza.sk/serialy/120-dobry-doktor");

	private final List<URI> requested = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = MarkizaVoyoEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private MarkizaVoyoEpisodeLister lister() {
		return new MarkizaVoyoEpisodeLister(
			(uri) -> {
				requested.add(uri);
				String text = uri.toString();

				if(text.contains("page/detail-url")) {
					return resource("detail-url.json");
				}

				return resource(text.contains("offset=0&") ? "content-1.html" : "content-2.html");
			},
			(uri) -> {
				requested.add(uri);
				return HTML.parse(resource("detail.html"), uri);
			}
		);
	}

	private static TVSeries series(String id) {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);

		if(id != null) {
			series.extra().set("ids", JSONCollection.ofObject("id", id));
		}

		return series;
	}

	@Test
	void listsTheSeasonsPageByPage() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("120"), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(5, listing.episodes().size());
		assertEquals(4, requested.size());
		assertTrue(requested.get(0).toString().contains("url=https%3A%2F%2Fvoyo.markiza.sk%2Fserialy%2F120-dobry-doktor"));
		assertTrue(requested.get(2).toString().contains("showId=120&type=episodes&season=263"));
		assertTrue(requested.get(3).toString().contains("offset=64&count=64"));
	}

	@Test
	void anEpisodeHasItsFields() throws Exception {
		Episode first = lister().list(series("120"), null, EpisodeLister.Mode.FULL, Set.of()).episodes().get(0);

		assertEquals(URI.create("https://voyo.markiza.sk/serialy/120-dobry-doktor/epizoda/13854-1-epizoda"), first.uri());
		assertEquals("1. epizóda", first.title());
		assertEquals(1, first.season());
		assertEquals(1, first.number());
		assertEquals(Duration.ofSeconds(2500), first.duration());
		assertTrue(first.image().toString().startsWith("https://"));
		assertEquals(EpisodeAvailability.ACCOUNT, first.availability());
		assertEquals("13854", first.extra().getString("ids.id"));
		assertEquals("1. séria", first.extra().getString("group"));
		assertEquals(12, first.extra().getInt("ageRating"));
		assertEquals("Strach", first.extra().getCollection("descriptors").getString(0));
	}

	private static Integer season(String html) {
		return MarkizaVoyoEpisodeLister.season(HTML.parse(html, PROGRAM).selectFirst("a"));
	}

	@Test
	void aSeasonLabelMayBeJustItsNumber() {
		assertEquals(2, season("<a>2. séria <span>18</span></a>"));
		assertEquals(2, season("<a>\n 2 <span class=\"count\">18</span></a>"));
		assertNull(season("<a>Relácia <span>4</span></a>"));
		assertNull(season("<a>Finále</a>"));
	}

	@Test
	void programsWithoutAnIdHaveNoEpisodes() throws Exception {
		assertTrue(lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of()).episodes().isEmpty());
		assertTrue(requested.isEmpty());
	}
}
