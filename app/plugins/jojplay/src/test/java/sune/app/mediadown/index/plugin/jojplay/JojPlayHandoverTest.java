package sune.app.mediadown.index.plugin.jojplay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.TrackedEntryEvent.Change;
import sune.app.mediadown.index.tracking.TrackedEntryRepository;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class JojPlayHandoverTest {

	private static final URI GONE = URI.create("https://play.joj.sk/series/gone");
	private static final URI OTHER = URI.create("https://play.joj.sk/series/other");

	private final Set<String> asked = new java.util.TreeSet<>();
	private final List<URI> due = new ArrayList<>();

	private final JojPlayHandover handover = new JojPlayHandover(
		new ProgramRepository(null, null, null, null) {

			@Override
			public TVSeries series(long id) {
				TVSeries series = new TVSeries();
				series.extra().set("ids", JSONCollection.ofObject("tagId", "own"));
				return series;
			}

			@Override
			public List<SeriesExtra> activeSeriesByExtra(String source, String path, Collection<String> values) {
				asked.addAll(values);
				return List.of(
					new SeriesExtra(GONE, 1, JSONCollection.empty()), new SeriesExtra(OTHER, 1, JSONCollection.empty())
				);
			}
		},
		new EpisodeRepository(null) {

			@Override
			public List<JSONCollection> extras(long programId) {
				return List.of(
					JSON.read("{\"seriesTags\": [\"own\", \"shared\"]}"), JSON.read("{\"ids\": {}}")
				);
			}
		},
		new TrackedEntryRepository(null) {

			@Override
			public boolean makeDueIfActive(String source, String kind, URI uri) {
				assertEquals(ProgramEntryHandler.KIND_EPISODES, kind);
				return due.add(uri);
			}
		}
	);

	@Test
	void theOtherSeriesOfItsVideosListTheirEpisodes() {
		handover.deactivated(new Change("jojplay", ProgramEntryHandler.KIND_TV_SERIES, GONE, 1L));

		assertEquals(Set.of("own", "shared"), asked);
		assertEquals(List.of(URI.create(OTHER + "#episodes")), due);
	}

	@Test
	void otherSourcesAndKindsAreLeftAlone() {
		handover.deactivated(new Change("iprima", ProgramEntryHandler.KIND_TV_SERIES, GONE, 1L));
		handover.deactivated(new Change("jojplay", ProgramEntryHandler.KIND_EPISODES, GONE, 1L));

		assertEquals(List.of(), due);
	}
}
