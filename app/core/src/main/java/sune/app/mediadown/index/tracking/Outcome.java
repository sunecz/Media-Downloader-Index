package sune.app.mediadown.index.tracking;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.function.Supplier;

import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * The result of {@link EntryHandler#handle(EntryContext)}.
 *
 * @param entryClass       the entry's new class, {@code null} to keep it
 * @param expectedChangeAt the next announced change, {@code null} if none
 * @param write            the database writes, run in one transaction with the entry's completion
 * @param state            the entry's new state, {@code null} to keep it
 */
public final record Outcome(
	Status status,
	String entryClass,
	OffsetDateTime expectedChangeAt,
	Write write,
	StateChange state
) {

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
		return new Outcome(Status.OK, entryClass, expectedChangeAt, write, null);
	}

	/** The data could not be obtained, e.g. a 404, retried with a backoff. */
	public static Outcome inaccessible(Write write) {
		return new Outcome(Status.INACCESSIBLE, null, null, write, null);
	}

	/** Processed in part, the entry continues at once with the given state, without being counted. */
	public static Outcome more(String entryClass, Supplier<JSONCollection> state, Write write) {
		return new Outcome(Status.MORE, entryClass, null, write, new StateChange(state));
	}

	/** @return the outcome with the entry's new state, {@code null} clears it */
	public Outcome withState(Supplier<JSONCollection> state) {
		return new Outcome(status, entryClass, expectedChangeAt, write, new StateChange(state));
	}

	/** @return whether the data were obtained, in full or in part */
	public boolean isOk() {
		return status != Status.INACCESSIBLE;
	}

	public boolean isMore() {
		return status == Status.MORE;
	}

	/** @param supplier the state, taken after the write, so that it can depend on it, {@code null} clears it */
	public static final record StateChange(Supplier<JSONCollection> supplier) {

		public JSONCollection value() {
			return supplier != null ? supplier.get() : null;
		}
	}

	public static enum Status {

		OK, MORE, INACCESSIBLE;
	}

	@FunctionalInterface
	public static interface Write {

		/** @return whether the data changed */
		boolean apply(EntryContext context) throws Exception;
	}
}
