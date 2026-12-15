package sune.app.mediadown.index.program;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import sune.app.mediadown.index.entity.Episode;

/** Season of the episodes of a show that states none. */
final class EpisodeSeasons {
	
	static final String ASSUMED = "seasonAssumed";
	
	private EpisodeSeasons() {
	}
	
	/**
	 * Gives the numbered episodes season 1, if neither they nor the earlier ones of the show state a
	 * season. Numbers that repeat tell of seasons the source does not name, so nothing is assumed.
	 * @param stated whether an earlier slice of the pass has stated a season
	 * @return whether a season has been stated by now
	 */
	static boolean assume(List<Episode> listed, boolean stated) {
		if(stated || listed.stream().anyMatch((e) -> e.season() != null)) {
			return true;
		}
		
		Set<Integer> numbers = new HashSet<>();
		
		for(Episode episode : listed) {
			if(episode.number() != null && !numbers.add(episode.number())) {
				return false;
			}
		}
		
		for(Episode episode : listed) {
			if(episode.number() != null) {
				episode.season(1);
				episode.extra().set(ASSUMED, true);
			}
		}
		
		return false;
	}
}
