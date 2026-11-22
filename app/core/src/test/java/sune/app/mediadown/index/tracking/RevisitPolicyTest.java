package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.tracking.RevisitPolicy.Limits;
import sune.app.mediadown.index.tracking.RevisitPolicy.Priors;
import sune.app.mediadown.index.tracking.RevisitPolicy.Stats;

class RevisitPolicyTest {

	private static final double DAY = Duration.ofDays(1).toSeconds();
	private static final Duration MAX = Duration.ofDays(30);

	private static Limits limits(double n) {
		return new Limits(n, 1.0, Duration.ofHours(1), MAX);
	}

	@Test
	void newEntryHasThePriors() {
		Priors priors = new Priors(1.0 / DAY, 0.7);

		assertEquals(1.0 / DAY, RevisitPolicy.lambda(Stats.EMPTY, priors), 1e-15);
		assertEquals(0.7, RevisitPolicy.trust(Stats.EMPTY, priors), 1e-12);
	}

	@Test
	void observationsOutweighThePriors() {
		// The class changes weekly, this entry daily
		Priors priors = new Priors(1.0 / (7 * DAY), 0.5);
		Stats stats = Stats.EMPTY;

		for(int i = 0; i < 50; ++i) {
			stats = RevisitPolicy.observe(stats, priors, true, false, Duration.ofDays(1), MAX);
		}

		double lambda = RevisitPolicy.lambda(stats, priors);
		assertTrue(lambda > 0.7 / DAY && lambda <= 1.0 / DAY, "lambda=" + lambda * DAY + "/day");
	}

	@Test
	void unchangedEntrySlowsDown() {
		Priors priors = Priors.DEFAULT;
		Stats stats = Stats.EMPTY;
		double before = RevisitPolicy.lambda(stats, priors);

		for(int i = 0; i < 10; ++i) {
			stats = RevisitPolicy.observe(stats, priors, false, false, Duration.ofDays(7), MAX);
		}

		assertTrue(RevisitPolicy.lambda(stats, priors) < before / 2.0);
	}

	@Test
	void hintedChangeCountsOnlyAsMuchAsHintsAreDistrusted() {
		Priors trusted = new Priors(RevisitPolicy.DEFAULT_LAMBDA, 1.0);
		Priors distrusted = new Priors(RevisitPolicy.DEFAULT_LAMBDA, 0.0);
		Duration day = Duration.ofDays(1);

		assertEquals(0.0, RevisitPolicy.observe(Stats.EMPTY, trusted, true, true, day, MAX).changes(), 1e-12);
		assertEquals(1.0, RevisitPolicy.observe(Stats.EMPTY, distrusted, true, true, day, MAX).changes(), 1e-12);
		assertEquals(1.0, RevisitPolicy.observe(Stats.EMPTY, trusted, true, false, day, MAX).changes(), 1e-12);
	}

	@Test
	void hintTrustIsLearnedPerEntry() {
		Priors priors = Priors.DEFAULT;
		Stats stats = Stats.EMPTY;

		// The lastmod changes with every sitemap, the data almost never
		for(int i = 0; i < 30; ++i) {
			stats = RevisitPolicy.observe(stats, priors, false, true, Duration.ofDays(1), MAX);
		}

		assertTrue(RevisitPolicy.trust(stats, priors) < 0.15);

		// And recovers once the hints are right again
		for(int i = 0; i < 30; ++i) {
			stats = RevisitPolicy.observe(stats, priors, true, true, Duration.ofDays(1), MAX);
		}

		assertTrue(RevisitPolicy.trust(stats, priors) > 0.85);
	}

	@Test
	void missWeightOneIsTheDefaultTrust() {
		Stats stats = new Stats(5.0, 1.0, 1e5, 6.0, 2.0);
		Priors priors = new Priors(RevisitPolicy.DEFAULT_LAMBDA, 0.3);

		assertEquals(RevisitPolicy.trust(stats, priors), RevisitPolicy.trust(stats, priors, 1.0), 1e-12);
		assertEquals((2.0 + 3.0 * 0.3) / (6.0 + 3.0), RevisitPolicy.trust(stats, priors), 1e-12);
	}

	@Test
	void missWeightZeroIgnoresMisses() {
		// Ten misses, no hit
		Stats stats = new Stats(10.0, 0.0, 1e6, 10.0, 0.0);

		assertEquals(1.0, RevisitPolicy.trust(stats, new Priors(RevisitPolicy.DEFAULT_LAMBDA, 0.07), 0.0), 1e-12);
		// Nothing speaks for hints that never hit anywhere
		assertEquals(0.0, RevisitPolicy.trust(stats, new Priors(RevisitPolicy.DEFAULT_LAMBDA, 0.0), 0.0), 1e-12);
	}

	@Test
	void trustSettlesByTheMissWeight() {
		// A true hit rate of 7%, e.g. hints of new episodes that are not extracted
		double h = 0.07, w = 0.2, trials = 1e6;
		Stats stats = new Stats(trials, 0.0, 1e9, trials, h * trials);

		double trust = RevisitPolicy.trust(stats, new Priors(RevisitPolicy.DEFAULT_LAMBDA, h), w);

		assertEquals(h / (h + w * (1.0 - h)), trust, 1e-6);
		assertTrue(trust > RevisitPolicy.changeThreshold(0.3));
	}

	@Test
	void hintDueAtTheChangeWhenTrustReachesTheThreshold() {
		double lambda = 1.0 / (7 * DAY);

		assertTrue(RevisitPolicy.hintDue(RevisitPolicy.changeThreshold(0.3), lambda, 0.3).atChange());
		assertTrue(RevisitPolicy.hintDue(0.9, lambda, 0.3).atChange());
	}

	@Test
	void hintDueBeforeTheRegularScheduleOtherwise() {
		double lambda = 1.0 / (7 * DAY);
		double n = 0.3;

		// Without trust, the regular schedule n / lambda
		Duration regular = RevisitPolicy.hintDue(0.0, lambda, n).afterLastFetch();
		assertEquals(n / lambda, regular.toNanos() / 1e9, 1e-3);

		Duration hinted = RevisitPolicy.hintDue(0.1, lambda, n).afterLastFetch();
		assertTrue(hinted.compareTo(regular) < 0);
		assertTrue(hinted.compareTo(Duration.ZERO) > 0);
	}

	@Test
	void missWeightAppliesToTheDiscountOfHintedChanges() {
		Priors priors = new Priors(RevisitPolicy.DEFAULT_LAMBDA, 0.07);
		Stats misses = new Stats(10.0, 0.0, 1e6, 10.0, 0.0);
		Duration day = Duration.ofDays(1);

		// Misses ignored: the hints are trusted, a hinted change does not count
		assertEquals(0.0, RevisitPolicy.observe(misses, priors, 0.0, true, true, day, MAX).changes(), 1e-12);
		assertTrue(RevisitPolicy.observe(misses, priors, 1.0, true, true, day, MAX).changes() > 0.9);
	}

	@Test
	void longGapCountsOnlyUpToTheMaximum() {
		Stats stats = RevisitPolicy.observe(
			Stats.EMPTY, Priors.DEFAULT, false, false, Duration.ofDays(90), MAX
		);

		assertEquals(MAX.toSeconds(), stats.exposure(), 1e-6);
	}

	@Test
	void intervalIsTheRevisitFractionOfTheMeanTimeBetweenChanges() {
		Duration interval = RevisitPolicy.interval(1.0 / (7 * DAY), limits(0.5), 0.5);

		assertEquals(Duration.ofHours(84), interval);
	}

	@Test
	void intervalIsClampedAndJittered() {
		Limits limits = limits(0.5);

		assertEquals(Duration.ofHours(1), RevisitPolicy.interval(1.0, limits, 0.5));
		assertEquals(MAX, RevisitPolicy.interval(1e-12, limits, 0.5));

		Duration low = RevisitPolicy.interval(1e-12, limits, 0.0);
		Duration high = RevisitPolicy.interval(1e-12, limits, 0.999999);
		assertEquals(MAX.toSeconds() * (1.0 - RevisitPolicy.JITTER), low.toSeconds(), 1.0);
		assertEquals(MAX.toSeconds() * (1.0 + RevisitPolicy.JITTER), high.toSeconds(), 1.0);
	}

	@Test
	void stretchedMaximumIsCapped() {
		assertEquals(Duration.ofDays(60), RevisitPolicy.effectiveMax(MAX, 2.0));
		assertEquals(RevisitPolicy.MAX_INTERVAL_CAP, RevisitPolicy.effectiveMax(MAX, 100.0));
	}

	@Test
	void backoffDoublesUpToTheMaximum() {
		Limits limits = limits(0.5);

		assertEquals(Duration.ofHours(1), RevisitPolicy.backoff(1, limits));
		assertEquals(Duration.ofHours(2), RevisitPolicy.backoff(2, limits));
		assertEquals(Duration.ofHours(8), RevisitPolicy.backoff(4, limits));
		assertEquals(MAX, RevisitPolicy.backoff(30, limits));
	}

	@Test
	void expectedChangeWindowStartsAtTheChangeAndLastsADay() {
		OffsetDateTime expected = OffsetDateTime.parse("2026-12-01T00:00:00+01:00");

		assertFalse(RevisitPolicy.inExpectedChangeWindow(expected, expected.minusSeconds(1)));
		assertTrue(RevisitPolicy.inExpectedChangeWindow(expected, expected));
		assertTrue(RevisitPolicy.inExpectedChangeWindow(expected, expected.plusHours(23)));
		assertFalse(RevisitPolicy.inExpectedChangeWindow(expected, expected.plusHours(24)));
		assertFalse(RevisitPolicy.inExpectedChangeWindow(null, expected));
	}

	@Test
	void expectedChangeRetriesDoubleUpToAnHour() {
		OffsetDateTime expected = OffsetDateTime.parse("2026-12-01T00:00:00+01:00");

		assertEquals(Duration.ofMinutes(1), RevisitPolicy.expectedChangeRetry(expected, expected));
		assertEquals(Duration.ofMinutes(1), RevisitPolicy.expectedChangeRetry(expected, expected.plusSeconds(20)));
		assertEquals(Duration.ofMinutes(2), RevisitPolicy.expectedChangeRetry(expected, expected.plusMinutes(2)));
		assertEquals(Duration.ofMinutes(32), RevisitPolicy.expectedChangeRetry(expected, expected.plusMinutes(32)));
		assertEquals(Duration.ofHours(1), RevisitPolicy.expectedChangeRetry(expected, expected.plusMinutes(64)));
		assertEquals(Duration.ofHours(1), RevisitPolicy.expectedChangeRetry(expected, expected.plusHours(20)));
	}
}
