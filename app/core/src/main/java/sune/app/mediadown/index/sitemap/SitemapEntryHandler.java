package sune.app.mediadown.index.sitemap;

import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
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

	private List<Listed> download(URI uri) throws Exception {
		Request request = requests.apply(uri)
			.header("Accept-Encoding", "gzip")
			.GET();
		Path file = Files.createTempFile("sitemap_", ".xml");

		try {
			Sitemap sitemap;

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, uri);
				}

				InputStream stream = response.stream();
				String encoding = response.headers()
					.firstValue("Content-Encoding")
					.map(String::toLowerCase)
					.orElse(null);

				if("gzip".equals(encoding)) {
					stream = new GZIPInputStream(stream);
				}

				sitemap = Sitemap.of(stream, file);
			}

			List<Listed> children = new ArrayList<>();

			try(SitemapUrlIterator it = sitemap.iterator()) {
				while(it.hasNext()) {
					SitemapUrlEntry entry = it.next();
					OffsetDateTime lastmod = entry.lastmod() == null ? null : entry.lastmod().atOffset(ZoneOffset.UTC);
					children.add(Listed.ofTimestamp(entry.loc(), lastmod));
				}
			}

			return children;
		} finally {
			Files.deleteIfExists(file);
		}
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		List<Listed> children = download(uri);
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
