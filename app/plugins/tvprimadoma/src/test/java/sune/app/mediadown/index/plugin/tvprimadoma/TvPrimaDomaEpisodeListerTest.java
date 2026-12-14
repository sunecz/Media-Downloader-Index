package sune.app.mediadown.index.plugin.tvprimadoma;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.program.EpisodeLister;

class TvPrimaDomaEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://primadoma.tv/porad-297505-receptar-prima-napadu");

	private final List<URI> requested = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = TvPrimaDomaEpisodeListerTest.class.getResourceAsStream(name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private TvPrimaDomaEpisodeLister lister() throws IOException {
		String first = resource("program-page1.html"), second = resource("program-page2.html");

		return new TvPrimaDomaEpisodeLister((uri) -> {
			requested.add(uri);
			Document document = HTML.parse(uri.equals(PROGRAM) ? first : second, uri);
			// The pagination of the second page is the same, only the page numbers matter
			return document;
		});
	}

	private static TVSeries series() {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);
		series.title("Receptář prima nápadů");
		return series;
	}

	@Test
	void findsTheLastPage() throws Exception {
		assertEquals(59, TvPrimaDomaEpisodeLister.lastPage(HTML.parse(resource("program-page1.html"), PROGRAM)));
	}

	@Test
	void fullListingFollowsAllPagesAndSkipsTheMostWatched() throws Exception {
		EpisodeLister.Listing listing = lister().list(series(), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(59, requested.size());
		assertEquals(URI.create(PROGRAM + "?page=59"), requested.get(58));
		assertTrue(listing.full());
		// Page 1: 5 newest + 20 others, the 4 most watched are listed elsewhere. The other pages repeat page 2.
		assertEquals(5 + 20 + 20, listing.episodes().size());
	}

	@Test
	void episodesHaveTheirFields() throws Exception {
		Episode first = lister().list(series(), null, EpisodeLister.Mode.FULL, Set.of()).episodes().get(0);

		assertEquals(URI.create("https://primadoma.tv/video-398971-moderni-chov-slepic"), first.uri());
		assertEquals(Duration.ofMinutes(3).plusSeconds(42), first.duration());
		assertEquals(EpisodeAvailability.FREE, first.availability());
		assertNull(first.season());
		assertNull(first.number());
		assertTrue(first.image() != null);
		assertEquals("398971", first.extra().getString("ids.id"));
	}

	@Test
	void incrementalListingStopsAtTheFirstPageOfKnownEpisodes() throws Exception {
		TvPrimaDomaEpisodeLister lister = lister();
		Set<URI> known = Set.copyOf(
			lister.list(series(), null, EpisodeLister.Mode.FULL, Set.of()).episodes().stream().map(Episode::uri).toList()
		);
		requested.clear();

		EpisodeLister.Listing listing = lister.list(series(), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertEquals(List.of(PROGRAM), requested);
		assertFalse(listing.full());
	}

	@Test
	void durationsHaveMinutesOrHours() {
		assertEquals(Duration.ofSeconds(222), TvPrimaDomaEpisodeLister.duration("03:42"));
		assertEquals(Duration.ofHours(1).plusMinutes(2).plusSeconds(10), TvPrimaDomaEpisodeLister.duration("1:02:10"));
		assertNull(TvPrimaDomaEpisodeLister.duration("live"));
	}
}
