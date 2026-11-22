package sune.app.mediadown.index.tracking;

import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * The result of {@link EntryHandler#handle(EntryContext)}.
 *
 * @param entryClass       the entry's new class, {@code null} to keep it
 * @param expectedChangeAt the next announced change, {@code null} if none
 * @param write            the database writes, run in one transaction with the entry's completion
 */
public final record Outcome(Status status, String entryClass, OffsetDateTime expectedChangeAt, Write write) {

	public Outcome {
		Objects.requireNonNull(status);
		Objects.requireNonNull(write);
	}

	/** Processed, the next fetch is planned from what was learned. */
	public static Outcome ok(String entryClass, Write write) {
		return ok(entryClass, null, write);
	}

	/** As {@link #ok(String, Write)}, with the next announced change. */
	public static Outcome ok(String entryClass, OffsetDateTime expectedChangeAt, Write write) {
		return new Outcome(Status.OK, entryClass, expectedChangeAt, write);
	}

	/** The data could not be obtained, e.g. a 404, retried with a backoff. */
	public static Outcome inaccessible(Write write) {
		return new Outcome(Status.INACCESSIBLE, null, null, write);
	}

	public boolean isOk() {
		return status == Status.OK;
	}

	public static enum Status {

		OK, INACCESSIBLE;
	}

	@FunctionalInterface
	public static interface Write {

		/** @return whether the data changed */
		boolean apply(EntryContext context) throws Exception;
	}
}
