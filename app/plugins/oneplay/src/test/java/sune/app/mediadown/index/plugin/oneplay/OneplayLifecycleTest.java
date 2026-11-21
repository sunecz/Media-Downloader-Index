package sune.app.mediadown.index.plugin.oneplay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.ProgramRepository;

class OneplayLifecycleTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
	private static final OffsetDateTime FIRST_SEEN_OLD = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
	private static final OffsetDateTime FIRST_SEEN_YOUNG = OffsetDateTime.of(2026, 11, 18, 0, 0, 0, 0, ZoneOffset.UTC);

	private static final String MOVIE = ProgramEntryHandler.KIND_MOVIE;
	private static final String SERIES = ProgramEntryHandler.KIND_TV_SERIES;

	private static <T extends Program> T with(T program, String availability) {
		if(availability != null) {
			program.extra().set(OneplayLinkedDataHydrator.KEY_AVAILABILITY, availability);
		}

		return program;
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
			new OneplayLifecycle()
		);
	}

	@Test
	void classifiesProgramsThatCannotBeWatched() {
		OneplayLifecycle lifecycle = new OneplayLifecycle();
		assertEquals("movie:unavailable:old", lifecycle.classOf(MOVIE, with(new Movie(), "unavailable"), FIRST_SEEN_OLD, TODAY));
		assertEquals("movie:unavailable:young", lifecycle.classOf(MOVIE, with(new Movie(), "unavailable"), FIRST_SEEN_YOUNG, TODAY));
		assertEquals("tv_series:tv_only:old", lifecycle.classOf(SERIES, with(new TVSeries(), "tv_only"), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:no_episodes:young", lifecycle.classOf(SERIES, with(new TVSeries(), "none"), FIRST_SEEN_YOUNG, TODAY));
	}

	@Test
	void keepsDefaultClassOtherwise() {
		OneplayLifecycle lifecycle = new OneplayLifecycle();
		assertEquals("movie:old", lifecycle.classOf(MOVIE, with(new Movie(), "available"), FIRST_SEEN_OLD, TODAY));
		assertEquals("movie:old", lifecycle.classOf(MOVIE, with(new Movie(), null), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:running:old", lifecycle.classOf(SERIES, with(new TVSeries(), "vod"), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:running:old", lifecycle.classOf(SERIES, with(new TVSeries(), null), FIRST_SEEN_OLD, TODAY));
		// Series states do not apply to movies and vice versa
		assertEquals("movie:old", lifecycle.classOf(MOVIE, with(new Movie(), "tv_only"), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:running:old", lifecycle.classOf(SERIES, with(new TVSeries(), "unavailable"), FIRST_SEEN_OLD, TODAY));
	}

	@Test
	void givesLongerMaxIntervals() {
		ProgramEntryHandler handler = handler();
		assertEquals(Duration.ofDays(60), handler.defaultMaxInterval("movie:unavailable:recent"));
		assertEquals(Duration.ofDays(60), handler.defaultMaxInterval("tv_series:tv_only:old"));
		assertEquals(Duration.ofDays(180), handler.defaultMaxInterval("tv_series:no_episodes:old"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval("movie:old"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval("tv_series:running:recent"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval(null));
	}
}
