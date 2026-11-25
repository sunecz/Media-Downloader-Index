package sune.app.mediadown.index.tracking;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * Runs the start action ({@link ExtractionMode}) once, then loops: due maintenance entries, then
 * per source a batch of due entries within its budget (paced before claiming) and concurrency.
 * Each entry runs on its own thread, the archive scope is per thread. Entries that cannot start
 * before their lease runs out are released.
 */
@Component
public class Worker implements DisposableBean {

	private static final Logger logger = LoggerFactory.getLogger(Worker.class);

	/** The longest an entry may take, left in the lease for the last one started. */
	public static final Duration MAX_ITEM_TIME = Duration.ofMinutes(3);
	/** Sleep when there is nothing to do. */
	private static final Duration IDLE_SLEEP = Duration.ofSeconds(2);
	private static final int REINDEX_PAGE = 500;

	private final EntryHandlers handlers;
	private final EntryProcessor processor;
	private final TrackedEntryRepository entries;
	private final Transactions transactions;
	private final Set<String> selected;
	private final ExtractionMode initialMode;
	private final Map<Short, Pacer> pacers = new HashMap<>();
	private final ExecutorService executor;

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
		Thread thread;

		synchronized(this) {
			running = false;
			thread = this.thread;
		}

		if(thread != null) {
			thread.interrupt();
			thread.join(TimeUnit.SECONDS.toMillis(30));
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

		while(running && !Thread.currentThread().isInterrupted()) {
			boolean worked = false;

			try {
				worked |= processMaintenance(sources);

				for(Map.Entry<Short, String> source : sources.entrySet()) {
					worked |= processSource(source.getKey(), source.getValue());
				}
			} catch(InterruptedException ex) {
				break;
			} catch(Exception ex) {
				logger.error("Worker loop failed", ex);
			}

			if(!worked) {
				try {
					Thread.sleep(IDLE_SLEEP.toMillis());
				} catch(InterruptedException ex) {
					break;
				}
			}
		}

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

	private boolean processMaintenance(Map<Short, String> sources) {
		List<TrackedEntry> due = entries.claimMaintenance(sources);

		for(TrackedEntry entry : due) {
			processor.process(entry, settings(entry.sourceId()));
		}

		return !due.isEmpty();
	}

	private boolean processSource(short sourceId, String source) throws Exception {
		SourceSettings settings = settings(sourceId);
		Pacer pacer = pacers.computeIfAbsent(sourceId, (_) -> new Pacer());
		int concurrency = settings.maxConcurrency();
		int permits = pacer.take(settings.budgetPerHour() / 3600.0, concurrency);

		if(permits == 0) {
			return false;
		}

		List<TrackedEntry> batch = entries.claim(sourceId, source, permits);
		pacer.refund(permits - batch.size());

		if(batch.isEmpty()) {
			return false;
		}

		long deadline = System.nanoTime() + TrackedEntryRepository.LEASE.minus(MAX_ITEM_TIME).toNanos();
		List<TrackedEntry> late = new ArrayList<>();
		List<Future<?>> futures = new ArrayList<>(batch.size());

		for(TrackedEntry entry : batch) {
			futures.add(executor.submit(() -> {
				if(System.nanoTime() - deadline > 0L) {
					synchronized(late) {
						late.add(entry);
					}

					return;
				}

				processor.process(entry, settings);
			}));
		}

		for(Future<?> future : futures) {
			future.get();
		}

		if(!late.isEmpty()) {
			logger.warn("Batch did not fit its lease, released {} entries of {}", late.size(), source);
			transactions.doTransaction(() -> entries.release(late));
		}

		return true;
	}

	/** Token bucket of a source's budget, holding at most its concurrency. */
	static final class Pacer {

		private double tokens = 1.0;
		private long last = System.nanoTime();

		/** @return the permits taken, at most {@code max} */
		int take(double ratePerSecond, int max) {
			long now = System.nanoTime();
			tokens = Math.min(Math.max(max, 1), tokens + (now - last) / 1e9 * ratePerSecond);
			last = now;
			int permits = (int) Math.min(Math.floor(tokens), max);
			tokens -= permits;
			return permits;
		}

		void refund(int permits) {
			tokens += permits;
		}
	}
}
