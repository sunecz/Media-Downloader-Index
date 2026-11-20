package sune.app.mediadown.index.tracking;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.db.tables.records.SourceStatsRecord;
import sune.app.mediadown.index.db.tables.records.TrackedEntryRecord;
import sune.app.mediadown.index.repository.DatasetMetaRepository;
import sune.app.mediadown.index.tracking.NSolver.Bucket;
import sune.app.mediadown.index.tracking.RevisitPolicy.Limits;
import sune.app.mediadown.index.tracking.RevisitPolicy.Stats;
import sune.app.mediadown.index.tracking.TrackedEntryRepository.ClassPriors;

/**
 * A source's periodic maintenance: learns the class priors, solves {@code N} and {@code s} (see
 * {@link NSolver}), pulls in entries when the maximum intervals shrank, and bumps the dataset
 * version if the dataset changed.
 */
@Component
public class MaintenanceHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(MaintenanceHandler.class);

	public static final Duration INTERVAL = Duration.ofMinutes(15);

	/** Change rate buckets per octave. */
	private static final double BUCKETS_PER_OCTAVE = 4.0;

	private final TrackedEntryRepository entries;
	private final EntryHandlers handlers;
	private final DatasetMetaRepository datasetMeta;

	public MaintenanceHandler(
		TrackedEntryRepository entries,
		EntryHandlers handlers,
		DatasetMetaRepository datasetMeta
	) {
		this.entries = entries;
		this.handlers = handlers;
		this.datasetMeta = datasetMeta;
	}

	private static double seconds(Duration duration) {
		return duration.toNanos() / 1e9;
	}

	@Override
	public Outcome handle(EntryContext context) {
		return Outcome.ok(TrackedEntryRepository.KIND_MAINTENANCE, (c) -> {
			maintain(c.entry().sourceId(), c.entry().source());
			return false;
		});
	}

	@Override
	public Duration fixedInterval() {
		return INTERVAL;
	}

	/** Must be run in a transaction. */
	public void maintain(short sourceId, String source) {
		OffsetDateTime now = OffsetDateTime.now();
		SourceStatsRecord before = entries.sourceStats(sourceId);
		OffsetDateTime since = before.getUpdatedAt() != null ? before.getUpdatedAt() : now.minus(INTERVAL);
		double window = Math.max(seconds(Duration.between(since, now)), 60.0);

		// Priors pooled per class and per kind
		List<Row> rows = new ArrayList<>();
		Map<String, Pool> pools = new LinkedHashMap<>();

		entries.forEachLearned(sourceId, (record) -> {
			Row row = Row.of(record);
			rows.add(row);
			pools.computeIfAbsent(row.entryClass(), (k) -> new Pool()).add(row.stats());

			if(!row.kind().equals(row.entryClass())) {
				pools.computeIfAbsent(row.kind(), (k) -> new Pool()).add(row.stats());
			}
		});

		Map<String, ClassPriors> priors = new LinkedHashMap<>();
		pools.forEach((name, pool) -> priors.put(name, pool.priors()));
		entries.saveClassStats(sourceId, priors, now);

		SourceSettings settings = new SourceSettings(before, entries.classStats(sourceId));
		Map<BucketKey, double[]> histogram = new HashMap<>();
		Map<String, Row> classes = new LinkedHashMap<>();
		double hintedFetches = 0.0, fetches = 0.0, retries = 0.0;

		for(Row row : rows) {
			EntryHandler handler = handlers.handler(source, row.kind());

			if(handler == null || handler.fixedInterval() != null) {
				continue;
			}

			Limits limits = settings.limits(row.entryClass(), row.kind(), handler.defaultMaxInterval(row.entryClass()));
			double lambda = RevisitPolicy.lambda(row.stats(), settings.priors(row.entryClass(), row.kind()));
			BucketKey key = new BucketKey(
				limits.iMax(), (int) Math.floor(Math.log(lambda) / Math.log(2.0) * BUCKETS_PER_OCTAVE)
			);
			double[] bucket = histogram.computeIfAbsent(key, (k) -> new double[2]);
			bucket[0] += 1.0;
			bucket[1] += lambda;
			classes.putIfAbsent(row.entryClass(), row);

			if(row.lastFetchedAt().isAfter(since)) {
				fetches += 1.0;

				if(row.lastFetchHinted()) {
					hintedFetches += 1.0;
				}
			}

			if(row.failCount() > 0) {
				retries += 1.0 / seconds(RevisitPolicy.backoff(row.failCount(), limits));
			}
		}

		List<Bucket> buckets = new ArrayList<>(histogram.size());
		histogram.forEach((key, bucket) -> buckets.add(new Bucket(bucket[1] / bucket[0], bucket[0], key.iMax())));

		Duration lag = entries.lag(sourceId);
		NSolver.Result result = NSolver.solve(new NSolver.Input(
			buckets,
			settings.budgetPerHour() / 3600.0,
			hintedFetches / window + retries,
			settings.iMin(),
			settings.n(),
			settings.s(),
			lag,
			fetches / window
		));

		entries.saveSourceStats(sourceId, result.n(), result.s(), lag, now);

		// The maximum intervals shrank
		int pulled = 0;

		if(result.s() < settings.s()) {
			for(Row row : classes.values()) {
				EntryHandler handler = handlers.handler(source, row.kind());
				Duration iMax = settings.iMax(row.entryClass(), row.kind(), handler.defaultMaxInterval(row.entryClass()));
				pulled += entries.pullIn(sourceId, row.entryClass(), RevisitPolicy.effectiveMax(iMax, result.s()));
			}
		}

		Integer version = datasetMeta.bumpIfChanged();

		logger.info(
			"Maintenance of {}: entries={}, classes={}, n={} (base {}), s={}, lag={}, fetches={}/h,"
				+ " hinted={}/h, retries={}/h, pulled in={}, dataset version={}",
			source, rows.size(), priors.size(),
			String.format("%.3f", result.n()), String.format("%.3f", result.nBase()),
			String.format("%.3f", result.s()), lag,
			String.format("%.1f", fetches / window * 3600.0),
			String.format("%.1f", hintedFetches / window * 3600.0),
			String.format("%.1f", retries * 3600.0),
			pulled, version != null ? version + " (bumped)" : "unchanged"
		);
	}

	private static final record BucketKey(Duration iMax, int index) {
	}

	private static final record Row(
		String kind,
		String entryClass,
		Stats stats,
		int failCount,
		OffsetDateTime lastFetchedAt,
		boolean lastFetchHinted
	) {

		static Row of(TrackedEntryRecord r) {
			return new Row(
				r.getKind(), r.getClass_(),
				new Stats(r.getObservations(), r.getChanges(), r.getExposure(), r.getHintTrials(), r.getHintHits()),
				r.getFailCount(), Objects.requireNonNull(r.getLastFetchedAt()), r.getLastFetchHinted()
			);
		}
	}

	private static final class Pool {

		private double changes, exposure, hintTrials, hintHits;
		private int samples;

		void add(Stats stats) {
			changes += stats.changes();
			exposure += stats.exposure();
			hintTrials += stats.hintTrials();
			hintHits += stats.hintHits();
			++samples;
		}

		ClassPriors priors() {
			// Never a zero prior
			Double lambda = exposure > 0.0 ? Math.max(changes, 0.5) / exposure : null;
			Double trust = hintTrials > 0.0 ? hintHits / hintTrials : null;
			return new ClassPriors(lambda, trust, samples);
		}
	}
}
