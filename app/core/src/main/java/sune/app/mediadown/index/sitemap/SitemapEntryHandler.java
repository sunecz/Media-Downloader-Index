package sune.app.mediadown.index.sitemap;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.Outcome;

/**
 * Handles sitemap entries: the sitemap's URLs become the entry's children of the given kind. An
 * empty sitemap while children are active fails the fetch.
 */
public final class SitemapEntryHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(SitemapEntryHandler.class);

	/** Default maximum interval of sitemaps. */
	public static final Duration DEFAULT_MAX_INTERVAL = Duration.ofDays(1);

	private final String childKind;
	private final Function<URI, Request.Builder> requests;

	/**
	 * @param childKind the kind of the sitemap's URLs
	 * @param requests  the request of a URI, e.g. with a proxy
	 */
	public SitemapEntryHandler(String childKind, Function<URI, Request.Builder> requests) {
		this.childKind = Objects.requireNonNull(childKind);
		this.requests = Objects.requireNonNull(requests);
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		List<Listed> children = SitemapDownload.listed(uri, requests, SitemapUrlIterator.Type.URLSET, (loc) -> true);
		logger.info("Sitemap {}: {} URLs", uri, children.size());

		return Outcome.ok(null, (c) -> {
			EntryContext.Result result = c.discovery().sync(childKind, children);
			logger.info(
				"Sitemap {}: inserted={}, reactivated={}, hinted={}, deactivated={}",
				uri, result.inserted(), result.reactivated(), result.hinted(), result.deactivated()
			);
			return result.changed();
		});
	}

	@Override
	public Duration defaultMaxInterval() {
		return DEFAULT_MAX_INTERVAL;
	}
}
