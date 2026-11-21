package sune.app.mediadown.index.sitemap;

import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.zip.GZIPInputStream;

import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.tracking.EntryContext.Listed;

/** Downloads a sitemap document and lists its entries. */
final class SitemapDownload {

	private SitemapDownload() {
	}

	/** @return the entries accepted by the filter, versioned by their lastmod */
	static List<Listed> listed(
			URI uri,
			Function<URI, Request.Builder> requests,
			SitemapUrlIterator.Type type,
			Predicate<URI> filter
	) throws Exception {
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
					.map((value) -> value.toLowerCase(Locale.ROOT))
					.orElse(null);

				if("gzip".equals(encoding)) {
					stream = new GZIPInputStream(stream);
				}

				sitemap = Sitemap.of(stream, file);
			}

			return listed(sitemap, type, filter);
		} finally {
			Files.deleteIfExists(file);
		}
	}

	static List<Listed> listed(Sitemap sitemap, SitemapUrlIterator.Type type, Predicate<URI> filter)
			throws Exception {
		List<Listed> children = new ArrayList<>();

		try(SitemapUrlIterator it = sitemap.iterator(type)) {
			while(it.hasNext()) {
				SitemapUrlEntry entry = it.next();

				if(!filter.test(entry.loc())) {
					continue;
				}

				OffsetDateTime lastmod = entry.lastmod() == null ? null : entry.lastmod().atOffset(ZoneOffset.UTC);
				children.add(Listed.ofTimestamp(entry.loc(), lastmod));
			}
		}

		return children;
	}
}
