package sune.app.mediadown.index.extract;

import java.util.Locale;

public enum ExtractionMode {
	
	/** Syncs only the changed entities. */
	NORMAL,
	/** Syncs all entities. */
	FULL,
	/** Syncs all entities from the archive, keeping their sync state. */
	REINDEX;
	
	public static ExtractionMode of(String name) {
		return name == null || name.isBlank() ? NORMAL : valueOf(name.strip().toUpperCase(Locale.ROOT));
	}
	
	public boolean forceSync() {
		return this != NORMAL;
	}
}
