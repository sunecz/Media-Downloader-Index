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

	/** The listing's payload, empty if none. */
	default Payload payload() {
		return entry().payload();
	}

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
		 * {@link RevisitPolicy#hintDue(double, double, double)}. A changed payload pulls an idle child
		 * in, but is not a hint.
		 *
		 * @throws IllegalStateException if {@code children} is empty while some are active
		 */
		Result sync(String childKind, List<Listed> children) throws Exception;

		/**
		 * Creates the child entry if missing, due now. It is not tied to the listing, so it is never
		 * removed by {@link #sync}.
		 *
		 * @param refId the entity the child is about, e.g. a program's ID
		 * @return whether the child was created
		 */
		boolean ensure(String childKind, URI uri, String entryClass, Long refId);

		/**
		 * Activates or deactivates the child entry, if it exists. An activated one starts from the
		 * beginning, due now, a deactivated one loses its state.
		 *
		 * @return whether the entry changed
		 */
		boolean setActive(String childKind, URI uri, boolean active);
	}

	/**
	 * A child in a listing.
	 *
	 * @param version   the change signal, opaque (e.g. a hash, a lastmod), {@code null} if none
	 * @param changedAt when the child changed, {@code null} if unknown
	 * @param payload   given to the child's handler
	 */
	public static final record Listed(URI uri, String version, OffsetDateTime changedAt, Payload payload) {

		public Listed {
			Objects.requireNonNull(uri);
			payload = payload == null ? Payload.EMPTY : payload;
		}

		public Listed(URI uri, String version, OffsetDateTime changedAt) {
			this(uri, version, changedAt, Payload.EMPTY);
		}

		public static Listed of(URI uri) {
			return new Listed(uri, null, null);
		}

		public Listed withUri(URI uri) {
			return new Listed(uri, version, changedAt, payload);
		}

		public Listed withPayload(Payload payload) {
			return new Listed(uri, version, changedAt, payload);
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

	/** @param updated children whose payload changed */
	public static final record Result(int inserted, int reactivated, int hinted, int deactivated, int updated) {

		public boolean changed() {
			return inserted + reactivated + hinted + deactivated + updated > 0;
		}
	}
}
