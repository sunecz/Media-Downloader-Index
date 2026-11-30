package sune.app.mediadown.index.sitemap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sune.app.mediadown.index.tracking.EntryContext.Listed;

class FlatSitemapIndexEntryHandlerTest {

	private static final String INDEX = """
		<?xml version="1.0" encoding="UTF-8"?>
		<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\
		<sitemap><loc>https://a/sitemap/123/sitemap_programme_1.xml</loc><lastmod>2026-11-21T00:34:17+01:00</lastmod></sitemap>\
		<sitemap><loc>https://a/sitemap/123/sitemap_episode_1.xml</loc></sitemap>\
		<sitemap><loc>https://a/sitemap/123/sitemap_programme_2.xml</loc></sitemap>\
		</sitemapindex>
		""";

	private static final Predicate<URI> PROGRAMMES = SitemapIndexEntryHandler.withFileName(
		Pattern.compile("^sitemap_programme_\\d+\\.xml$")
	);

	private static Listed listed(String uri, String lastmod) {
		return Listed.ofTimestamp(URI.create(uri), lastmod == null ? null : OffsetDateTime.parse(lastmod));
	}

	private static FlatSitemapIndexEntryHandler handler(Path dir, Map<String, String> documents) {
		return handler(dir, documents, (_) -> true);
	}

	private static FlatSitemapIndexEntryHandler handler(
			Path dir,
			Map<String, String> documents,
			Predicate<URI> urlFilter
	) {
		return new FlatSitemapIndexEntryHandler("movie", PROGRAMMES, urlFilter, (uri, type, filter) -> {
			String content = documents.get(uri.toString());

			if(content == null) {
				throw new IOException("Not found: " + uri);
			}

			Path file = Files.createTempFile(dir, "sitemap_", ".xml");
			Files.writeString(file, content, StandardCharsets.UTF_8);
			return SitemapDownload.listed(Sitemap.of(file), type, filter);
		});
	}

	@Test
	void fileNameFilterMatchesLastSegment() {
		assertTrue(PROGRAMMES.test(URI.create("https://a/sitemap/1795217657/sitemap_programme_2.xml")));
		assertFalse(PROGRAMMES.test(URI.create("https://a/sitemap/1795217657/sitemap_episode_1.xml")));
		assertFalse(PROGRAMMES.test(URI.create("https://a/sitemap_programme_1.xml/other")));
		assertFalse(PROGRAMMES.test(URI.create("https://a/sitemap_programme_1.xml.gz")));
	}

	@Test
	void mergesKeepingOrderAndNewestLastmod() {
		List<Listed> merged = FlatSitemapIndexEntryHandler.merge(List.of(
			List.of(listed("https://a/1", "2026-11-01T00:00:00Z"), listed("https://a/2", null)),
			List.of(listed("https://a/1", "2026-11-05T00:00:00Z"), listed("https://a/3", "2026-11-02T00:00:00Z")),
			List.of(listed("https://a/1", "2026-11-03T00:00:00Z"), listed("https://a/2", "2026-11-04T00:00:00Z"))
		));

		assertEquals(
			List.of(URI.create("https://a/1"), URI.create("https://a/2"), URI.create("https://a/3")),
			merged.stream().map(Listed::uri).toList()
		);
		assertEquals(OffsetDateTime.parse("2026-11-05T00:00:00Z"), merged.get(0).changedAt());
		assertEquals(OffsetDateTime.parse("2026-11-04T00:00:00Z"), merged.get(1).changedAt());
	}

	@Test
	void listsUrlsOfAcceptedSitemaps(@TempDir Path dir) throws Exception {
		FlatSitemapIndexEntryHandler handler = handler(dir, Map.of(
			"https://a/index.xml", INDEX,
			"https://a/sitemap/123/sitemap_programme_1.xml",
				SitemapTestUtils.xml("https://a/p/1|2026-11-20T02:58:12+00:00", "https://a/p/2"),
			"https://a/sitemap/123/sitemap_programme_2.xml",
				SitemapTestUtils.xml("https://a/p/3", "https://a/p/1|2026-11-21T02:58:12+00:00")
		));

		List<Listed> listed = handler.list(URI.create("https://a/index.xml"));

		assertEquals(
			List.of(URI.create("https://a/p/1"), URI.create("https://a/p/2"), URI.create("https://a/p/3")),
			listed.stream().map(Listed::uri).toList()
		);
		assertEquals(OffsetDateTime.parse("2026-11-21T02:58:12Z"), listed.get(0).changedAt());
	}

	@Test
	void skipsUrlsRejectedByTheFilter(@TempDir Path dir) throws Exception {
		FlatSitemapIndexEntryHandler handler = handler(dir, Map.of(
			"https://a/index.xml", INDEX,
			"https://a/sitemap/123/sitemap_programme_1.xml", SitemapTestUtils.xml("https://a/p/1", "https://img/1.jpg"),
			"https://a/sitemap/123/sitemap_programme_2.xml", SitemapTestUtils.xml("https://a/p/2")
		), (loc) -> loc.getPath().startsWith("/p/"));

		assertEquals(
			List.of(URI.create("https://a/p/1"), URI.create("https://a/p/2")),
			handler.list(URI.create("https://a/index.xml")).stream().map(Listed::uri).toList()
		);
	}

	@Test
	void mapsUrlsKeepingTheNewestLastmodAndSkippingNulls(@TempDir Path dir) throws Exception {
		Map<String, String> documents = Map.of(
			"https://a/index.xml", INDEX,
			"https://a/sitemap/123/sitemap_programme_1.xml", SitemapTestUtils.xml(
				"https://a/show/1/10|2026-11-01T00:00:00+00:00",
				"https://a/show/2/20|2026-11-02T00:00:00+00:00",
				"https://a/other/1"
			),
			"https://a/sitemap/123/sitemap_programme_2.xml", SitemapTestUtils.xml(
				"https://a/show/1/11|2026-11-05T00:00:00+00:00",
				"https://a/show/1/12|2026-11-03T00:00:00+00:00"
			)
		);
		Pattern episode = Pattern.compile("^/show/(\\d+)/\\d+$");
		FlatSitemapIndexEntryHandler handler = new FlatSitemapIndexEntryHandler(
			"movie", PROGRAMMES, (_) -> true,
			(uri) -> {
				var matcher = episode.matcher(uri.getPath());
				return matcher.matches() ? URI.create("https://a/show/" + matcher.group(1)) : null;
			},
			(uri, type, filter) -> {
				Path file = Files.createTempFile(dir, "sitemap_", ".xml");
				Files.writeString(file, documents.get(uri.toString()), StandardCharsets.UTF_8);
				return SitemapDownload.listed(Sitemap.of(file), type, filter);
			}
		);

		List<Listed> listed = handler.list(URI.create("https://a/index.xml"));

		assertEquals(
			List.of(URI.create("https://a/show/1"), URI.create("https://a/show/2")),
			listed.stream().map(Listed::uri).toList()
		);
		assertEquals(OffsetDateTime.parse("2026-11-05T00:00:00Z"), listed.get(0).changedAt());
		assertEquals(OffsetDateTime.parse("2026-11-02T00:00:00Z"), listed.get(1).changedAt());
	}

	@Test
	void failedSitemapFailsTheListing(@TempDir Path dir) {
		FlatSitemapIndexEntryHandler handler = handler(dir, Map.of(
			"https://a/index.xml", INDEX,
			"https://a/sitemap/123/sitemap_programme_1.xml", SitemapTestUtils.xml("https://a/p/1")
		));

		assertThrows(IOException.class, () -> handler.list(URI.create("https://a/index.xml")));
	}

	@Test
	void noAcceptedSitemapFailsTheListing(@TempDir Path dir) {
		List<URI> requested = new ArrayList<>();
		FlatSitemapIndexEntryHandler handler = new FlatSitemapIndexEntryHandler(
			"movie", PROGRAMMES, (_) -> true, (uri, _, _) -> {
				requested.add(uri);
				return List.of();
			}
		);

		assertThrows(IllegalStateException.class, () -> handler.list(URI.create("https://a/index.xml")));
		assertEquals(List.of(URI.create("https://a/index.xml")), requested);
	}
}
