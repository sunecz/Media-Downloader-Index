package sune.app.mediadown.index.plugin.iprima;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.ProgramRepository;

class IPrimaLifecycleTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
	private static final OffsetDateTime FIRST_SEEN_OLD = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
	private static final OffsetDateTime FIRST_SEEN_YOUNG = OffsetDateTime.of(2026, 11, 18, 0, 0, 0, 0, ZoneOffset.UTC);

	private static final String KIND = ProgramEntryHandler.KIND_TV_SERIES;

	private static TVSeries series(Boolean hasEpisodes) {
		TVSeries series = new TVSeries();

		if(hasEpisodes != null) {
			series.extra().set(IPrimaLinkedDataHydrator.KEY_HAS_EPISODES, hasEpisodes.booleanValue());
		}

		return series;
	}

	private static ProgramEntryHandler handler() {
		return new ProgramEntryHandler(
			new sune.app.mediadown.index.util.LinkedDataHydrator() {

				@Override
				public <T> T hydrate(T object) {
					return object;
				}
			},
			TVSeries::new,
			new ProgramRepository(null, null, null, null),
			new IPrimaLifecycle()
		);
	}

	@Test
	void classifiesSeriesWithoutEpisodes() {
		IPrimaLifecycle lifecycle = new IPrimaLifecycle();
		assertEquals("tv_series:no_episodes:old", lifecycle.classOf(KIND, series(false), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:no_episodes:young", lifecycle.classOf(KIND, series(false), FIRST_SEEN_YOUNG, TODAY));
	}

	@Test
	void keepsDefaultClassOtherwise() {
		IPrimaLifecycle lifecycle = new IPrimaLifecycle();
		assertEquals("tv_series:running:old", lifecycle.classOf(KIND, series(true), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:running:old", lifecycle.classOf(KIND, series(null), FIRST_SEEN_OLD, TODAY));

		Movie movie = new Movie();
		movie.extra().set(IPrimaLinkedDataHydrator.KEY_HAS_EPISODES, false);
		assertEquals("movie:old", lifecycle.classOf(ProgramEntryHandler.KIND_MOVIE, movie, FIRST_SEEN_OLD, TODAY));
	}

	@Test
	void givesSeriesWithoutEpisodesLongMaxInterval() {
		ProgramEntryHandler handler = handler();
		assertEquals(Duration.ofDays(180), handler.defaultMaxInterval("tv_series:no_episodes:recent"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval("tv_series:running:recent"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval("tv_series"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval(null));
	}
}
