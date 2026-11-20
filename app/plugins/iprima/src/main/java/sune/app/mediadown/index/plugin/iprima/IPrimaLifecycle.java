package sune.app.mediadown.index.plugin.iprima;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Series without episodes are {@code tv_series:no_episodes:<age>}, revisited rarely. Hand-set
 * {@code class_stats} intervals, of the class or the {@code tv_series} kind, take precedence.
 */
final class IPrimaLifecycle implements ProgramEntryHandler.Lifecycle {

	static final String STATE_NO_EPISODES = "no_episodes";
	static final Duration MAX_INTERVAL_NO_EPISODES = Duration.ofDays(180);

	private static final String PREFIX_NO_EPISODES = ProgramEntryHandler.KIND_TV_SERIES + ":" + STATE_NO_EPISODES + ":";

	IPrimaLifecycle() {
	}

	private static boolean hasNoEpisodes(Program program) {
		JSONObject flag = program.extra().getObject(IPrimaLinkedDataHydrator.KEY_HAS_EPISODES);
		return flag != null && flag.type() == JSONType.BOOLEAN && !flag.booleanValue();
	}

	@Override
	public String classOf(String kind, Program program, OffsetDateTime firstSeen, LocalDate today) {
		if(program instanceof TVSeries series && hasNoEpisodes(series)) {
			return kind + ":" + STATE_NO_EPISODES + ":" + ProgramEntryHandler.age(series.startDate(), firstSeen, today);
		}

		return ProgramEntryHandler.Lifecycle.super.classOf(kind, program, firstSeen, today);
	}

	@Override
	public Duration maxInterval(String entryClass) {
		return entryClass.startsWith(PREFIX_NO_EPISODES) ? MAX_INTERVAL_NO_EPISODES : null;
	}
}
