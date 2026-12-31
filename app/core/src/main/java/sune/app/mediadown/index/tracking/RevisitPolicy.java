package sune.app.mediadown.index.tracking;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * Learns an entry's change rate and when to revisit it. Pure functions.
 * <p>
 * An entry's decayed counters ({@link Stats}) are blended with its class' priors by the number of
 * observations. The next fetch is {@code N/λ}, clamped to the minimum and maximum interval.
 */
public final class RevisitPolicy {

	/** Strength of the class priors, in observations. */
	public static final double PRIOR_STRENGTH = 3.0;
	/** Decay of the counters per observation. */
	public static final double DECAY = 0.9;
	/** Relative jitter of the intervals, so entries do not come due at the same time. */
	public static final double JITTER = 0.15;
	/** The first retry of a failed entry, doubled with each consecutive failure. */
	public static final Duration BACKOFF_BASE = Duration.ofHours(1);
	/** Upper bound of the stretched maximum interval. */
	public static final Duration MAX_INTERVAL_CAP = Duration.ofDays(365);

	/** The first try after an expected change, and the shortest retry. */
	public static final Duration EXPECTED_CHANGE_DELAY = Duration.ofMinutes(1);
	/** The longest retry after an expected change. */
	public static final Duration EXPECTED_CHANGE_RETRY_MAX = Duration.ofHours(1);
	/** How long an expected change is retried. */
	public static final Duration EXPECTED_CHANGE_WINDOW = Duration.ofHours(24);

	/** Prior change rate of a class without enough samples: once a week. */
	public static final double DEFAULT_LAMBDA = 1.0 / Duration.ofDays(7).toSeconds();
	/** Prior hint trust of a class without enough samples. */
	public static final double DEFAULT_TRUST = 0.5;

	private RevisitPolicy() {
	}

	private static double seconds(Duration duration) {
		return duration.toNanos() / 1e9;
	}

	private static Duration duration(double seconds) {
		return Duration.ofNanos((long) Math.min(seconds * 1e9, Long.MAX_VALUE));
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	/** {@link #trust(Stats, Priors, double)} with miss weight 1. */
	public static double trust(Stats stats, Priors priors) {
		return trust(stats, priors, 1.0);
	}

	/**
	 * How likely a hint means a change: the entry's hits and misses blended with the class prior.
	 * A miss counts as {@code missWeight} of a hit, applied to the prior too, so a changed weight
	 * applies at once.
	 *
	 * @param missWeight {@code 0} (misses ignored) to {@code 1} (normal)
	 */
	public static double trust(Stats stats, Priors priors, double missWeight) {
		double w = clamp(missWeight, 0.0, 1.0);
		double hits = stats.hintHits();
		double misses = Math.max(stats.hintTrials() - hits, 0.0);
		double p = priors.trust();
		double priorDenominator = p + w * (1.0 - p);
		// No hit pooled and misses ignored
		double prior = priorDenominator > 0.0 ? p / priorDenominator : 0.0;
		return (hits + PRIOR_STRENGTH * prior) / (hits + w * misses + PRIOR_STRENGTH);
	}

	/** @return the chance of a change at which an entry is due, {@code 1 - e^(-n)} */
	public static double changeThreshold(double n) {
		return 1.0 - Math.exp(-n);
	}

	/**
	 * When a hinted entry is due: once {@code trust + (1 - trust)(1 - e^(-λt))} reaches the
	 * {@link #changeThreshold(double) threshold}, {@code t} being the time since its last fetch. At
	 * the change itself if the trust alone reaches it.
	 *
	 * @param lambda the entry's change rate, per second
	 * @param n      the source's {@code N}
	 */
	public static HintDue hintDue(double trust, double lambda, double n) {
		double threshold = changeThreshold(n);

		if(trust >= threshold) {
			return HintDue.AT_CHANGE;
		}

		double remaining = (threshold - trust) / (1.0 - trust);
		return HintDue.afterLastFetch(duration(-Math.log(1.0 - remaining) / lambda));
	}

	/** @return the change rate per second: the observed rate blended with the prior */
	public static double lambda(Stats stats, Priors priors) {
		if(!(stats.observations() > 0.0) || !(stats.exposure() > 0.0)) {
			return priors.lambda();
		}

		double weight = stats.observations() / (stats.observations() + PRIOR_STRENGTH);
		double observed = stats.changes() / stats.exposure();
		// Never zero
		return Math.max(weight * observed + (1.0 - weight) * priors.lambda(), Double.MIN_NORMAL);
	}

	/** @return the maximum interval stretched by {@code s}, at most {@link #MAX_INTERVAL_CAP} */
	public static Duration effectiveMax(Duration iMax, double s) {
		double max = Math.min(seconds(iMax) * s, seconds(MAX_INTERVAL_CAP));
		return duration(max);
	}

	/** {@link #observe(Stats, Priors, double, boolean, boolean, Duration, Duration)} with miss weight 1. */
	public static Stats observe(
		Stats stats,
		Priors priors,
		boolean changed,
		boolean hintPending,
		Duration elapsed,
		Duration maxCounted
	) {
		return observe(stats, priors, 1.0, changed, hintPending, elapsed, maxCounted);
	}

	/**
	 * Updates the counters with a fetch of an entry fetched before.
	 *
	 * @param missWeight  the class' hint miss weight
	 * @param changed     whether the data changed
	 * @param hintPending whether a hint was pending
	 * @param elapsed     the time since the previous fetch
	 * @param maxCounted  the most of {@code elapsed} counted, e.g. after a downtime
	 */
	public static Stats observe(
		Stats stats,
		Priors priors,
		double missWeight,
		boolean changed,
		boolean hintPending,
		Duration elapsed,
		Duration maxCounted
	) {
		double t = clamp(seconds(elapsed), 0.0, seconds(maxCounted));
		// A hinted change counts only as much as the hints are distrusted
		double change = changed ? (hintPending ? 1.0 - trust(stats, priors, missWeight) : 1.0) : 0.0;

		double hintTrials = stats.hintTrials();
		double hintHits = stats.hintHits();

		if(hintPending) {
			hintTrials = hintTrials * DECAY + 1.0;
			hintHits = hintHits * DECAY + (changed ? 1.0 : 0.0);
		}

		return new Stats(
			stats.observations() * DECAY + 1.0,
			stats.changes() * DECAY + change,
			stats.exposure() * DECAY + t,
			hintTrials,
			hintHits
		);
	}

	/**
	 * @param random uniform in {@code [0, 1)}, for the jitter
	 * @return the interval until the next fetch
	 */
	public static Duration interval(double lambda, Limits limits, double random) {
		double min = seconds(limits.iMin());
		double max = Math.max(min, seconds(effectiveMax(limits.iMax(), limits.s())));
		double interval = clamp(limits.n() / lambda, min, max);
		return duration(interval * (1.0 + JITTER * (2.0 * random - 1.0)));
	}

	/** @return the interval until the retry after the given consecutive failures */
	public static Duration backoff(int failCount, Limits limits) {
		double max = seconds(effectiveMax(limits.iMax(), limits.s()));
		double backoff = seconds(BACKOFF_BASE) * Math.pow(2.0, Math.max(0, failCount - 1));
		return duration(Math.min(backoff, max));
	}

	public static boolean inExpectedChangeWindow(OffsetDateTime expected, OffsetDateTime at) {
		return expected != null && !at.isBefore(expected) && at.isBefore(expected.plus(EXPECTED_CHANGE_WINDOW));
	}

	/** @return the time since the expected change, clamped, so retries double */
	public static Duration expectedChangeRetry(OffsetDateTime expected, OffsetDateTime at) {
		Duration since = Duration.between(expected, at);
		Duration retry = since.compareTo(EXPECTED_CHANGE_DELAY) < 0 ? EXPECTED_CHANGE_DELAY : since;
		return retry.compareTo(EXPECTED_CHANGE_RETRY_MAX) > 0 ? EXPECTED_CHANGE_RETRY_MAX : retry;
	}

	/**
	 * Decayed counters of an entry.
	 *
	 * @param observations fetches after the first one
	 * @param changes      observed changes
	 * @param exposure     observed time, in seconds
	 * @param hintTrials   fetches with a pending hint
	 * @param hintHits     of those, the ones where the data changed
	 */
	public static final record Stats(
		double observations,
		double changes,
		double exposure,
		double hintTrials,
		double hintHits
	) {
		
		public static final Stats EMPTY = new Stats(0.0, 0.0, 0.0, 0.0, 0.0);
	}

	/**
	 * @param lambda the class' change rate, in changes per second
	 * @param trust  the class' hint trust
	 */
	public static final record Priors(double lambda, double trust) {

		public static final Priors DEFAULT = new Priors(DEFAULT_LAMBDA, DEFAULT_TRUST);

		public Priors {
			if(!(lambda > 0.0)) {
				throw new IllegalArgumentException("Non-positive lambda: " + lambda);
			}

			if(!(trust >= 0.0 && trust <= 1.0)) {
				throw new IllegalArgumentException("Trust out of range: " + trust);
			}
		}
	}

	/**
	 * @param n    the source's revisit interval in units of the mean time between changes
	 * @param s    the source's stretch of the maximum intervals
	 * @param iMin the source's minimum interval
	 * @param iMax the class' configured maximum interval
	 */
	public static final record Limits(double n, double s, Duration iMin, Duration iMax) {

		public Limits {
			Objects.requireNonNull(iMin);
			Objects.requireNonNull(iMax);

			if(!(n > 0.0) || !(s >= 1.0)) {
				throw new IllegalArgumentException("Invalid limits: n=" + n + ", s=" + s);
			}
		}
	}

	/**
	 * When a hinted entry is due, never relative to a local clock.
	 *
	 * @param atChange       due at the change (now if its time is unknown)
	 * @param afterLastFetch otherwise, the delay after the last fetch
	 * @param maxDelay       the most to wait after the change, {@code null} if unlimited
	 */
	public static final record HintDue(boolean atChange, Duration afterLastFetch, Duration maxDelay) {

		public static final HintDue AT_CHANGE = new HintDue(true, null, null);

		public HintDue {
			if(atChange != (afterLastFetch == null)) {
				throw new IllegalArgumentException("Either at the change, or after the last fetch");
			}
		}

		public static HintDue afterLastFetch(Duration delay) {
			return new HintDue(false, Objects.requireNonNull(delay), null);
		}

		public HintDue within(Duration maxDelay) {
			return new HintDue(atChange, afterLastFetch, maxDelay);
		}
	}
}
