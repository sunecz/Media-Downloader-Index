package sune.app.mediadown.index.sitemap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sune.app.mediadown.index.tracking.EntryContext.Listed;

class SitemapIndexTest {

	private static final String INDEX = """
		<?xml version="1.0" encoding="UTF-8"?>
		<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\
		<sitemap><loc>https://a/sitemap?type=article&amp;category=c-1</loc><lastmod>2026-11-20T05:00:27+01:00</lastmod></sitemap>\
		<sitemap><loc>https://a/sitemap?type=movie&amp;category=c-2</loc><lastmod>2026-10-24T05:06:47+02:00</lastmod></sitemap>\
		<sitemap><loc>https://a/sitemap?type=show&amp;category=c-4</loc></sitemap>\
		<sitemap><loc>https://a/sitemap?type=movie&amp;category=c-18</loc><lastmod>2026-10-24</lastmod></sitemap>\
		</sitemapindex>
		""";

	private static List<SitemapUrlEntry> read(String content, SitemapUrlIterator.Type type) throws Exception {
		List<SitemapUrlEntry> entries = new ArrayList<>();
		try(SitemapUrlIterator it = new SitemapUrlIterator(
				new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)), type
		)) {
			it.forEachRemaining(entries::add);
		}
		return entries;
	}

	@Test
	void readsIndexLocAndLastmod() throws Exception {
		List<SitemapUrlEntry> entries = read(INDEX, SitemapUrlIterator.Type.INDEX);
		assertEquals(4, entries.size());
		assertEquals(URI.create("https://a/sitemap?type=movie&category=c-2"), entries.get(1).loc());
		assertEquals(Instant.parse("2026-10-24T03:06:47Z"), entries.get(1).lastmod());
		assertNull(entries.get(2).lastmod());
	}

	@Test
	void indexIsRejectedAsUrlSetAndViceVersa() {
		assertThrows(RuntimeException.class, () -> read(INDEX, SitemapUrlIterator.Type.URLSET));
		assertThrows(RuntimeException.class, () -> read(SitemapTestUtils.xml("https://a/1"), SitemapUrlIterator.Type.INDEX));
	}

	@Test
	void listsOnlyFilteredSitemapsWithVersions(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("index.xml");
		Files.writeString(file, INDEX, StandardCharsets.UTF_8);
		Sitemap sitemap = Sitemap.of(file);

		Predicate<URI> movies = SitemapIndexEntryHandler.withQueryParameter("type", "movie");
		List<Listed> listed = SitemapDownload.listed(sitemap, SitemapUrlIterator.Type.INDEX, movies);

		assertEquals(List.of(
			URI.create("https://a/sitemap?type=movie&category=c-2"),
			URI.create("https://a/sitemap?type=movie&category=c-18")
		), listed.stream().map(Listed::uri).toList());
		assertEquals(
			Instant.parse("2026-10-24T03:06:47Z").atOffset(ZoneOffset.UTC),
			listed.get(0).changedAt()
		);
	}

	@Test
	void queryParameterFilterMatchesExactly() {
		Predicate<URI> shows = SitemapIndexEntryHandler.withQueryParameter("type", "show");
		assertTrue(shows.test(URI.create("https://a/sitemap?type=show&category=c-4")));
		assertTrue(shows.test(URI.create("https://a/sitemap?category=c-4&type=show")));
		assertFalse(shows.test(URI.create("https://a/sitemap?type=shows")));
		assertFalse(shows.test(URI.create("https://a/sitemap?xtype=show")));
		assertFalse(shows.test(URI.create("https://a/sitemap?flag&category=show")));
		assertFalse(shows.test(URI.create("https://a/sitemap")));
	}
}
