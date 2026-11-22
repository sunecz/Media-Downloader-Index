package sune.app.mediadown.index.plugin.ceskatelevize;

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

class CeskaTelevizeLifecycleTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
	private static final OffsetDateTime FIRST_SEEN_OLD = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
	private static final OffsetDateTime FIRST_SEEN_YOUNG = OffsetDateTime.of(2026, 11, 18, 0, 0, 0, 0, ZoneOffset.UTC);

	private static final String MOVIE = ProgramEntryHandler.KIND_MOVIE;
	private static final String SERIES = ProgramEntryHandler.KIND_TV_SERIES;

	private final CeskaTelevizeLifecycle lifecycle = new CeskaTelevizeLifecycle();

	private static <T extends Program> T with(T program, String availability) {
		if(availability != null) {
			program.extra().set(CeskaTelevizeLinkedDataHydrator.KEY_AVAILABILITY, availability);
		}

		return program;
	}

	@Test
	void classifiesProgramsThatCannotBePlayed() {
		assertEquals("movie:unavailable:old", lifecycle.classOf(MOVIE, with(new Movie(), "unavailable"), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:unavailable:young", lifecycle.classOf(SERIES, with(new TVSeries(), "unavailable"), FIRST_SEEN_YOUNG, TODAY));

		Movie published = with(new Movie(), "unavailable");
		published.datePublished(OffsetDateTime.of(2026, 11, 19, 0, 0, 0, 0, ZoneOffset.UTC));
		assertEquals("movie:unavailable:young", lifecycle.classOf(MOVIE, published, FIRST_SEEN_OLD, TODAY));
	}

	@Test
	void keepsDefaultClassOtherwise() {
		assertEquals("movie:old", lifecycle.classOf(MOVIE, with(new Movie(), "available"), FIRST_SEEN_OLD, TODAY));
		assertEquals("movie:old", lifecycle.classOf(MOVIE, with(new Movie(), null), FIRST_SEEN_OLD, TODAY));
		assertEquals("tv_series:running:old", lifecycle.classOf(SERIES, with(new TVSeries(), "available"), FIRST_SEEN_OLD, TODAY));
	}

	@Test
	void givesUnavailableProgramsLongerMaxIntervals() {
		ProgramEntryHandler handler = new ProgramEntryHandler(
			(uri) -> new Movie(), new ProgramRepository(null, null, null, null), lifecycle
		);

		assertEquals(Duration.ofDays(60), handler.defaultMaxInterval("movie:unavailable:recent"));
		assertEquals(Duration.ofDays(60), handler.defaultMaxInterval("tv_series:unavailable:old"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval("movie:old"));
		assertEquals(Duration.ofDays(30), handler.defaultMaxInterval(null));
	}
}
