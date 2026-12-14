package sune.app.mediadown.index.program;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/** Lists the episodes of a TV series page by page. Fetches only, the handler stores the result. */
@FunctionalInterface
public interface EpisodeLister {
	
	/**
	 * @param program  the series, its {@code extra().ids} hold the source's identifiers
	 * @param position where the page is, what the previous page gave, {@code null} for the first one
	 * @throws Exception if the page failed, the position stays
	 */
	Page page(TVSeries program, JSONCollection position) throws Exception;
	
	/** @return whether the pages go from the newest episode, so a pass can stop at the known ones */
	default boolean newestFirst() {
		return false;
	}
	
	/** Reads the pages up to the last one, or the first one without a new episode if incremental. */
	default Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		Map<URI, Episode> episodes = new LinkedHashMap<>();
		boolean truncated = false;
		JSONCollection position = null;
		
		for(int pages = 1;; ++pages) {
			Page page = page(program, position);
			page.episodes().forEach((episode) -> episodes.putIfAbsent(episode.uri(), episode));
			truncated |= page.truncated();
			
			if(page.next() == null) {
				break;
			}
			
			if(pages >= EpisodePass.MAX_PAGES) {
				throw new IllegalStateException("Too many pages of " + program.uri());
			}
			
			JSONCollection next = mode == Mode.INCREMENTAL && newestFirst() && !page.hasNew(known)
				? page.nextSection()
				: page.next();
			// As kept between the claims
			position = next != null ? JSON.read(next.toString(true)) : null;
			
			if(position == null) {
				break;
			}
		}
		
		return new Listing(List.copyOf(episodes.values()), (mode == Mode.FULL || !newestFirst()) && !truncated);
	}
	
	enum Mode {
		
		/** Every episode, so the stored ones are updated and the removed ones deactivated. */
		FULL,
		/** The newest first, up to the first page of episodes that are all stored already. */
		INCREMENTAL;
	}
	
	/**
	 * @param next        where the following page is, {@code null} if this one is the last
	 * @param truncated   whether the source has older episodes that the pages do not reach
	 * @param nextSection where the next independent list of episodes is, which an incremental pass
	 *                    goes to when this page has no new episode, {@code null} if there is none
	 */
	record Page(List<Episode> episodes, JSONCollection next, boolean truncated, JSONCollection nextSection) {
		
		public Page {
			episodes = List.copyOf(Objects.requireNonNull(episodes));
		}
		
		public Page(List<Episode> episodes, JSONCollection next) {
			this(episodes, next, false, null);
		}
		
		public Page(List<Episode> episodes, JSONCollection next, boolean truncated) {
			this(episodes, next, truncated, null);
		}
		
		public Page(List<Episode> episodes, JSONCollection next, JSONCollection nextSection) {
			this(episodes, next, false, nextSection);
		}
		
		/** @return whether any of the episodes is not among the known ones, or there is none */
		public boolean hasNew(Set<URI> known) {
			return episodes.isEmpty() || episodes.stream().anyMatch((episode) -> !known.contains(episode.uri()));
		}
	}
	
	/** @param full whether the episodes are the whole series */
	record Listing(List<Episode> episodes, boolean full) {
		
		public Listing {
			episodes = List.copyOf(Objects.requireNonNull(episodes));
		}
	}
}
