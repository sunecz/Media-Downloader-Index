package sune.app.mediadown.index.sitemap;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.Outcome;

/**
 * Lists the URLs of all the index's sitemaps accepted by the filter as the index's own children,
 * so they keep their parent even when the sitemaps are renamed or the URLs move between them.
 * A failed sitemap fails the fetch, a partial listing would deactivate its URLs. URLs not accepted
 * by the URL filter are skipped.
 */
public final class FlatSitemapIndexEntryHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(FlatSitemapIndexEntryHandler.class);

	private final String childKind;
	private final Predicate<URI> filter;
	private final Predicate<URI> urlFilter;
	private final Lister lister;

	public FlatSitemapIndexEntryHandler(
			String childKind,
			Predicate<URI> filter,
			Function<URI, Request.Builder> requests
	) {
		this(childKind, filter, (loc) -> true, requests);
	}

	/** @param urlFilter accepts the sitemaps' URLs to be listed */
	public FlatSitemapIndexEntryHandler(
			String childKind,
			Predicate<URI> filter,
			Predicate<URI> urlFilter,
			Function<URI, Request.Builder> requests
	) {
		this(childKind, filter, urlFilter, lister(requests));
	}

	FlatSitemapIndexEntryHandler(String childKind, Predicate<URI> filter, Predicate<URI> urlFilter, Lister lister) {
		this.childKind = Objects.requireNonNull(childKind);
		this.filter = Objects.requireNonNull(filter);
		this.urlFilter = Objects.requireNonNull(urlFilter);
		this.lister = Objects.requireNonNull(lister);
	}

	private static Lister lister(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);
		return (uri, type, filter) -> SitemapDownload.listed(uri, requests, type, filter);
	}

	/** @return the URLs in the listed order, each once with its newest lastmod */
	static List<Listed> merge(List<List<Listed>> listings) {
		Map<URI, Listed> merged = new LinkedHashMap<>();

		for(List<Listed> listing : listings) {
			for(Listed listed : listing) {
				merged.merge(listed.uri(), listed, FlatSitemapIndexEntryHandler::newer);
			}
		}

		return List.copyOf(merged.values());
	}

	private static Listed newer(Listed a, Listed b) {
		if(b.changedAt() == null) return a;
		if(a.changedAt() == null) return b;
		return b.changedAt().isAfter(a.changedAt()) ? b : a;
	}

	List<Listed> list(URI index) throws Exception {
		List<Listed> sitemaps = lister.list(index, SitemapUrlIterator.Type.INDEX, filter);

		if(sitemaps.isEmpty()) {
			throw new IllegalStateException("No accepted sitemaps in " + index);
		}

		List<List<Listed>> listings = new ArrayList<>(sitemaps.size());
		int skipped = 0;

		for(Listed sitemap : sitemaps) {
			List<Listed> listed = lister.list(sitemap.uri(), SitemapUrlIterator.Type.URLSET, (loc) -> true);
			List<Listed> accepted = listed.stream().filter((l) -> urlFilter.test(l.uri())).toList();
			skipped += listed.size() - accepted.size();
			listings.add(accepted);
		}

		List<Listed> children = merge(listings);

		if(skipped > 0) {
			logger.warn("Sitemap index {}: {} URLs skipped by the filter", index, skipped);
		}

		logger.info("Sitemap index {}: {} URLs in {} sitemaps", index, children.size(), sitemaps.size());
		return children;
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		List<Listed> children = list(uri);

		return Outcome.ok(null, (c) -> {
			EntryContext.Result result = c.discovery().sync(childKind, children);
			logger.info(
				"Sitemap index {} ({}): inserted={}, reactivated={}, hinted={}, deactivated={}",
				uri, childKind, result.inserted(), result.reactivated(), result.hinted(), result.deactivated()
			);
			return result.changed();
		});
	}

	@Override
	public Duration defaultMaxInterval() {
		return SitemapEntryHandler.DEFAULT_MAX_INTERVAL;
	}

	@FunctionalInterface
	static interface Lister {

		List<Listed> list(URI uri, SitemapUrlIterator.Type type, Predicate<URI> filter) throws Exception;
	}
}
