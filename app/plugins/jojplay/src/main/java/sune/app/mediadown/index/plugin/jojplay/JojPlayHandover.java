package sune.app.mediadown.index.plugin.jojplay;

import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.repository.ProgramRepository.SeriesExtra;
import sune.app.mediadown.index.tracking.TrackedEntryEvent.Change;
import sune.app.mediadown.index.tracking.TrackedEntryRepository;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONObject;

/** Lets the next owners take over the videos of a deactivated series at once. */
final class JojPlayHandover {

	private static final Logger logger = LoggerFactory.getLogger(JojPlayHandover.class);

	private final ProgramRepository programs;
	private final EpisodeRepository episodes;
	private final TrackedEntryRepository entries;

	JojPlayHandover(ProgramRepository programs, EpisodeRepository episodes, TrackedEntryRepository entries) {
		this.programs = programs;
		this.episodes = episodes;
		this.entries = entries;
	}

	/** @return the series' own tag and those of its videos */
	private Set<String> tags(long programId) {
		Set<String> tags = new LinkedHashSet<>();
		var series = programs.series(programId);
		String own = series != null ? series.extra().getString("ids.tagId") : null;

		if(own != null) {
			tags.add(own);
		}

		for(JSONCollection extra : episodes.extras(programId)) {
			JSONCollection stored = extra.getCollection("seriesTags");

			if(stored == null) {
				continue;
			}

			for(var node : stored) {
				if(node instanceof JSONObject tag) {
					tags.add(tag.stringValue());
				}
			}
		}

		return tags;
	}

	void deactivated(Change change) {
		if(!JojPlayWebsite.NAME.equals(change.source()) || !ProgramEntryHandler.KIND_TV_SERIES.equals(change.kind())
				|| change.uri() == null) {
			return;
		}

		URI uri = change.uri();
		Long programId = change.refId() != null ? change.refId() : programs.idOf(uri);

		if(programId == null) {
			return;
		}

		for(SeriesExtra other : programs.activeSeriesByExtra(JojPlayWebsite.NAME, "ids.tagId", tags(programId))) {
			if(other.uri().equals(uri)) {
				continue;
			}

			URI entry = EpisodesEntryHandler.uriOf(other.uri());

			if(entries.makeDueIfActive(JojPlayWebsite.NAME, ProgramEntryHandler.KIND_EPISODES, entry)) {
				logger.info("Handing episodes over from {} to {}", uri, other.uri());
			}
		}
	}
}
