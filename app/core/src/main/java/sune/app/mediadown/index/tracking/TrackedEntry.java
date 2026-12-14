package sune.app.mediadown.index.tracking;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Objects;

import sune.app.mediadown.index.tracking.RevisitPolicy.Stats;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * A claimed row of {@code tracked_entry}.
 *
 * @param source           the source's name
 * @param uri              {@code null} for entries without one (maintenance)
 * @param refId            the entity the entry is about, e.g. a program's ID
 * @param parentId         the entry that listed this one
 * @param entryClass       the class the priors and the maximum interval come from
 * @param token            {@code scheduled_at} set by the claim, guards the completion
 * @param lastFetchedAt    {@code null} if never fetched
 * @param lastObservedAt   the last fetch the learning counted
 * @param attempts         claims since the last success
 * @param failCount        consecutive failures
 * @param expectedChangeAt the announced change, {@code null} if none
 * @param payload          given by the listing
 * @param state            the handler's own resumable state, {@code null} if none
 */
public final record TrackedEntry(
	long id,
	short sourceId,
	String source,
	String kind,
	URI uri,
	Long refId,
	Long parentId,
	String entryClass,
	OffsetDateTime token,
	OffsetDateTime lastFetchedAt,
	OffsetDateTime lastObservedAt,
	OffsetDateTime firstSeenAt,
	int attempts,
	int failCount,
	Stats stats,
	boolean hintPending,
	OffsetDateTime expectedChangeAt,
	Payload payload,
	JSONCollection state
) {

	public TrackedEntry {
		payload = payload == null ? Payload.EMPTY : payload;
		Objects.requireNonNull(source);
		Objects.requireNonNull(kind);
		Objects.requireNonNull(entryClass);
		Objects.requireNonNull(token);
		Objects.requireNonNull(firstSeenAt);
		Objects.requireNonNull(stats);
	}

	public boolean isFirstFetch() {
		return lastFetchedAt == null;
	}

	@Override
	public String toString() {
		return source + "/" + kind + "#" + id + (uri != null ? " " + uri : "");
	}
}
