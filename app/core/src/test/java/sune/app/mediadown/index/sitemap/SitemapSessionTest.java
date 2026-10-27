package sune.app.mediadown.index.sitemap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SitemapSessionTest {
	
	@TempDir
	Path dir;
	
	private static List<String> names(Path dir) throws Exception {
		try(Stream<Path> files = Files.list(dir)) {
			return files.map((p) -> p.getFileName().toString()).sorted().toList();
		}
	}
	
	@Test
	void cleanRunReplacesBaselineWithTheVerbatimDownload() throws Exception {
		Files.writeString(dir.resolve("s.xml"), SitemapTestUtils.xml("https://a/old|2024"));
		
		SitemapSession session = new SitemapSession(dir, "s");
		byte[] downloaded = SitemapTestUtils.xml("https://a/new|2025").getBytes(StandardCharsets.UTF_8);
		Files.write(session.currentFile(), downloaded);
		
		session.commit();
		
		assertArrayEquals(downloaded, Files.readAllBytes(dir.resolve("s.xml")));
		assertEquals(List.of("s.xml"), names(dir));
	}
	
	@Test
	void discardKeepsBaseline() throws Exception {
		byte[] baseline = SitemapTestUtils.xml("https://a/old|2024").getBytes(StandardCharsets.UTF_8);
		Files.write(dir.resolve("s.xml"), baseline);
		
		SitemapSession session = new SitemapSession(dir, "s");
		Files.writeString(session.currentFile(), "<html/>");
		session.discard();
		
		assertArrayEquals(baseline, Files.readAllBytes(dir.resolve("s.xml")));
		assertEquals(List.of("s.xml"), names(dir));
	}
	
	@Test
	void discardAfterCommitKeepsTheNewBaseline() throws Exception {
		SitemapSession session = new SitemapSession(dir, "s");
		byte[] downloaded = SitemapTestUtils.xml("https://a/new|2025").getBytes(StandardCharsets.UTF_8);
		Files.write(session.currentFile(), downloaded);
		
		session.commit();
		session.discard();
		
		assertArrayEquals(downloaded, Files.readAllBytes(dir.resolve("s.xml")));
		assertEquals(List.of("s.xml"), names(dir));
	}
	
	@Test
	void createsMissingDirectoryAndCleansLeftover() throws Exception {
		Path sub = dir.resolve("a/b");
		Files.createDirectories(sub);
		Files.writeString(sub.resolve("s.xml.new"), "leftover");
		Files.writeString(sub.resolve("s.xml"), "baseline");
		
		new SitemapSession(sub, "s");
		assertEquals(List.of("s.xml"), names(sub));
		
		Path created = dir.resolve("x/y/z");
		new SitemapSession(created, "s");
		assertTrue(Files.isDirectory(created));
	}
}
