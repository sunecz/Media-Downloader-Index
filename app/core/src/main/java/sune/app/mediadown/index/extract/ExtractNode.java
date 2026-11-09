package sune.app.mediadown.index.extract;

import java.net.URI;

public interface ExtractNode {
	
	void extract(Extractor extractor, ExtractionContext context) throws Exception;
	
	/** @return the {@link sune.app.mediadown.index.archive.Archive} key, {@code null} if not archived */
	default URI archiveKey() {
		return null;
	}
}
