package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.net.URI;
import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.program.ProgramEntryHandler.TypedHydrator;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.LinkedDataHydrator;

class PayloadHandoffTest {

	private static final URI URI_A = URI.create("https://test.example/a");
	private static final Payload PAYLOAD = Payload.ofData(JSON.read("{\"channels\": [\"serial\"]}"));

	@Test
	void listedWithoutAPayloadHasAnEmptyOne() {
		assertEquals(Payload.EMPTY, Listed.of(URI_A).payload());
		assertEquals(Payload.EMPTY, new Listed(URI_A, "v", null).payload());
		assertEquals(Payload.EMPTY, new Listed(URI_A, "v", null, null).payload());
	}

	@Test
	void listedCopiesKeepTheOtherComponents() {
		OffsetDateTime time = OffsetDateTime.parse("2026-01-02T03:04:05Z");
		Listed listed = Listed.ofTimestamp(URI_A, time).withPayload(PAYLOAD);

		Listed moved = listed.withUri(URI.create("https://test.example/b"));

		assertEquals(URI.create("https://test.example/b"), moved.uri());
		assertEquals(listed.version(), moved.version());
		assertEquals(time, moved.changedAt());
		assertEquals(PAYLOAD, moved.payload());
		assertEquals(Payload.EMPTY, listed.withPayload(null).payload());
	}

	@Test
	void resultCountsAPayloadChangeAsAChange() {
		assertEquals(false, new EntryContext.Result(0, 0, 0, 0, 0).changed());
		assertEquals(true, new EntryContext.Result(0, 0, 0, 0, 1).changed());
	}

	@Test
	void typedHydratorIgnoresThePayloadByDefault() throws Exception {
		Movie movie = new Movie();
		TypedHydrator hydrator = (_) -> movie;

		assertSame(movie, hydrator.hydrate(URI_A, PAYLOAD));
	}

	@Test
	void linkedDataHydratorIgnoresThePayloadByDefault() throws Exception {
		LinkedDataHydrator hydrator = new LinkedDataHydrator() {

			@Override
			@SuppressWarnings("unchecked")
			public <T> T hydrate(T object) {
				((Program) object).title("hydrated");
				return object;
			}
		};

		assertEquals("hydrated", hydrator.hydrate(new Movie(), PAYLOAD).title());
	}
}
