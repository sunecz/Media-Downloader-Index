package sune.app.mediadown.index.plugin.iprima;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.program.EpisodeLister.Page;

class PrimaSubdomainEpisodeListerTest {

	private static final URI COOL = URI.create("https://cool.iprima.cz/porady/predstaveni-teamu-eclot");
	private static final URI CNN = URI.create("https://cnn.iprima.cz/porady/byznys");

	private final List<String> asked = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = PrimaSubdomainEpisodeListerTest.class.getResourceAsStream("episodes/subdomain-" + name + ".html")) {
			return new String(stream.readAllBytes(), Shared.CHARSET);
		}
	}

	private PrimaSubdomainEpisodeLister lister(String site, boolean covered) {
		return PrimaSubdomainEpisodeLister.of((uri) -> {
			asked.add(uri.toString());
			return HTML.parse(resource(site + (uri.getPath().startsWith("/snippet/") ? "-snippet" : "-show")), uri);
		}, (_) -> covered);
	}

	private static TVSeries series(URI uri) {
		TVSeries series = new TVSeries();
		series.uri(uri);
		return series;
	}

	@Test
	void listsTheEpisodesBehindTheButton() throws Exception {
		Page page = lister("cool", false).page(series(COOL), null);

		assertEquals(
			List.of(COOL.toString(), "https://cool.iprima.cz/snippet/episode/100/0/223ca82e-c0a3-4d65-ace6-3b5ac4085479"),
			asked
		);
		assertNull(page.next());
		assertEquals(2, page.episodes().size());
		Episode first = page.episodes().get(0);
		assertEquals(URI.create(COOL + "/9-epizoda"), first.uri());
		assertEquals("Představení Teamu Universe (9)", first.title());
		assertEquals(Duration.ofSeconds(130), first.duration());
		assertTrue(first.image().toString().startsWith("https://d31b9s05ygj54s.cloudfront.net/"));
		// Only the year is shown
		assertNull(first.datePublished());
	}

	@Test
	void listsTheEpisodesOfTheCarousel() throws Exception {
		Page page = lister("cnn", false).page(series(CNN), null);

		assertEquals(
			"https://cnn.iprima.cz/snippet/episode/100/0/735f6b6b-7f76-43dd-9aa8-62a938f41aeb?sort=premiereDate",
			asked.get(1)
		);
		Episode first = page.episodes().get(0);
		assertEquals(URI.create(CNN + "/byznys-18-12-v-14-40"), first.uri());
		assertEquals("BYZNYS - 19.12. v 20:40", first.title());
		assertEquals(Duration.ofSeconds(487), first.duration());
		assertEquals(OffsetDateTime.parse("2024-12-19T00:00:00+01:00"), first.datePublished());
	}

	@Test
	void aFullPageHasAnotherOne() throws Exception {
		String card = "<article><h4><a href=\"/porady/x/%d\">%d. díl</a></h4></article>";
		StringBuilder full = new StringBuilder();

		for(int i = 0; i < PrimaSubdomainEpisodeLister.PAGE_SIZE; ++i) {
			full.append(card.formatted(i, i));
		}

		var lister = PrimaSubdomainEpisodeLister.of(
			(uri) -> HTML.parse(uri.getPath().startsWith("/snippet/") ? full.toString() : resource("cool-show"), uri),
			(_) -> false
		);
		Page first = lister.page(series(COOL), null);
		Page second = lister.page(series(COOL), first.next());

		assertEquals(PrimaSubdomainEpisodeLister.PAGE_SIZE, first.next().getInt("offset"));
		assertEquals(2 * PrimaSubdomainEpisodeLister.PAGE_SIZE, second.next().getInt("offset"));
		assertEquals(1, first.episodes().get(1).number());
	}

	@Test
	void aCoveredSeriesAndOneWithoutAListHaveNothingAndKeepWhatTheyHave() throws Exception {
		Page covered = lister("cool", true).page(series(COOL), null);

		assertTrue(covered.episodes().isEmpty());
		assertTrue(covered.truncated());
		assertTrue(asked.isEmpty());

		Page none = PrimaSubdomainEpisodeLister.of((uri) -> HTML.parse("<p></p>", uri), (_) -> false)
			.page(series(COOL), null);

		assertTrue(none.episodes().isEmpty());
		assertTrue(none.truncated());
		assertNull(none.next());
	}

	@Test
	void theMainAddressHasTheSameName() {
		assertEquals(
			URI.create("https://www.iprima.cz/serialy/byznys"),
			PrimaPlusEpisodes.mainUri(URI.create(CNN + "/"))
		);
	}
}
