package sune.app.mediadown.index.sitemap;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.Outcome;

/**
 * Lists the index's sitemaps accepted by the filter as children of the given kind, versioned by
 * their lastmod. An entry syncs one kind only, so an index of several kinds is seeded once per kind.
 */
public final class SitemapIndexEntryHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(SitemapIndexEntryHandler.class);

	private final String childKind;
	private final Predicate<URI> filter;
	private final Function<URI, Request.Builder> requests;

	public SitemapIndexEntryHandler(
			String childKind,
			Predicate<URI> filter,
			Function<URI, Request.Builder> requests
	) {
		this.childKind = Objects.requireNonNull(childKind);
		this.filter = Objects.requireNonNull(filter);
		this.requests = Objects.requireNonNull(requests);
	}

	/** @return a filter of the locations whose query has the parameter with the value */
	public static Predicate<URI> withQueryParameter(String name, String value) {
		Objects.requireNonNull(name);
		Objects.requireNonNull(value);

		return (uri) -> {
			String query = uri.getRawQuery();

			if(query == null) {
				return false;
			}

			for(String pair : query.split("&")) {
				int index = pair.indexOf('=');
				String key = index < 0 ? pair : pair.substring(0, index);
				String val = index < 0 ? "" : pair.substring(index + 1);

				if(name.equals(URLDecoder.decode(key, StandardCharsets.UTF_8))
						&& value.equals(URLDecoder.decode(val, StandardCharsets.UTF_8))) {
					return true;
				}
			}

			return false;
		};
	}

	/** @return a filter of the locations whose last path segment matches the pattern */
	public static Predicate<URI> withFileName(Pattern pattern) {
		Objects.requireNonNull(pattern);

		return (uri) -> {
			String path = uri.getPath();

			if(path == null) {
				return false;
			}

			return pattern.matcher(path.substring(path.lastIndexOf('/') + 1)).matches();
		};
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		List<Listed> children = SitemapDownload.listed(uri, requests, SitemapUrlIterator.Type.INDEX, filter);
		logger.info("Sitemap index {}: {} sitemaps of {}", uri, children.size(), childKind);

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
}
