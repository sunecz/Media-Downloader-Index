package sune.app.mediadown.index.program;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.repository.ProgramRepository;

class ProgramLifecycleTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
	private static final OffsetDateTime FIRST_SEEN_OLD = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
	private static final OffsetDateTime FIRST_SEEN_YOUNG = OffsetDateTime.of(2026, 11, 18, 0, 0, 0, 0, ZoneOffset.UTC);

	private static final String MOVIE = ProgramEntryHandler.KIND_MOVIE;
	private static final String SERIES = ProgramEntryHandler.KIND_TV_SERIES;

	private final ProgramEntryHandler.Lifecycle lifecycle = ProgramEntryHandler.Lifecycle.DEFAULT;

	private static <T extends Program> T with(T program, ProgramAvailability availability) {
		program.availability(availability);
		return program;
	}

	@Test
	void classifiesProgramsThatCannotBeWatchedOnDemand() {
		assertEquals("movie:unavailable:old", lifecycle.classOf(MOVIE, with(new Movie(), ProgramAvailability.UNAVAILABLE), FIRST_SEEN_OLD, TODAY));
		assertEquals("movie:epg:young", lifecycle.classOf(MOVIE, with(new Movie(), ProgramAvailability.EPG), FIRST_SEEN_YOUNG, TODAY));
		assertEquals("tv_series:epg:old", lifecycle.classOf(SERIES, with(new TVSeries(), ProgramAvailability.EPG), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:unavailable:young", lifecycle.classOf(SERIES, with(new TVSeries(), ProgramAvailability.UNAVAILABLE), FIRST_SEEN_YOUNG, TODAY));
	}

	@Test
	void agesFromThePublicationDate() {
		Movie movie = with(new Movie(), ProgramAvailability.UNAVAILABLE);
		movie.datePublished(OffsetDateTime.of(2026, 11, 19, 0, 0, 0, 0, ZoneOffset.UTC));
		assertEquals("movie:unavailable:young", lifecycle.classOf(MOVIE, movie, FIRST_SEEN_OLD, TODAY));

		TVSeries series = with(new TVSeries(), ProgramAvailability.EPG);
		series.startDate(LocalDate.of(2026, 10, 1));
		assertEquals("tv_series:epg:recent", lifecycle.classOf(SERIES, series, FIRST_SEEN_YOUNG, TODAY));
	}

	@Test
	void keepsTheRunningClassesOtherwise() {
		assertEquals("movie:old", lifecycle.classOf(MOVIE, with(new Movie(), ProgramAvailability.VOD), FIRST_SEEN_OLD, TODAY));
		assertEquals("movie:old", lifecycle.classOf(MOVIE, with(new Movie(), null), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:running:old", lifecycle.classOf(SERIES, with(new TVSeries(), ProgramAvailability.VOD), FIRST_SEEN_OLD, TODAY));

		TVSeries ended = with(new TVSeries(), null);
		ended.endDate(LocalDate.of(2026, 1, 1));
		assertEquals("tv_series:ended:old", lifecycle.classOf(SERIES, ended, FIRST_SEEN_OLD, TODAY));
	}

	@Test
	void revisitsProgramsThatCannotBeWatchedOnDemandAtMostEvery60Days() {
		ProgramEntryHandler handler = new ProgramEntryHandler((uri) -> new Movie(), new ProgramRepository(null, null, null, null));

		assertEquals(Duration.ofDays(60), handler.defaultMaxInterval("movie:unavailable:recent"));
		assertEquals(Duration.ofDays(60), handler.defaultMaxInterval("tv_series:epg:old"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval("movie:old"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval("tv_series:running:young"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval(null));
	}
}
