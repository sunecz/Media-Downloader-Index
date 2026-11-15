package sune.app.mediadown.index;

import sune.app.mediadown.index.tracking.EntryRegistrar;

public interface Website {

	/** Registers the website's entry handlers and seed entries (e.g. sitemaps). */
	void register(EntryRegistrar registrar);

	String name();
	String title();
}
