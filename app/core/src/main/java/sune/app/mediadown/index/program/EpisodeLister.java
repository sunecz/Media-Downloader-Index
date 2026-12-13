package sune.app.mediadown.index.program;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.tracking.EntryContext;

/** Lists the episodes of a TV series. Fetches only, the handler stores the result. */
@FunctionalInterface
public interface EpisodeLister {
	
	/**
	 * @param program the hydrated series, its {@code extra().ids} hold the source's identifiers
	 * @param mode    listers that cannot page incrementally ignore it and list everything
	 * @param known   URIs of the stored active episodes
	 * @throws Exception if the listing failed, the stored episodes are then kept
	 */
	Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception;
	
	enum Mode {
		
		/** Every episode, so the stored ones are updated and the removed ones deactivated. */
		FULL,
		/** The newest first, up to the first page of episodes that are all stored already. */
		INCREMENTAL;
	}
	
	/** @param full whether the episodes are the whole series */
	record Listing(List<Episode> episodes, boolean full) {
		
		public Listing {
			episodes = List.copyOf(Objects.requireNonNull(episodes));
		}
	}
}
