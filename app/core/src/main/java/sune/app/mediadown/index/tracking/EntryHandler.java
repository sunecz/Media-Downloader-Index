package sune.app.mediadown.index.tracking;

import java.time.Duration;

import sune.app.mediadown.index.archive.Archive;

/**
 * Processes the entries of one kind of a source, e.g. a sitemap or a program page.
 * <p>
 * {@link #handle(EntryContext)} fetches and must not write to the database. The returned
 * {@link Outcome}'s write runs in one transaction with the entry's guarded completion. Requests
 * inside a transaction are rejected, see {@link sune.app.mediadown.index.net.Web}.
 */
public interface EntryHandler {

	Outcome handle(EntryContext context) throws Exception;

	/** @return whether the fetched data are archived, keyed by the entry's URI */
	default boolean archives() {
		return false;
	}

	/** @return the default maximum interval of this kind's classes */
	default Duration defaultMaxInterval() {
		return Duration.ofDays(30);
	}

	/** @return the default maximum interval of the class ({@code null} if unknown) */
	default Duration defaultMaxInterval(String entryClass) {
		return defaultMaxInterval();
	}

	/** @return where to continue the entry's snapshot, {@code null} to record it anew */
	default Archive.Resume archiveResume(TrackedEntry entry) {
		return null;
	}

	/** @return a fixed interval instead of a learned one, {@code null} if learned */
	default Duration fixedInterval() {
		return null;
	}
}
