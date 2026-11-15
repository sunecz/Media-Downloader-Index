package sune.app.mediadown.index.tracking;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Solves a source's {@code N} and {@code s} so that its entries' revisits fit its budget. Pure
 * functions.
 * <p>
 * An entry costs {@code 1/interval} fetches per second. The budget is filled in this order:
 * <ol>
 * <li>Entries with a learned interval, up to {@code N = }{@value #N_TARGET}.</li>
 * <li>The maximum intervals get the rest: {@code s} is the smallest stretch that fits, moving by at
 *     most {@value #S_STEP}x per run, capped by {@link RevisitPolicy#MAX_INTERVAL_CAP}.</li>
 * <li>Then {@code N} grows above {@value #N_TARGET}.</li>
 * </ol>
 * With spare budget, {@code N} stays at {@value #N_MIN}. The lag corrects {@code N} by at most 10%,
 * so a backlog does not stretch all intervals. {@code N} moves halfway to its target per run,
 * ignoring changes below 10%.
 */
public final class NSolver {

	public static final double N_TARGET = 1.0;
	/**
	 * Freshness floor (~26% chance of a change per fetch): with spare budget {@code N} stays here,
	 * so the budget is a ceiling, not a target.
	 */
	public static final double N_MIN = 0.3;
	public static final double N_MAX = 100.0;
	public static final double S_STEP = 1.1;
	public static final double LAG_CORRECTION = 0.1;
	public static final double MIN_RELATIVE_CHANGE = 0.1;
	/** Lag at which the lag correction is full. */
	public static final Duration LAG_REFERENCE = Duration.ofHours(1);
	/** Share of the budget left to the entries whatever the overhead. */
	public static final double MIN_AVAILABLE_SHARE = 0.05;

	private static final int ITERATIONS = 100;

	private NSolver() {
	}

	private static double seconds(Duration duration) {
		return duration.toNanos() / 1e9;
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	/** @return the fetches per second of the entries with the given {@code N} and {@code s} */
	public static double cost(List<Bucket> buckets, double n, double s, Duration iMin) {
		double min = seconds(iMin);
		double cost = 0.0;

		for(Bucket bucket : buckets) {
			double max = Math.max(min, seconds(RevisitPolicy.effectiveMax(bucket.iMax(), s)));
			cost += bucket.count() / clamp(n / bucket.lambda(), min, max);
		}

		return cost;
	}

	/** @return the largest {@code s} that still changes anything */
	private static double maxS(List<Bucket> buckets) {
		double cap = seconds(RevisitPolicy.MAX_INTERVAL_CAP);
		double max = 1.0;

		for(Bucket bucket : buckets) {
			max = Math.max(max, cap / seconds(bucket.iMax()));
		}

		return max;
	}

	/** @return the smallest {@code s} with which {@code N_TARGET} fits the budget */
	private static double targetS(List<Bucket> buckets, double available, Duration iMin) {
		double maxS = maxS(buckets);

		if(cost(buckets, N_TARGET, 1.0, iMin) <= available) {
			return 1.0;
		}

		if(cost(buckets, N_TARGET, maxS, iMin) > available) {
			return maxS;
		}

		double lo = 1.0, hi = maxS;

		for(int i = 0; i < ITERATIONS; ++i) {
			double mid = Math.sqrt(lo * hi);

			if(cost(buckets, N_TARGET, mid, iMin) <= available) {
				hi = mid;
			} else {
				lo = mid;
			}
		}

		return hi;
	}

	/** @return the {@code N} with which the entries cost the budget */
	static double baseN(List<Bucket> buckets, double s, double available, Duration iMin) {
		if(cost(buckets, N_MIN, s, iMin) <= available) {
			return N_MIN; // More budget than needed
		}

		if(cost(buckets, N_MAX, s, iMin) > available) {
			return N_MAX;
		}

		double lo = N_MIN, hi = N_MAX;

		for(int i = 0; i < ITERATIONS; ++i) {
			double mid = Math.sqrt(lo * hi);

			if(cost(buckets, mid, s, iMin) <= available) {
				hi = mid;
			} else {
				lo = mid;
			}
		}

		return hi;
	}

	/** @return the factor of the lag correction, within {@code 1 ± LAG_CORRECTION} */
	static double lagFactor(Duration lag, double observedRate, double budget) {
		if(lag.isNegative() || lag.isZero()) {
			// Nothing overdue, budget mostly unused
			return observedRate < 0.5 * budget ? 1.0 - LAG_CORRECTION : 1.0;
		}

		return clamp(1.0 + seconds(lag) / seconds(LAG_REFERENCE), 1.0, 1.0 + LAG_CORRECTION);
	}

	public static Result solve(Input input) {
		double n = input.n();
		double s = input.s();
		List<Bucket> buckets = input.buckets();

		if(buckets.isEmpty()) {
			// Nothing learned yet, only relax the stretch
			return new Result(n, Math.max(1.0, s / S_STEP), n);
		}

		double budget = input.budgetPerSecond();
		double available = Math.max(budget - input.overheadPerSecond(), MIN_AVAILABLE_SHARE * budget);

		double sTarget = targetS(buckets, available, input.iMin());
		double sNew = clamp(sTarget, s / S_STEP, s * S_STEP);
		sNew = clamp(sNew, 1.0, maxS(buckets));

		double nBase = baseN(buckets, sNew, available, input.iMin());
		double nTarget = clamp(nBase * lagFactor(input.lag(), input.observedRatePerSecond(), budget), N_MIN, N_MAX);
		double nNew = Math.abs(nTarget - n) < MIN_RELATIVE_CHANGE * n ? n : n + (nTarget - n) / 2.0;
		// The bounds hold while smoothing too
		nNew = clamp(nNew, N_MIN, N_MAX);

		return new Result(nNew, sNew, nBase);
	}

	/**
	 * Entries of one class with a similar change rate.
	 *
	 * @param lambda the change rate, in changes per second
	 * @param count  the number of entries
	 * @param iMax   the class' configured maximum interval
	 */
	public static final record Bucket(double lambda, double count, Duration iMax) {

		public Bucket {
			Objects.requireNonNull(iMax);

			if(!(lambda > 0.0) || !(count >= 0.0) || iMax.isNegative() || iMax.isZero()) {
				throw new IllegalArgumentException("Invalid bucket: " + lambda + ", " + count + ", " + iMax);
			}
		}
	}

	/**
	 * @param buckets              the active entries that were fetched before
	 * @param budgetPerSecond      the source's budget
	 * @param overheadPerSecond    fetches not planned by the intervals (hints, retries)
	 * @param iMin                 the source's minimum interval
	 * @param n                    the current {@code N}
	 * @param s                    the current {@code s}
	 * @param lag                  how long the oldest due entry is overdue
	 * @param observedRatePerSecond the recent fetch rate
	 */
	public static final record Input(
		List<Bucket> buckets,
		double budgetPerSecond,
		double overheadPerSecond,
		Duration iMin,
		double n,
		double s,
		Duration lag,
		double observedRatePerSecond
	) {

		public Input {
			buckets = List.copyOf(buckets);
			Objects.requireNonNull(iMin);
			Objects.requireNonNull(lag);
		}
	}

	/**
	 * @param n     the new {@code N}
	 * @param s     the new {@code s}
	 * @param nBase the {@code N} fitting the budget, before the lag correction and smoothing
	 */
	public static final record Result(double n, double s, double nBase) {
	}
}
