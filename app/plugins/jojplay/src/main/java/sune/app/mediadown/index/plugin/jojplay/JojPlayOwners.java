package sune.app.mediadown.index.plugin.jojplay;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import sune.app.mediadown.index.repository.ProgramRepository.SeriesExtra;

/**
 * Picks the owner of a video of several series, e.g. of a show and of its season's page: the most
 * seasons, then the oldest, then the lowest ID.
 */
final class JojPlayOwners {

	/** Finds the active series of the tags. */
	@FunctionalInterface
	interface Series {

		List<SeriesExtra> withTags(Collection<String> tagIds);
	}

	private static final Comparator<SeriesExtra> RANK = Comparator
		.comparing((SeriesExtra series) -> seasons(series), Comparator.reverseOrder())
		.thenComparing((series) -> created(series))
		.thenComparing((series) -> Firestore.id(series.uri().getPath()));

	private JojPlayOwners() {
	}

	private static int seasons(SeriesExtra series) {
		return series.numberOfSeasons() != null ? series.numberOfSeasons() : 0;
	}

	private static Instant created(SeriesExtra series) {
		String created = series.extra().getString("created");

		if(created == null) {
			return Instant.MAX;
		}

		try {
			return OffsetDateTime.parse(created).toInstant();
		} catch(DateTimeParseException ex) {
			return Instant.MAX;
		}
	}

	static SeriesExtra of(Collection<SeriesExtra> series) {
		return series.stream().min(RANK).orElse(null);
	}
}
