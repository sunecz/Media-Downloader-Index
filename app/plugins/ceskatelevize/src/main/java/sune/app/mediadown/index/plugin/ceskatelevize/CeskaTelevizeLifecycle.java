package sune.app.mediadown.index.plugin.ceskatelevize;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.ProgramEntryHandler;

/**
 * Revisits programs that cannot be played less often: {@code movie:unavailable:<age>} and
 * {@code tv_series:unavailable:<age>}. Hand-set {@code class_stats} intervals take precedence.
 */
final class CeskaTelevizeLifecycle implements ProgramEntryHandler.Lifecycle {

	static final String STATE_UNAVAILABLE = "unavailable";
	static final Duration MAX_INTERVAL_UNAVAILABLE = Duration.ofDays(60);

	private static final String SUFFIX_UNAVAILABLE = ":" + STATE_UNAVAILABLE + ":";

	CeskaTelevizeLifecycle() {
	}

	private static boolean isUnavailable(Program program) {
		return CeskaTelevizeLinkedDataHydrator.AVAILABILITY_UNAVAILABLE.equals(
			program.extra().getString(CeskaTelevizeLinkedDataHydrator.KEY_AVAILABILITY)
		);
	}

	private static LocalDate published(Program program) {
		if(program instanceof TVSeries series) {
			return series.startDate();
		}

		if(program instanceof Movie movie && movie.datePublished() != null) {
			return movie.datePublished().atZoneSameInstant(ZoneOffset.UTC).toLocalDate();
		}

		return null;
	}

	@Override
	public String classOf(String kind, Program program, OffsetDateTime firstSeen, LocalDate today) {
		if(isUnavailable(program)) {
			return kind + SUFFIX_UNAVAILABLE + ProgramEntryHandler.age(published(program), firstSeen, today);
		}

		return ProgramEntryHandler.Lifecycle.super.classOf(kind, program, firstSeen, today);
	}

	@Override
	public Duration maxInterval(String entryClass) {
		return entryClass != null && entryClass.contains(SUFFIX_UNAVAILABLE) ? MAX_INTERVAL_UNAVAILABLE : null;
	}
}
