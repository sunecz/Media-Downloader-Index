package sune.app.mediadown.index.listing;

import java.net.URI;
import java.util.List;

import sune.app.mediadown.index.tracking.EntryContext.Listed;

/** Lists the children of a listing, e.g. the programs of a website's program page. */
@FunctionalInterface
public interface Lister {

	/** @return the children in order, each once */
	List<Listed> list(URI uri) throws Exception;
}
