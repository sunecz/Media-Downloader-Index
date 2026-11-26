package sune.app.mediadown.index.tracking;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.Arguments;
import sune.app.mediadown.index.util.Transactions;

/**
 * Processes the due entries, started when the application is ready.
 * <p>
 * Runs the start action ({@link ExtractionMode}) once, then loops: maintenance on one thread, each
 * source on its own. A source claims due entries for its free slots (its concurrency) within its
 * budget and runs each on its own thread, the archive scope is per thread. It sleeps until a slot
 * frees, a token, its next due entry or {@link #MAX_IDLE}. Only the source's own entries and
 * maintenance make entries due earlier, both wake the loop. Entries that cannot start before their
 * lease runs out are released.
 */
@Component
public class Worker implements DisposableBean {

	private static final Logger logger = LoggerFactory.getLogger(Worker.class);

	/** The longest an entry may take, left in the lease for the last one started. */
	public static final Duration MAX_ITEM_TIME = Duration.ofMinutes(3);
	/** Catches changes nothing wakes the loops for, e.g. by hand. */
	static final Duration MAX_IDLE = Duration.ofSeconds(60);
	/** When due entries could not be claimed, e.g. locked ones. */
	private static final Duration MIN_IDLE = Duration.ofSeconds(1);
	private static final int REINDEX_PAGE = 500;

	private final EntryHandlers handlers;
	private final EntryProcessor processor;
	private final TrackedEntryRepository entries;
	private final Transactions transactions;
	private final Set<String> selected;
	private final ExtractionMode initialMode;
	private final ExecutorService executor;
	private final Map<Short, SourceLoop> loops = new ConcurrentHashMap<>();

	private volatile boolean running;
	private Thread thread;

	public Worker(
		EntryHandlers handlers,
		EntryProcessor processor,
		TrackedEntryRepository entries,
		Transactions transactions,
		ApplicationArguments args,
		@Value("${APP_INITIAL_RUN:normal}") String initialRun
	) {
		this.handlers = handlers;
		this.processor = processor;
		this.entries = entries;
		this.transactions = transactions;
		this.selected = Stream.of(Arguments.parse(args.getSourceArgs()).getValue("websites", "").split(","))
			.filter(Predicate.not(String::isBlank))
			.map(String::strip)
			.collect(Collectors.toCollection(LinkedHashSet::new));
		this.initialMode = ExtractionMode.of(initialRun);

		AtomicInteger counter = new AtomicInteger();
		this.executor = Executors.newCachedThreadPool((r) -> {
			Thread thread = new Thread(r, "Worker-Entry-" + counter.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});
	}

	@EventListener(ApplicationReadyEvent.class)
	public synchronized void start() {
		if(running) {
			return;
		}

		running = true;
		thread = new Thread(this::run, "Worker");
		thread.start();
	}

	@Override
	public void destroy() throws Exception {
		List<Thread> threads = new ArrayList<>();

		synchronized(this) {
			running = false;

			if(thread != null) {
				threads.add(thread);
			}

			loops.values().forEach((loop) -> threads.add(loop.thread));
		}

		threads.forEach(Thread::interrupt);
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

		for(Thread thread : threads) {
			long remaining = deadline - System.nanoTime();

			if(remaining > 0L) {
				TimeUnit.NANOSECONDS.timedJoin(thread, remaining);
			}
		}

		executor.shutdownNow();
	}

	/** @return the sources to process, by their IDs */
	private Map<Short, String> sources() {
		Map<Short, String> sources = new LinkedHashMap<>();

		handlers.sources().forEach((id, name) -> {
			if(selected.isEmpty() || selected.contains(name)) {
				sources.put(id, name);
			}
		});

		return sources;
	}

	private SourceSettings settings(short sourceId) {
		return new SourceSettings(entries.sourceStats(sourceId), entries.classStats(sourceId));
	}

	private void run() {
		Map<Short, String> sources = sources();
		logger.info("Worker started: sources={}, start action={}", sources.values(), initialMode);

		try {
			runStartAction(initialMode, sources);
		} catch(Exception ex) {
			logger.error("Start action {} failed", initialMode, ex);
		}

		synchronized(this) {
			if(!running) {
				return;
			}

			sources.forEach((id, name) -> {
				SourceLoop loop = new SourceLoop(id, name);
				loops.put(id, loop);
				loop.thread.start();
			});
		}

		runMaintenance(sources);
		logger.info("Worker stopped");
	}

	void runStartAction(ExtractionMode mode, Map<Short, String> sources) throws Exception {
		switch(mode) {
			case NORMAL -> {}
			case FULL -> {
				int due = transactions.doTransaction(() -> entries.makeAllDue(sources.keySet().toArray(Short[]::new)));
				logger.info("Full run: {} entries made due", due);
			}
			case REINDEX -> {
				int reindexed = 0;

				for(Map.Entry<Short, String> source : sources.entrySet()) {
					for(Map.Entry<String, EntryHandler> kind : handlers.handlers(source.getValue()).entrySet()) {
						if(!kind.getValue().archives()) {
							continue;
						}

						long afterId = 0L;

						for(List<TrackedEntry> page;
								!(page = entries.activeEntries(
									source.getKey(), source.getValue(), kind.getKey(), afterId, REINDEX_PAGE
								)).isEmpty();) {
							for(TrackedEntry entry : page) {
								if(processor.reindex(entry)) {
									++reindexed;
								}
							}

							afterId = page.get(page.size() - 1).id();
						}
					}
				}

				logger.info("Re-index: {} entries re-extracted from their snapshots", reindexed);
			}
		}
	}

	private void runMaintenance(Map<Short, String> sources) {
		while(running && !Thread.currentThread().isInterrupted()) {
			boolean worked = false;

			try {
				worked = processMaintenance(sources);
			} catch(Exception ex) {
				logger.error("Worker loop of maintenance failed", ex);
			}

			if(!worked) {
				try {
					Thread.sleep(MAX_IDLE.toMillis());
				} catch(InterruptedException ex) {
					break;
				}
			}
		}
	}

	private boolean processMaintenance(Map<Short, String> sources) {
		List<TrackedEntry> due = entries.claimMaintenance(sources);

		for(TrackedEntry entry : due) {
			processor.process(entry, settings(entry.sourceId()));
			SourceLoop loop = loops.get(entry.sourceId());

			// Entries may have been pulled in
			if(loop != null) {
				loop.wake();
			}
		}

		return !due.isEmpty();
	}

	private static Duration min(Duration a, Duration b) {
		return a.compareTo(b) <= 0 ? a : b;
	}

	private static Duration max(Duration a, Duration b) {
		return a.compareTo(b) >= 0 ? a : b;
	}

	private final class SourceLoop {

		private final short id;
		private final String name;
		private final Pacer pacer = new Pacer();
		private final AtomicInteger inFlight = new AtomicInteger();
		private final Thread thread;
		private boolean woken; // Guarded by this

		SourceLoop(short id, String name) {
			this.id = id;
			this.name = name;
			this.thread = new Thread(this::run, "Worker-" + name);
			this.thread.setDaemon(true);
		}

		synchronized void wake() {
			woken = true;
			notifyAll();
		}

		/** Returns at once if woken during the last pass. */
		private synchronized void await(Duration wait) throws InterruptedException {
			long deadline = System.nanoTime() + wait.toNanos();

			for(long remaining; !woken && (remaining = deadline - System.nanoTime()) > 0L;) {
				TimeUnit.NANOSECONDS.timedWait(this, remaining);
			}

			woken = false;
		}

		private void run() {
			while(running && !Thread.currentThread().isInterrupted()) {
				Duration wait;

				try {
					wait = pass();
				} catch(InterruptedException ex) {
					break;
				} catch(Exception ex) {
					logger.error("Worker loop of {} failed", name, ex);
					wait = MAX_IDLE;
				}

				try {
					await(min(wait, MAX_IDLE));
				} catch(InterruptedException ex) {
					break;
				}
			}
		}

		/** @return how long to sleep */
		private Duration pass() throws Exception {
			SourceSettings settings = settings(id); // May change at runtime
			int concurrency = settings.maxConcurrency();
			int free = concurrency - inFlight.get();

			if(free <= 0) {
				return MAX_IDLE; // Woken when a slot frees
			}

			double rate = settings.budgetPerHour() / 3600.0;
			int permits = pacer.take(rate, concurrency, free);

			if(permits == 0) {
				return pacer.untilToken(rate);
			}

			List<TrackedEntry> batch = entries.claim(id, name, permits);
			pacer.refund(permits - batch.size());

			for(TrackedEntry entry : batch) {
				submit(entry, settings);
			}

			if(batch.size() < permits) {
				Duration untilDue = entries.untilDue(id);
				return untilDue == null ? MAX_IDLE : max(untilDue, MIN_IDLE);
			}

			return free > permits ? pacer.untilToken(rate) : MAX_IDLE;
		}

		private void submit(TrackedEntry entry, SourceSettings settings) {
			long deadline = System.nanoTime() + TrackedEntryRepository.LEASE.minus(MAX_ITEM_TIME).toNanos();
			inFlight.incrementAndGet();

			try {
				executor.execute(() -> {
					try {
						if(System.nanoTime() - deadline > 0L) {
							release(entry);
						} else {
							processor.process(entry, settings);
						}
					} finally {
						inFlight.decrementAndGet();
						wake();
					}
				});
			} catch(RejectedExecutionException ex) {
				inFlight.decrementAndGet(); // Shut down, the lease expires
			}
		}

		private void release(TrackedEntry entry) {
			logger.warn("Entry did not start within its lease, released: {}", entry);

			try {
				transactions.doTransaction(() -> entries.release(List.of(entry)));
			} catch(Exception ex) {
				logger.error("Failed to release {}", entry, ex);
			}
		}
	}

	/** Token bucket of a source's budget, holding at most its concurrency. */
	static final class Pacer {

		private double tokens = 1.0;
		private long last;

		Pacer() {
			this(System.nanoTime());
		}

		Pacer(long now) {
			last = now;
		}

		private double tokensAt(double ratePerSecond, int capacity, long now) {
			return Math.min(Math.max(capacity, 1), tokens + (now - last) / 1e9 * ratePerSecond);
		}

		int take(double ratePerSecond, int capacity, int max) {
			return take(ratePerSecond, capacity, max, System.nanoTime());
		}

		/** @return the permits taken, at most {@code max} */
		int take(double ratePerSecond, int capacity, int max, long now) {
			tokens = tokensAt(ratePerSecond, capacity, now);
			last = now;
			int permits = (int) Math.min(Math.floor(tokens), max);
			tokens -= permits;
			return permits;
		}

		void refund(int permits) {
			tokens += permits;
		}

		Duration untilToken(double ratePerSecond) {
			return untilToken(ratePerSecond, System.nanoTime());
		}

		Duration untilToken(double ratePerSecond, long now) {
			double missing = 1.0 - (tokens + (now - last) / 1e9 * ratePerSecond);
			return missing <= 0.0 ? Duration.ZERO : Duration.ofNanos((long) Math.ceil(missing / ratePerSecond * 1e9));
		}
	}
}
