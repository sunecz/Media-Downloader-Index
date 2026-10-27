package sune.app.mediadown.index.sitemap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class SitemapUrlEntryTest {
	
	private static Instant lastmod(String value) {
		return new SitemapUrlEntry.Builder().setLoc("https://a/").setLastmod(value).build().lastmod();
	}
	
	@Test
	void fullDateTimeWithOffset() {
		assertEquals(Instant.parse("2024-05-01T10:00:00Z"), lastmod("2024-05-01T12:00:00+02:00"));
		assertEquals(Instant.parse("2024-05-01T10:00:00Z"), lastmod("2024-05-01T10:00:00Z"));
		assertEquals(Instant.parse("2024-05-01T10:00:00Z"), lastmod("2024-05-01T10:00Z"));
	}
	
	@Test
	void dateTimeWithoutOffsetIsUtc() {
		assertEquals(Instant.parse("2024-05-01T10:00:00Z"), lastmod("2024-05-01T10:00:00"));
	}
	
	@Test
	void datePeriodsEndAfterTheWholePeriod() {
		assertEquals(Instant.parse("2024-05-02T00:00:00Z"), lastmod("2024-05-01"));
		assertEquals(Instant.parse("2024-06-01T00:00:00Z"), lastmod("2024-05"));
		assertEquals(Instant.parse("2025-01-01T00:00:00Z"), lastmod("2024"));
	}
	
	@Test
	void missingOrInvalidIsUnknown() {
		assertNull(lastmod(null));
		assertNull(lastmod("yesterday"));
		assertNull(lastmod(""));
		assertNull(lastmod("2024-13-01"));
	}
}
