package sune.app.mediadown.index.util;

/**
 * Cleans up linked data obtained from a source before it is stored as the program's source data.
 * Must be deterministic, so that unchanged source data are detected as unchanged.
 */
public interface LinkedDataCleaner {
	
	/** @return Minified JSON of the cleaned-up data. */
	String clean(JSON.JSONCollection data);
}
