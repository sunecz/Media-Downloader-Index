package sune.app.mediadown.index.tracking;

import java.net.URI;

/** What a website registers to be tracked. */
public interface EntryRegistrar {

	/** Registers the handler of the given kind. */
	void handler(String kind, EntryHandler handler);

	/** Registers an always tracked entry, e.g. a sitemap, created on start if missing. */
	void seed(String kind, URI uri);
}
