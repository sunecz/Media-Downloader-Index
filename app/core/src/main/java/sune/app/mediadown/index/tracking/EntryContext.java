package sune.app.mediadown.index.tracking;

import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/** What a handler gets to process an entry. */
public interface EntryContext {

	TrackedEntry entry();

	ExtractionMode mode();

	/** Listing of the entry's children, e.g. a sitemap's URLs. Only in a write. */
	Discovery discovery();

	/** Links the entry to its entity, e.g. a program's ID. Only in a write. */
	void linkRef(long refId);

	/** Synchronizes the children of a listing entry, e.g. a sitemap. */
	public static interface Discovery {

		/**
		 * Makes the URLs the entry's children: new ones are inserted due now, reappearing inactive
		 * ones are reactivated, unlisted active ones become inactive, announced as
		 * {@link TrackedEntryEvent}s in the same transaction. A changed version is a hint, see
		 * {@link RevisitPolicy#hintDue(double, double, double)}.
		 *
		 * @throws IllegalStateException if {@code children} is empty while some are active
		 */
		Result sync(String childKind, List<Listed> children) throws Exception;
	}

	/**
	 * A child in a listing.
	 *
	 * @param version   the change signal, opaque (e.g. a hash, a lastmod), {@code null} if none
	 * @param changedAt when the child changed, {@code null} if unknown
	 */
	public static final record Listed(URI uri, String version, OffsetDateTime changedAt) {

		public Listed {
			Objects.requireNonNull(uri);
		}

		public static Listed of(URI uri) {
			return new Listed(uri, null, null);
		}

		/** @return the child whose version is the timestamp, see {@link #timestampVersion} */
		public static Listed ofTimestamp(URI uri, OffsetDateTime lastmod) {
			return lastmod == null ? of(uri) : new Listed(uri, timestampVersion(lastmod), lastmod);
		}

		/** @return the canonical timestamp version: epoch microseconds, as in the migration */
		public static String timestampVersion(OffsetDateTime timestamp) {
			return Long.toString(ChronoUnit.MICROS.between(Instant.EPOCH, timestamp.toInstant()));
		}
	}

	public static final record Result(int inserted, int reactivated, int hinted, int deactivated) {

		public boolean changed() {
			return inserted + reactivated + hinted + deactivated > 0;
		}
	}
}
