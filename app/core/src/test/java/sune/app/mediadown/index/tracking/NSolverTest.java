package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.tracking.NSolver.Bucket;
import sune.app.mediadown.index.tracking.NSolver.Input;
import sune.app.mediadown.index.tracking.NSolver.Result;

class NSolverTest {

	private static final double DAY = Duration.ofDays(1).toSeconds();
	private static final Duration I_MIN = Duration.ofHours(1);
	private static final Duration I_MAX = Duration.ofDays(30);

	private static Input input(List<Bucket> buckets, double perDay, double n, double s, Duration lag) {
		return new Input(buckets, perDay / DAY, 0.0, I_MIN, n, s, lag, perDay / DAY);
	}

	// 9,000 dead shows changing yearly, 1,000 active ones changing weekly
	private static List<Bucket> shows(double dead) {
		return List.of(
			new Bucket(1.0 / (365 * DAY), dead, I_MAX),
			new Bucket(1.0 / (7 * DAY), 1_000, I_MAX)
		);
	}

	@Test
	void deadEntriesCostOnlyTheirSafetyNet() {
		Result result = NSolver.solve(input(shows(9_000), 600, 0.5, 1.0, Duration.ZERO));
		
		// Dead ones at 30 days cost 300/day, the active ones get the remaining 300/day
		assertEquals(1.0, result.s(), 1e-9);
		assertEquals(1_000.0 / 7.0 / 300.0, result.nBase(), 1e-3);
		assertEquals(600.0 / DAY, NSolver.cost(shows(9_000), result.nBase(), 1.0, I_MIN), 1e-6);
	}

	@Test
	void stretchGrowsGraduallyWhenTheSafetyNetDoesNotFit() {
		// 100,000 dead entries at 30 days alone cost 3,333/day
		List<Bucket> buckets = shows(100_000);
		double n = 0.5, s = 1.0;

		Result result = NSolver.solve(input(buckets, 1_000, n, s, Duration.ZERO));
		assertEquals(NSolver.S_STEP, result.s(), 1e-9);

		for(int i = 0; i < 100; ++i) {
			result = NSolver.solve(input(buckets, 1_000, n, s, Duration.ZERO));
			assertTrue(result.s() <= s * NSolver.S_STEP + 1e-9);
			n = result.n();
			s = result.s();
		}

		// Settles where N = 1 fits, the effective maximum interval stays within the cap
		assertTrue(NSolver.cost(buckets, NSolver.N_TARGET, s, I_MIN) <= 1_000.0 / DAY * 1.000001);
		assertTrue(RevisitPolicy.effectiveMax(I_MAX, s).compareTo(RevisitPolicy.MAX_INTERVAL_CAP) <= 0);
	}

	@Test
	void stretchIsCappedWhenEvenThatDoesNotFit() {
		List<Bucket> buckets = List.of(new Bucket(1.0 / (3650 * DAY), 10_000_000, I_MAX));
		double n = 0.5, s = 1.0;

		for(int i = 0; i < 200; ++i) {
			Result result = NSolver.solve(input(buckets, 1_000, n, s, Duration.ZERO));
			n = result.n();
			s = result.s();
		}

		assertEquals(RevisitPolicy.MAX_INTERVAL_CAP, RevisitPolicy.effectiveMax(I_MAX, s));
	}

	@Test
	void lagSpikeMovesNByAtMostTenPercent() {
		List<Bucket> buckets = shows(9_000);
		double nBase = NSolver.solve(input(buckets, 600, 0.5, 1.0, Duration.ZERO)).nBase();

		Result result = NSolver.solve(input(buckets, 600, nBase, 1.0, Duration.ofDays(30)));

		assertTrue(result.n() > nBase);
		assertTrue(result.n() <= nBase * (1.0 + NSolver.LAG_CORRECTION) + 1e-12);
	}

	@Test
	void smallChangesAreIgnoredAndLargeOnesHalved() {
		List<Bucket> buckets = shows(9_000);
		double nBase = NSolver.solve(input(buckets, 600, 0.5, 1.0, Duration.ZERO)).nBase();

		assertEquals(nBase * 1.05, NSolver.solve(input(buckets, 600, nBase * 1.05, 1.0, Duration.ZERO)).n(), 1e-12);
		assertEquals((nBase + 1.0) / 2.0, NSolver.solve(input(buckets, 600, 1.0, 1.0, Duration.ZERO)).n(), 1e-6);
	}

	@Test
	void moreBudgetThanNeededGivesTheMinimumN() {
		Result result = NSolver.solve(input(shows(9_000), 1_000_000, 0.5, 1.0, Duration.ZERO));
		
		// The budget is a ceiling: N stays at the freshness floor, the rest is left unused
		assertEquals(NSolver.N_MIN, result.nBase(), 1e-12);
		assertTrue(NSolver.cost(shows(9_000), result.nBase(), 1.0, I_MIN) < 1_000_000.0 / DAY);
	}

	@Test
	void nBelowTheFloorJumpsToIt() {
		Result result = NSolver.solve(input(shows(9_000), 1_000_000, 0.011, 1.0, Duration.ZERO));
		
		assertEquals(NSolver.N_MIN, result.n(), 1e-12);
	}
	
	@Test
	void withoutLearnedEntriesOnlyTheStretchRelaxes() {
		Result result = NSolver.solve(input(List.of(), 1_000, 0.7, 2.0, Duration.ZERO));

		assertEquals(0.7, result.n(), 1e-12);
		assertEquals(2.0 / NSolver.S_STEP, result.s(), 1e-12);
	}
}
