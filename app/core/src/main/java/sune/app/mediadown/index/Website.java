package sune.app.mediadown.index;

import sune.app.mediadown.index.extract.ExtractionScope;

public interface Website {
	
	void extract(ExtractionScope scope) throws Exception;
	
	String name();
	String title();
}
