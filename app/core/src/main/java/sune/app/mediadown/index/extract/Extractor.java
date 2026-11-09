package sune.app.mediadown.index.extract;

import java.net.URI;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedDeque;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.util.CheckedRunnable;

@Component
public class Extractor implements ExtractionScope {
	
	private static final Logger logger = LoggerFactory.getLogger(Extractor.class);
	
	private final Deque<Entry> nodes = new ConcurrentLinkedDeque<>();
	private final List<ExtractionBatch> batches = new ArrayList<>();
	private final ExtractionContext context;
	
	private int processed;
	private int failures;
	
	public Extractor(ExtractionContext context) {
		this.context = context;
	}
	
	protected boolean loop() {
		for(Entry entry;
				!Thread.currentThread().isInterrupted()
					&& (entry = nodes.pollFirst()) != null;) {
			extract(entry);
		}
		
		return nodes.isEmpty();
	}
	
	protected void extract(Entry entry) {
		++processed;
		boolean failed = false;
		
		try {
			extract(entry.node());
		} catch(Exception ex) {
			failed = true;
			++failures;
			logger.error("", ex);
		}
		
		if(entry.batch() != null) {
			entry.batch().nodeDone(failed);
		}
	}
	
	private void extract(ExtractNode node) throws Exception {
		URI key = node.archiveKey();
		boolean replay = context.mode() == ExtractionMode.REINDEX;
		
		try(Archive.Scope scope = key == null ? null : replay ? Archive.replay(key) : Archive.record(key)) {
			if(replay && key != null && scope == null) {
				logger.info("No snapshot, skipped: {}", key);
				return;
			}
			
			node.extract(this, context);
		}
	}
	
	public ExtractionResult process() {
		processed = 0;
		failures = 0;
		context.resetChangeCount();
		
		boolean completed = false;
		
		try {
			completed = loop(); // Run the loop in-place in the same thread
		} finally {
			nodes.clear();
			
			// Abort the batches left unfinished by an interrupt
			for(ExtractionBatch batch : List.copyOf(batches)) {
				batch.abort();
			}
			
			batches.clear();
		}
		
		return new ExtractionResult(processed, failures, !completed);
	}
	
	public void addNode(ExtractNode node) {
		addNode(node, null);
	}
	
	void addNode(ExtractNode node, ExtractionBatch batch) {
		nodes.addLast(new Entry(Objects.requireNonNull(node), batch));
	}
	
	@Override
	public ExtractionBatch batch(CheckedRunnable onCommit, CheckedRunnable onDiscard) {
		ExtractionBatch batch = new ExtractionBatch(this, onCommit, onDiscard);
		batches.add(batch);
		return batch;
	}
	
	void batchFinished(ExtractionBatch batch) {
		batches.remove(batch);
	}
	
	void callbackFailed(Exception ex) {
		++failures;
		logger.error("", ex);
	}
	
	@Override
	public ExtractionContext context() {
		return context;
	}
	
	protected static final record Entry(ExtractNode node, ExtractionBatch batch) {
	}
}
