package sune.app.mediadown.index.util;

import sune.app.mediadown.index.tracking.Payload;

public interface LinkedDataHydrator {
	
	<T> T hydrate(T object) throws Exception;
	
	/** Ignores the payload by default. */
	default <T> T hydrate(T object, Payload payload) throws Exception {
		return hydrate(object);
	}
}
