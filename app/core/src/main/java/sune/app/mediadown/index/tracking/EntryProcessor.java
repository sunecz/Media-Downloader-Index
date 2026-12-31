package sune.app.mediadown.index.tracking;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.tracking.RevisitPolicy.Limits;
import sune.app.mediadown.index.tracking.RevisitPolicy.Priors;
import sune.app.mediadown.index.tracking.RevisitPolicy.Stats;
import sune.app.mediadown.index.util.Transactions;

/**
 * Processes single entries: runs the handler, then its write and the token-guarded completion in
 * one transaction, rolled back if the lease was lost. The archive snapshot is saved only after the
 * commit.
 */
@Component
public class EntryProcessor {

	private static final Logger logger = LoggerFactory.getLogger(EntryProcessor.class);

	/** Claims without a completion (e.g. a crashed worker) before giving up. */
	public static final int MAX_ATTEMPTS = 5;

	private final EntryHandlers handlers;
	private final MaintenanceHandler maintenance;
	private final TrackedEntryRepository entries;
	private final Transactions transactions;
	private final TrackedEntryEvents events;

	public EntryProcessor(
		EntryHandlers handlers,
		MaintenanceHandler maintenance,
		TrackedEntryRepository entries,
		Transactions transactions,
		TrackedEntryEvents events
	) {
		this.handlers = handlers;
		this.maintenance = maintenance;
		this.entries = entries;
		this.transactions = transactions;
		this.events = events;
	}

	public EntryHandler handlerOf(TrackedEntry entry) {
		return TrackedEntryRepository.KIND_MAINTENANCE.equals(entry.kind())
			? maintenance
			: handlers.handler(entry.source(), entry.kind());
	}

	private Limits limits(TrackedEntry entry, EntryHandler handler, SourceSettings settings, String entryClass) {
		Duration defaultMax = handler != null ? handler.defaultMaxInterval(entryClass) : Duration.ofDays(30);
		return settings.limits(entryClass, entry.kind(), defaultMax);
	}

	/** Fails the entry, guarded by its token. Never throws. */
	private void fail(TrackedEntry entry, EntryHandler handler, SourceSettings settings) {
		try {
			Limits limits = limits(entry, handler, settings, entry.entryClass());
			Duration backoff = RevisitPolicy.backoff(entry.failCount() + 1, limits);

			if(!transactions.doTransaction(() -> entries.fail(entry, backoff))) {
				logger.info("Lease lost, failure not recorded: {}", entry);
			}
		} catch(Exception ex) {
			logger.error("Failed to record the failure of {}", entry, ex);
		}
	}

	private boolean complete(
		TrackedEntry entry,
		EntryHandler handler,
		SourceSettings settings,
		Outcome outcome,
		boolean changed,
		Long refId
	) {
		// Database time of the claim: the token is its now plus the lease
		OffsetDateTime claimedAt = entry.token().minus(TrackedEntryRepository.LEASE);
		OffsetDateTime expected = entry.expectedChangeAt();
		OffsetDateTime next = outcome.expectedChangeAt();

		if(next != null && !next.isAfter(claimedAt)) {
			next = null;
		}

		// No change yet in the window: retry, the window counts as one observation
		if(!changed && !entry.isFirstFetch() && RevisitPolicy.inExpectedChangeWindow(expected, claimedAt)) {
			Duration gap = capped(RevisitPolicy.expectedChangeRetry(expected, claimedAt), next, claimedAt);
			return entries.defer(entry, gap, outcome.state());
		}

		String entryClass = outcome.entryClass() != null ? outcome.entryClass() : entry.entryClass();
		Duration fixed = handler.fixedInterval();

		if(fixed != null) {
			return entries.complete(
				entry, capped(fixed, next, claimedAt), entryClass, refId, entry.stats(), false, next, outcome.state()
			);
		}

		Limits limits = limits(entry, handler, settings, entryClass);
		Priors priors = settings.priors(entryClass, entry.kind());
		Stats stats = entry.stats();

		if(!entry.isFirstFetch()) {
			OffsetDateTime observedAt = entry.lastObservedAt() != null ? entry.lastObservedAt() : entry.lastFetchedAt();
			Duration elapsed = Duration.between(observedAt, claimedAt);
			Duration maxCounted = RevisitPolicy.effectiveMax(limits.iMax(), limits.s());
			double missWeight = settings.hintMissWeight(entryClass, entry.kind());
			stats = RevisitPolicy.observe(
				stats, priors, missWeight, changed, entry.hintPending(), elapsed, maxCounted
			);
		}

		double lambda = RevisitPolicy.lambda(stats, priors);
		Duration interval = RevisitPolicy.interval(lambda, limits, ThreadLocalRandom.current().nextDouble());
		return entries.complete(
			entry, capped(interval, next, claimedAt), entryClass, refId, stats, entry.hintPending(), next,
			outcome.state()
		);
	}

	/** @return the interval, capped to just after {@code next} */
	private static Duration capped(Duration interval, OffsetDateTime next, OffsetDateTime at) {
		if(next == null) {
			return interval;
		}

		Duration untilNext = Duration.between(at, next).plus(RevisitPolicy.EXPECTED_CHANGE_DELAY);
		return untilNext.compareTo(interval) < 0 ? untilNext : interval;
	}

	/** Processes a claimed entry. */
	public Result process(TrackedEntry entry, SourceSettings settings) {
		EntryHandler handler = handlerOf(entry);

		if(handler == null) {
			logger.error("No handler of {}/{}: {}", entry.source(), entry.kind(), entry);
			fail(entry, null, settings);
			return Result.FAILED;
		}

		if(entry.attempts() > MAX_ATTEMPTS) {
			logger.error("Given up after {} unfinished attempts: {}", entry.attempts() - 1, entry);
			fail(entry, handler, settings);
			return Result.FAILED;
		}

		Context context = new Context(entry, ExtractionMode.NORMAL, settings);

		try(Archive.Scope _ = handler.archives() && entry.uri() != null ? Archive.record(entry.uri(), handler.archiveResume(entry)) : null) {
			Outcome outcome = Objects.requireNonNull(handler.handle(context), "outcome");

			boolean ok = transactions.doTransaction(() -> {
				context.writing = true;

				try {
					boolean changed = outcome.write().apply(context);
					boolean updated = outcome.isMore()
						? entries.continueLater(entry, outcome.state())
						: outcome.isOk()
						? complete(entry, handler, settings, outcome, changed, context.refId)
						: entries.fail(entry, RevisitPolicy.backoff(
							entry.failCount() + 1, limits(entry, handler, settings, entry.entryClass())
						));

					if(!updated) {
						throw new LostLeaseException();
					}

					return outcome.isOk();
				} finally {
					context.writing = false;
				}
			});

			if(!ok) {
				logger.warn("Inaccessible: {}", entry);
				return Result.FAILED;
			}

			Archive.markSucceeded();
			return Result.DONE;
		} catch(LostLeaseException ex) {
			logger.info("Lease lost or deactivated, rolled back: {}", entry);
			return Result.LOST;
		} catch(InterruptedException ex) {
			Thread.currentThread().interrupt();
			return Result.LOST; // The lease expires
		} catch(Exception ex) {
			logger.warn("Failed: {}", entry, ex);
			fail(entry, handler, settings);
			return Result.FAILED;
		}
	}

	/**
	 * Re-extracts an archived entry from its snapshot, without requests. Never touches the entry,
	 * nor marks anything inaccessible or inactive.
	 *
	 * @return {@code false} e.g. without a snapshot
	 */
	public boolean reindex(TrackedEntry entry) {
		EntryHandler handler = handlerOf(entry);

		if(handler == null || !handler.archives() || entry.uri() == null) {
			return false;
		}

		Context context = new Context(entry, ExtractionMode.REINDEX, null);

		try(Archive.Scope scope = Archive.replay(entry.uri())) {
			if(scope == null) {
				logger.info("No snapshot, skipped: {}", entry);
				return false;
			}

			Outcome outcome = handler.handle(context);

			if(!outcome.isOk()) {
				logger.warn("Re-index keeps the sync state, not marked inaccessible: {}", entry);
				return false;
			}

			transactions.doTransaction(() -> {
				context.writing = true;
				outcome.write().apply(context);
			});

			return true;
		} catch(Exception ex) {
			logger.warn("Failed to re-index {}", entry, ex);
			return false;
		}
	}

	public static enum Result {

		/** Processed and completed. */
		DONE,
		/** Failed or inaccessible, retried with a backoff. */
		FAILED,
		/** The lease was lost, nothing was written. */
		LOST;
	}

	private static final class LostLeaseException extends RuntimeException {

		private static final long serialVersionUID = 1L;

		LostLeaseException() {
			super(null, null, false, false);
		}
	}

	private final class Context implements EntryContext {

		private final TrackedEntry entry;
		private final ExtractionMode mode;
		private final SourceSettings settings;
		private volatile boolean writing;
		private Long refId;

		Context(TrackedEntry entry, ExtractionMode mode, SourceSettings settings) {
			this.entry = entry;
			this.mode = mode;
			this.settings = settings;
		}

		private void checkWriting() {
			if(!writing) {
				throw new IllegalStateException("Only in a write");
			}
		}

		@Override
		public TrackedEntry entry() {
			return entry;
		}

		@Override
		public ExtractionMode mode() {
			return mode;
		}

		@Override
		public Discovery discovery() {
			checkWriting();

			if(mode == ExtractionMode.REINDEX) {
				throw new IllegalStateException("No discovery when re-indexing");
			}

			// Children share the source's settings
			TrackedEntryRepository.HintScheduler hints = (child) -> {
				Priors priors = settings.priors(child.entryClass(), child.kind());
				double trust = settings.hintTrust(child.entryClass(), child.kind(), child.stats());
				double lambda = RevisitPolicy.lambda(child.stats(), priors);
				return RevisitPolicy.hintDue(trust, lambda, settings.n())
					.within(settings.hintMaxDelay(child.entryClass(), child.kind()));
			};

			return new Discovery() {

				@Override
				public Result sync(String childKind, List<Listed> children) {
					return entries.syncChildren(
						entry, childKind, List.copyOf(children), hints,
						(change) -> events.call(TrackedEntryEvent.REACTIVATED, change),
						(change) -> events.call(TrackedEntryEvent.DEACTIVATED, change)
					);
				}

				@Override
				public boolean ensure(String childKind, URI uri, String entryClass, Long refId) {
					return entries.ensureChild(entry, childKind, uri, entryClass, refId);
				}

				@Override
				public boolean setActive(String childKind, URI uri, boolean active) {
					return entries.setStatus(entry.source(), childKind, uri, active);
				}
			};
		}

		@Override
		public void linkRef(long refId) {
			checkWriting();

			if(mode != ExtractionMode.REINDEX) {
				this.refId = refId;
			}
		}
	}
}
