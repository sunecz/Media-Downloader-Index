package sune.app.mediadown.index.extract;

import sune.app.mediadown.index.util.CheckedRunnable;

public interface ExtractionScope {
	
	ExtractionContext context();
	
	ExtractionBatch batch(CheckedRunnable onCommit, CheckedRunnable onDiscard);
}
