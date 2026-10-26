package sune.app.mediadown.index.extract;

import java.util.Objects;

import sune.app.mediadown.index.util.CheckedRunnable;

/**
 * Nodes whose results are valid only together. It is committed only when {@link #complete()} was
 * called before closing and all the nodes succeeded, otherwise it is discarded.
 */
public final class ExtractionBatch implements AutoCloseable {
	
	private final Extractor extractor;
	private final CheckedRunnable onCommit;
	private final CheckedRunnable onDiscard;
	
	private int pending;
	private boolean completed;
	private boolean failed;
	private boolean sealed;
	private boolean finished;
	
	ExtractionBatch(Extractor extractor, CheckedRunnable onCommit, CheckedRunnable onDiscard) {
		this.extractor = Objects.requireNonNull(extractor);
		this.onCommit = Objects.requireNonNull(onCommit);
		this.onDiscard = Objects.requireNonNull(onDiscard);
	}
	
	private final void finish(boolean aborted) {
		if(finished) {
			return;
		}
		
		finished = true;
		extractor.batchFinished(this);
		
		boolean success = completed && !failed && !aborted;
		
		if(success) {
			try {
				onCommit.run();
			} catch(Exception ex) {
				success = false;
				extractor.callbackFailed(ex);
			}
		}
		
		if(!success) {
			try {
				onDiscard.run();
			} catch(Exception ex) {
				extractor.callbackFailed(ex);
			}
		}
	}
	
	private final void finishIfDone() {
		if(sealed && pending == 0) {
			finish(false);
		}
	}
	
	void nodeDone(boolean nodeFailed) {
		--pending;
		failed |= nodeFailed;
		finishIfDone();
	}
	
	void abort() {
		finish(true);
	}
	
	public void add(ProgramExtractNode node) {
		Objects.requireNonNull(node);
		
		if(completed || sealed) {
			throw new IllegalStateException("Batch is completed or closed");
		}
		
		++pending;
		extractor.addNode(node, this);
	}
	
	public void complete() {
		completed = true;
	}
	
	@Override
	public void close() {
		sealed = true;
		finishIfDone();
	}
}
