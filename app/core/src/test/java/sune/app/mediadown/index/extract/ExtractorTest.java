package sune.app.mediadown.index.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.util.CheckedRunnable;

class ExtractorTest {
	
	private static Extractor extractor() {
		return new Extractor(new ExtractionContext(null, null, null));
	}
	
	private static ProgramExtractNode node(CheckedRunnable action) {
		return new ProgramExtractNode(new Movie()) {
			
			@Override
			public void extract(Extractor extractor, ExtractionContext context) throws Exception {
				action.run();
			}
		};
	}
	
	private static ProgramExtractNode node(List<String> events, String name) {
		return node(() -> events.add(name));
	}
	
	private static ProgramExtractNode failing(List<String> events, String name) {
		return node(() -> { events.add(name); throw new IllegalStateException(name); });
	}
	
	private static ExtractionBatch batch(Extractor extractor, List<String> events, String name) {
		return extractor.batch(() -> events.add(name + ":commit"), () -> events.add(name + ":discard"));
	}
	
	@Test
	void batchIsCommittedAfterAllItsNodesWhenNoneFailed() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		try(ExtractionBatch batch = batch(extractor, events, "b")) {
			batch.add(node(events, "1"));
			batch.add(node(events, "2"));
			batch.complete();
		}
		
		extractor.process();
		
		assertEquals(List.of("1", "2", "b:commit"), events);
	}
	
	@Test
	void failingNodeDiscardsTheBatchButTheSiblingsStillRun() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		try(ExtractionBatch batch = batch(extractor, events, "b")) {
			batch.add(node(events, "1"));
			batch.add(failing(events, "2"));
			batch.add(node(events, "3"));
			batch.complete();
		}
		
		ExtractionResult result = extractor.process();
		
		assertEquals(List.of("1", "2", "3", "b:discard"), events);
		assertEquals(1, result.failures());
	}
	
	@Test
	void batchesAreIndependent() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		try(ExtractionBatch a = batch(extractor, events, "a");
				ExtractionBatch b = batch(extractor, events, "b")) {
			a.add(failing(events, "a1"));
			b.add(node(events, "b1"));
			a.add(node(events, "a2"));
			a.complete();
			b.complete();
		}
		
		extractor.process();
		
		assertEquals(List.of("a1", "b1", "b:commit", "a2", "a:discard"), events);
	}
	
	@Test
	void failureOutsideOfBatchesDoesNotAffectThem() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		extractor.addNode((e, c) -> { throw new IllegalStateException("outside"); });
		
		try(ExtractionBatch batch = batch(extractor, events, "b")) {
			batch.add(node(events, "1"));
			batch.complete();
		}
		
		extractor.process();
		
		assertEquals(List.of("1", "b:commit"), events);
	}
	
	@Test
	void throwingCallbackDoesNotStopTheLoopOrOtherBatches() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		try(ExtractionBatch a = extractor.batch(
					() -> { throw new IllegalStateException("commit"); },
					() -> events.add("a:discard")
				);
				ExtractionBatch b = batch(extractor, events, "b")) {
			a.add(node(events, "a1"));
			b.add(node(events, "b1"));
			a.complete();
			b.complete();
		}
		
		ExtractionResult result = extractor.process();
		
		assertEquals(List.of("a1", "a:discard", "b1", "b:commit"), events);
		assertEquals(1, result.failures());
	}
	
	@Test
	void emptyCompletedBatchIsCommittedImmediately() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		try(ExtractionBatch batch = batch(extractor, events, "b")) {
			batch.complete();
		}
		
		assertEquals(List.of("b:commit"), events);
	}
	
	@Test
	void batchClosedWithoutCompleteIsDiscardedButNodesAlreadyAddedStillRun() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		try(ExtractionBatch batch = batch(extractor, events, "b")) {
			batch.add(node(events, "1"));
			batch.add(node(events, "2"));
		}
		
		extractor.process();
		
		assertEquals(List.of("1", "2", "b:discard"), events);
	}
	
	@Test
	void exceptionInTheBodyDiscardsTheBatch() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		assertThrows(IllegalStateException.class, () -> {
			try(ExtractionBatch batch = batch(extractor, events, "b")) {
				batch.add(node(events, "1"));
				throw new IllegalStateException("could not set up");
			}
		});
		
		extractor.process();
		
		assertEquals(List.of("1", "b:discard"), events);
	}
	
	@Test
	void nodesCannotBeAddedAfterCompleteOrClose() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		ExtractionBatch batch = batch(extractor, events, "b");
		batch.complete();
		assertThrows(IllegalStateException.class, () -> batch.add(node(events, "1")));
		batch.close();
		assertThrows(IllegalStateException.class, () -> batch.add(node(events, "2")));
	}
	
	@Test
	void failingParentDoesNotRemoveTheChildrenItAlreadyAdded() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		extractor.addNode((e, c) -> {
			try(ExtractionBatch batch = batch(e, events, "b")) {
				batch.add(node(events, "child"));
				batch.complete();
			}
			
			throw new IllegalStateException("parent");
		});
		extractor.addNode((e, c) -> events.add("sibling"));
		
		ExtractionResult result = extractor.process();
		
		assertEquals(List.of("sibling", "child", "b:commit"), events);
		assertEquals(1, result.failures());
	}
	
	@Test
	void unclosedBatchIsDiscardedAtTheEnd() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		ExtractionBatch batch = batch(extractor, events, "b");
		batch.add(node(events, "1"));
		batch.complete();
		
		extractor.process();
		
		assertEquals(List.of("1", "b:discard"), events);
	}
	
	@Test
	void interruptedRunDiscardsTheBatch() {
		Extractor extractor = extractor();
		List<String> events = new ArrayList<>();
		
		try(ExtractionBatch batch = batch(extractor, events, "b")) {
			batch.add(node(() -> { events.add("1"); Thread.currentThread().interrupt(); }));
			batch.add(node(events, "2"));
			batch.complete();
		}
		
		ExtractionResult result = extractor.process();
		Thread.interrupted(); // Clear the flag
		
		assertTrue(result.interrupted());
		assertEquals(List.of("1", "b:discard"), events);
	}
	
	@Test
	void failingNodeDoesNotStopTheOthersButIsCounted() {
		Extractor extractor = extractor();
		List<String> order = new ArrayList<>();
		
		extractor.addNode((e, c) -> order.add("a"));
		extractor.addNode((e, c) -> { throw new IllegalStateException("boom"); });
		extractor.addNode((e, c) -> order.add("c"));
		
		ExtractionResult result = extractor.process();
		
		assertEquals(List.of("a", "c"), order);
		assertEquals(3, result.processed());
		assertEquals(1, result.failures());
		assertFalse(result.isClean());
	}
	
	@Test
	void nodesAddedByNodesRunAfterTheExistingOnes() {
		Extractor extractor = extractor();
		List<String> order = new ArrayList<>();
		
		extractor.addNode((e, c) -> { order.add("a"); e.addNode((e2, c2) -> order.add("a1")); });
		extractor.addNode((e, c) -> order.add("b"));
		
		assertTrue(extractor.process().isClean());
		assertEquals(List.of("a", "b", "a1"), order);
	}
	
	@Test
	void interruptedRunReportsItAndDoesNotLeaveNodesForTheNextRun() {
		Extractor extractor = extractor();
		List<String> order = new ArrayList<>();
		
		extractor.addNode((e, c) -> { order.add("a"); Thread.currentThread().interrupt(); });
		extractor.addNode((e, c) -> order.add("b"));
		
		ExtractionResult result = extractor.process();
		Thread.interrupted(); // Clear the flag
		
		assertTrue(result.interrupted());
		assertFalse(result.isClean());
		assertEquals(List.of("a"), order);
		
		ExtractionResult next = extractor.process();
		assertEquals(0, next.processed());
		assertTrue(next.isClean());
		assertEquals(List.of("a"), order);
	}
}
