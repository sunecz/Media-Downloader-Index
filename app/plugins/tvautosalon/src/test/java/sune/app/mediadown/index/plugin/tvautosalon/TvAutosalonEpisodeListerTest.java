package sune.app.mediadown.index.plugin.tvautosalon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

class TvAutosalonEpisodeListerTest {

	private static final URI PROGRAM = URI.create("https://autosalon.tv/epizody");

	private final List<URI> requested = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = TvAutosalonEpisodeListerTest.class.getResourceAsStream(name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private TvAutosalonEpisodeLister lister() throws IOException {
		String page = resource("epizody.html");

		return new TvAutosalonEpisodeLister((uri) -> {
			requested.add(uri);
			return HTML.parse(page, uri);
		});
	}

	private static TVSeries series() {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);
		return series;
	}

	@Test
	void fullListingVisitsEverySeason() throws Exception {
		EpisodeLister.Listing listing = lister().list(series(), null, EpisodeLister.Mode.FULL, Set.of());

		assertEquals(11, requested.size());
		assertEquals(URI.create("https://autosalon.tv/epizody/2017"), requested.get(10));
		assertEquals(12, listing.episodes().size());
		assertTrue(listing.full());
	}

	@Test
	void episodesHaveTheirSeasonNumberAndDate() throws Exception {
		Episode first = lister().list(series(), null, EpisodeLister.Mode.FULL, Set.of()).episodes().get(0);

		assertEquals(URI.create("https://autosalon.tv/epizody/2026/autosalon-49"), first.uri());
		assertEquals("Autosalon 49", first.title());
		assertEquals(2026, first.season());
		assertEquals(49, first.number());
		assertEquals("2026-12-09", first.datePublished().toLocalDate().toString());
		assertEquals(EpisodeAvailability.FREE, first.availability());
		assertTrue(first.description().startsWith("Testy Subaru Solterra"));
		assertTrue(first.image() != null);
	}

	@Test
	void incrementalListingStopsAtTheFirstKnownPage() throws Exception {
		TvAutosalonEpisodeLister lister = lister();
		Set<URI> known = Set.copyOf(
			lister.list(series(), null, EpisodeLister.Mode.FULL, Set.of()).episodes().stream().map(Episode::uri).toList()
		);
		requested.clear();

		EpisodeLister.Listing listing = lister.list(series(), null, EpisodeLister.Mode.INCREMENTAL, known);

		assertEquals(List.of(PROGRAM, URI.create("https://autosalon.tv/epizody/2026")), requested);
		assertFalse(listing.full());
	}

	@Test
	void numbersAreReadFromTheTitle() {
		assertEquals(49, TvAutosalonEpisodeLister.number("Autosalon 49"));
		assertEquals(3, TvAutosalonEpisodeLister.number("Autosalon 2019 - Praha, 3. díl"));
		assertNull(TvAutosalonEpisodeLister.number("Speciál o autech"));
	}
}
