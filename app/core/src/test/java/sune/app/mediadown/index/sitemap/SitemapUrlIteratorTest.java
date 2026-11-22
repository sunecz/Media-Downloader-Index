package sune.app.mediadown.index.sitemap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class SitemapUrlIteratorTest {
	
	private static List<SitemapUrlEntry> read(String content) throws Exception {
		List<SitemapUrlEntry> entries = new ArrayList<>();
		try(SitemapUrlIterator it = new SitemapUrlIterator(
				new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8))
		)) {
			it.forEachRemaining(entries::add);
		}
		return entries;
	}
	
	@Test
	void readsLocAndLastmod() throws Exception {
		List<SitemapUrlEntry> entries = read(SitemapTestUtils.xml("https://a/1|2024-01-01", "https://a/2|2024-02-02"));
		assertEquals(List.of(
			new SitemapUrlEntry(URI.create("https://a/1"), Instant.parse("2024-01-02T00:00:00Z")),
			new SitemapUrlEntry(URI.create("https://a/2"), Instant.parse("2024-02-03T00:00:00Z"))
		), entries);
	}
	
	@Test
	void missingLastmodIsNullAndDoesNotLeakFromLoc() throws Exception {
		List<SitemapUrlEntry> entries = read(SitemapTestUtils.xml("https://a/1"));
		assertEquals(1, entries.size());
		assertEquals(URI.create("https://a/1"), entries.get(0).loc());
		assertNull(entries.get(0).lastmod());
	}
	
	@Test
	void ignoresExtensionLocations() throws Exception {
		List<SitemapUrlEntry> entries = read("""
			<?xml version="1.0" encoding="UTF-8"?>
			<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">\
			<url><loc>https://a/1</loc><image:image><image:loc>https://img/1.jpg</image:loc></image:image><lastmod>2024-01-01</lastmod></url>\
			<url><loc>https://a/2</loc><image:loc>https://img/2.jpg</image:loc></url>\
			<url><image:image><image:loc>https://img/3.jpg</image:loc></image:image><loc>https://a/3</loc></url>\
			</urlset>
			""");

		assertEquals(List.of(
			new SitemapUrlEntry(URI.create("https://a/1"), Instant.parse("2024-01-02T00:00:00Z")),
			new SitemapUrlEntry(URI.create("https://a/2"), null),
			new SitemapUrlEntry(URI.create("https://a/3"), null)
		), entries);
	}

	@Test
	void entryWithOnlyAnExtensionLocationIsRejected() {
		assertThrows(RuntimeException.class, () -> read("""
			<urlset xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">\
			<url><image:image><image:loc>https://img/1.jpg</image:loc></image:image></url></urlset>
			"""));
	}

	@Test
	void rejectsNonUrlSetRoot() {
		assertThrows(RuntimeException.class, () -> read("<html><body>Bad Gateway</body></html>"));
	}
	
	@Test
	void rejectsTruncatedDocument() {
		String truncated = SitemapTestUtils.xml("https://a/1|2024-01-01");
		truncated = truncated.substring(0, truncated.length() - 12);
		String content = truncated;
		assertThrows(RuntimeException.class, () -> read(content));
	}
	
	@Test
	void rejectsEntryWithoutLoc() {
		assertThrows(RuntimeException.class, () -> read("<urlset><url><lastmod>2024</lastmod></url></urlset>"));
	}
}
