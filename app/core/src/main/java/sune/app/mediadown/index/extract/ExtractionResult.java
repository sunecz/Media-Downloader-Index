package sune.app.mediadown.index.extract;

public final record ExtractionResult(int processed, int failures, boolean interrupted) {
	
	public boolean isClean() {
		return failures == 0 && !interrupted;
	}
}
