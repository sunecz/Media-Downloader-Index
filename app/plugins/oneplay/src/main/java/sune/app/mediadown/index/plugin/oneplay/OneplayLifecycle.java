package sune.app.mediadown.index.plugin.oneplay;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.ProgramEntryHandler;

/**
 * Revisits programs that cannot be watched less often: {@code movie:unavailable:<age>},
 * {@code tv_series:tv_only:<age>} and {@code tv_series:no_episodes:<age>}. Hand-set
 * {@code class_stats} intervals take precedence.
 */
final class OneplayLifecycle implements ProgramEntryHandler.Lifecycle {

	static final String STATE_UNAVAILABLE = "unavailable";
	static final String STATE_TV_ONLY = "tv_only";
	static final String STATE_NO_EPISODES = "no_episodes";

	static final Duration MAX_INTERVAL_UNAVAILABLE = Duration.ofDays(60);
	static final Duration MAX_INTERVAL_TV_ONLY = Duration.ofDays(60);
	static final Duration MAX_INTERVAL_NO_EPISODES = Duration.ofDays(180);

	private static final String PREFIX_UNAVAILABLE = ProgramEntryHandler.KIND_MOVIE + ":" + STATE_UNAVAILABLE + ":";
	private static final String PREFIX_TV_ONLY = ProgramEntryHandler.KIND_TV_SERIES + ":" + STATE_TV_ONLY + ":";
	private static final String PREFIX_NO_EPISODES = ProgramEntryHandler.KIND_TV_SERIES + ":" + STATE_NO_EPISODES + ":";

	OneplayLifecycle() {
	}

	private static String state(Program program) {
		String availability = program.extra().getString(OneplayLinkedDataHydrator.KEY_AVAILABILITY);

		if(availability == null) {
			return null;
		}

		if(program instanceof Movie) {
			return OneplayLinkedDataHydrator.AVAILABILITY_UNAVAILABLE.equals(availability) ? STATE_UNAVAILABLE : null;
		}

		if(program instanceof TVSeries) {
			switch(availability) {
				case OneplayLinkedDataHydrator.AVAILABILITY_TV_ONLY: return STATE_TV_ONLY;
				case OneplayLinkedDataHydrator.AVAILABILITY_NONE: return STATE_NO_EPISODES;
				default: return null;
			}
		}

		return null;
	}

	@Override
	public String classOf(String kind, Program program, OffsetDateTime firstSeen, LocalDate today) {
		String state = state(program);

		if(state != null) {
			LocalDate published = program instanceof TVSeries ? ((TVSeries) program).startDate() : null;
			return kind + ":" + state + ":" + ProgramEntryHandler.age(published, firstSeen, today);
		}

		return ProgramEntryHandler.Lifecycle.super.classOf(kind, program, firstSeen, today);
	}

	@Override
	public Duration maxInterval(String entryClass) {
		if(entryClass == null) {
			return null;
		}

		if(entryClass.startsWith(PREFIX_UNAVAILABLE)) return MAX_INTERVAL_UNAVAILABLE;
		if(entryClass.startsWith(PREFIX_TV_ONLY)) return MAX_INTERVAL_TV_ONLY;
		if(entryClass.startsWith(PREFIX_NO_EPISODES)) return MAX_INTERVAL_NO_EPISODES;
		return null;
	}
}
