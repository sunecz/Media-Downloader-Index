package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.tracking.Worker.Pacer;

class PacerTest {

	private static final long SECOND = 1_000_000_000L;

	@Test
	void tokensBuildUpToTheCapacityWhileFewerSlotsAreFree() {
		Pacer pacer = new Pacer(0L);
		assertEquals(1, pacer.take(1.0, 4, 1, 0L));
		assertEquals(1, pacer.take(1.0, 4, 1, 10 * SECOND));
		assertEquals(3, pacer.take(1.0, 4, 4, 10 * SECOND));
		assertEquals(0, pacer.take(1.0, 4, 4, 10 * SECOND));
	}

	@Test
	void refundedTokensCanBeTakenAgain() {
		Pacer pacer = new Pacer(0L);
		assertEquals(1, pacer.take(1.0, 1, 1, 0L));
		pacer.refund(1);
		assertEquals(1, pacer.take(1.0, 1, 1, 0L));
	}

	@Test
	void untilTokenFollowsTheRate() {
		Pacer pacer = new Pacer(0L);
		assertEquals(1, pacer.take(0.5, 1, 1, 0L));
		assertEquals(Duration.ofSeconds(2), pacer.untilToken(0.5, 0L));
		assertEquals(Duration.ofSeconds(1), pacer.untilToken(0.5, SECOND));
		assertEquals(Duration.ZERO, pacer.untilToken(0.5, 3 * SECOND));
	}
}
