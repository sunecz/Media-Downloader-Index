package sune.app.mediadown.index.sitemap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sune.app.mediadown.index.extract.ProgramState;

class SitemapProcessorTest {
	
	@TempDir
	Path dir;
	
	private static ProgramState state(String updated, boolean active) {
		return new ProgramState(updated == null ? null : OffsetDateTime.parse(updated), active);
	}
	
	private static SitemapUrlEntry entry(String lastmod) {
		return new SitemapUrlEntry.Builder().setLoc("https://a/1").setLastmod(lastmod).build();
	}
	
	@Test
	void needsSyncWhenUnknownOrInactive() {
		assertTrue(SitemapProcessor.needsSync(entry("2024-01-01"), null));
		assertTrue(SitemapProcessor.needsSync(entry("2024-01-01"), state("2025-01-01T00:00:00Z", false)));
	}
	
	@Test
	void needsSyncOnlyWhenDataAreOlderThanLastmod() {
		SitemapUrlEntry entry = entry("2024-05-01T10:00:00Z");
		assertTrue(SitemapProcessor.needsSync(entry, state("2024-05-01T09:59:59Z", true)));
		assertFalse(SitemapProcessor.needsSync(entry, state("2024-05-01T10:00:00Z", true)));
		assertFalse(SitemapProcessor.needsSync(entry, state("2024-06-01T00:00:00Z", true)));
	}
	
	@Test
	void unknownLastmodOrUpdateMeansSync() {
		assertTrue(SitemapProcessor.needsSync(entry(null), state("2025-01-01T00:00:00Z", true)));
		assertTrue(SitemapProcessor.needsSync(entry("garbage"), state("2025-01-01T00:00:00Z", true)));
		assertTrue(SitemapProcessor.needsSync(entry("2024-01-01"), state(null, true)));
	}
	
	@Test
	void dateOnlyLastmodIsCurrentOnlyAfterTheDayEnded() {
		SitemapUrlEntry entry = entry("2024-05-01");
		assertTrue(SitemapProcessor.needsSync(entry, state("2024-05-01T23:00:00Z", true)));
		assertFalse(SitemapProcessor.needsSync(entry, state("2024-05-02T00:00:00Z", true)));
	}
	
	@Test
	void selectsStaleEntriesAndRemovedActiveEntries() throws Exception {
		Sitemap baseline = SitemapTestUtils.sitemap(
			dir.resolve("baseline.xml"),
			"https://a/same|2024-01-01", "https://a/failed|2024-01-01", "https://a/gone|2024-01-01",
			"https://a/gone-inactive|2024-01-01", "https://a/gone-unknown|2024-01-01"
		);
		Sitemap current = SitemapTestUtils.sitemap(
			dir.resolve("current.xml"),
			"https://a/same|2024-01-01", "https://a/failed|2024-03-01", "https://a/new|2024-03-01",
			"https://a/changed|2024-03-01"
		);
		Map<URI, ProgramState> states = Map.of(
			URI.create("https://a/same"), state("2024-06-01T00:00:00Z", true),
			URI.create("https://a/failed"), state("2024-02-01T00:00:00Z", true),
			URI.create("https://a/changed"), state("2024-02-01T00:00:00Z", true),
			URI.create("https://a/gone"), state("2024-02-01T00:00:00Z", true),
			URI.create("https://a/gone-inactive"), state("2024-02-01T00:00:00Z", false)
		);
		
		List<String> selected = new ArrayList<>();
		SitemapProcessor<String> processor = new SitemapProcessor<>(baseline, current, states) {
			
			@Override
			public String processEntry(SitemapUrlEntry entry, SitemapUrlEntryType type) {
				return type + " " + entry.loc();
			}
		};
		
		processor.process(selected::add);
		
		assertEquals(List.of(
			"SYNC https://a/failed",
			"SYNC https://a/new",
			"SYNC https://a/changed",
			"REMOVED https://a/gone"
		), selected);
	}
	
	@Test
	void forceSelectsAllCurrentEntries() throws Exception {
		Sitemap sitemap = SitemapTestUtils.sitemap(
			dir.resolve("sitemap.xml"), "https://a/same|2024-01-01", "https://a/new|2024-03-01"
		);
		Map<URI, ProgramState> states = Map.of(
			URI.create("https://a/same"), state("2024-06-01T00:00:00Z", true)
		);
		
		List<String> selected = new ArrayList<>();
		SitemapProcessor<String> processor = new SitemapProcessor<>(sitemap, sitemap, states, true) {
			
			@Override
			public String processEntry(SitemapUrlEntry entry, SitemapUrlEntryType type) {
				return type + " " + entry.loc();
			}
		};
		
		processor.process(selected::add);
		
		assertEquals(List.of("SYNC https://a/same", "SYNC https://a/new"), selected);
	}
	
	@Test
	void failingEntryDoesNotStopTheOthers() throws Exception {
		Sitemap baseline = SitemapTestUtils.sitemap(dir.resolve("baseline.xml"));
		Sitemap current = SitemapTestUtils.sitemap(
			dir.resolve("current.xml"),
			"https://a/1|2024-01-01", "https://a/bad|2024-01-01", "https://a/2|2024-01-01",
			"https://a/worse|2024-01-01", "https://a/3|2024-01-01"
		);
		
		List<String> selected = new ArrayList<>();
		SitemapProcessor<String> processor = new SitemapProcessor<>(baseline, current, Map.of()) {
			
			@Override
			public String processEntry(SitemapUrlEntry entry, SitemapUrlEntryType type) {
				if(entry.loc().toString().endsWith("bad") || entry.loc().toString().endsWith("worse")) {
					throw new IllegalArgumentException(entry.loc().toString());
				}
				
				return entry.loc().toString();
			}
		};
		
		Exception thrown = assertThrows(IllegalArgumentException.class, () -> processor.process(selected::add));
		
		assertEquals(List.of("https://a/1", "https://a/2", "https://a/3"), selected);
		assertEquals("https://a/bad", thrown.getMessage());
		assertEquals(1, thrown.getSuppressed().length);
	}
}
