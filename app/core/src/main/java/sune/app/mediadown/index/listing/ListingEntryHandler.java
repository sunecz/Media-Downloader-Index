package sune.app.mediadown.index.listing;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.sitemap.SitemapEntryHandler;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.Outcome;

/**
 * Handles listing entries, like a sitemap but for pages and APIs: the lister's children become the
 * entry's children of the given kind. An empty listing while children are active fails the fetch.
 */
public final class ListingEntryHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(ListingEntryHandler.class);

	private final String childKind;
	private final Lister lister;

	public ListingEntryHandler(String childKind, Lister lister) {
		this.childKind = Objects.requireNonNull(childKind);
		this.lister = Objects.requireNonNull(lister);
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		List<Listed> children = lister.list(uri);
		logger.info("Listing {}: {} entries of {}", uri, children.size(), childKind);

		return Outcome.ok(null, (c) -> {
			EntryContext.Result result = c.discovery().sync(childKind, children);
			logger.info(
				"Listing {}: inserted={}, reactivated={}, hinted={}, deactivated={}",
				uri, result.inserted(), result.reactivated(), result.hinted(), result.deactivated()
			);
			return result.changed();
		});
	}

	@Override
	public Duration defaultMaxInterval() {
		return SitemapEntryHandler.DEFAULT_MAX_INTERVAL;
	}
}
