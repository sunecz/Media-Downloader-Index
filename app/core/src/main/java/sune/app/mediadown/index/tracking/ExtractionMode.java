package sune.app.mediadown.index.tracking;

import java.util.Locale;

/** The action run once on start, before the worker, see {@code APP_INITIAL_RUN}. */
public enum ExtractionMode {

	/** No action. */
	NORMAL,
	/** Makes all active entries due, refetched at the budget pace. */
	FULL,
	/**
	 * Re-extracts all active archived entries from their snapshots, without requests, keeping the
	 * scheduling and the sync state.
	 */
	REINDEX;

	public static ExtractionMode of(String name) {
		return name == null || name.isBlank() ? NORMAL : valueOf(name.strip().toUpperCase(Locale.ROOT));
	}
}
