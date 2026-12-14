package sune.app.mediadown.index.archive;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArchiveTest {

	private static final URI KEY = URI.create("https://www.example.com/filmy/a");

	@TempDir
	Path dir;

	@BeforeEach
	void configure() {
		Archive.configure(dir, true);
	}

	@AfterEach
	void stopRecording() {
		Archive.configure(dir, false);
	}

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	private static void record(boolean succeed, String... nameValues) throws Exception {
		try(Archive.Scope scope = Archive.record(KEY)) {
			assertNotNull(scope);
			assertSame(scope, Archive.current());

			for(int i = 0; i < nameValues.length; i += 2) {
				scope.put(nameValues[i], bytes(nameValues[i + 1]));
			}

			if(succeed) {
				Archive.markSucceeded();
			}
		}

		assertNull(Archive.current());
		Archive.awaitWrites();
	}

	private static String replayed(String name) {
		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope, "No snapshot");
			assertTrue(scope.isReplay());
			assertNotNull(scope.capturedAt());
			byte[] data = scope.get(name);
			return data == null ? null : new String(data, StandardCharsets.UTF_8);
		}
	}

	private Path snapshotFile() throws Exception {
		try(Stream<Path> files = Files.walk(dir)) {
			return files.filter((p) -> p.toString().endsWith(".zip")).findFirst().orElse(null);
		}
	}

	@Test
	void replaysEntriesInOrder() throws Exception {
		record(true, "b", "2", "a", "1");

		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope);
			assertEquals(List.of("b", "a"), scope.names());
			assertArrayEquals(bytes("2"), scope.get("b"));
			assertArrayEquals(bytes("1"), scope.get("a"));
			assertNull(scope.get("c"));
		}
	}

	@Test
	void snapshotIsAPlainZip() throws Exception {
		record(true, "web/0.meta", "meta", "web/0.body", "body");

		Path file = snapshotFile();
		assertNotNull(file);

		try(ZipFile zip = new ZipFile(file.toFile())) {
			assertNotNull(zip.getEntry("snapshot.properties"));
			assertArrayEquals(bytes("body"), zip.getInputStream(zip.getEntry("web/0.body")).readAllBytes());
		}
	}

	@Test
	void failedExtractionKeepsLastSnapshot() throws Exception {
		record(true, "a", "first");
		record(false, "a", "second");

		assertEquals("first", replayed("a"));
	}

	@Test
	void succeededExtractionReplacesSnapshot() throws Exception {
		record(true, "a", "first", "b", "only-first");
		record(true, "a", "second");

		assertEquals("second", replayed("a"));
		assertNull(replayed("b"));
	}

	@Test
	void emptyScopeIsNotSaved() throws Exception {
		record(true);

		assertNull(Archive.replay(KEY));
	}

	@Test
	void putAfterCloseIsIgnored() throws Exception {
		Archive.Scope scope = Archive.record(KEY);
		scope.put("a", bytes("1"));
		Archive.markSucceeded();
		scope.close();
		scope.put("b", bytes("2"));
		Archive.awaitWrites();

		assertNull(replayed("b"));
	}

	@Test
	void nestedScopeRestoresTheOuterOne() throws Exception {
		try(Archive.Scope outer = Archive.record(KEY)) {
			try(Archive.Scope inner = Archive.record(URI.create("https://www.example.com/filmy/b"))) {
				assertSame(inner, Archive.current());
			}

			assertSame(outer, Archive.current());
		}
	}

	@Test
	void nothingIsRecordedWhenDisabled() {
		Archive.configure(dir, false);

		assertNull(Archive.record(KEY));
	}

	@Test
	void writeErrorIsSwallowed() throws Exception {
		Path file = Files.writeString(dir.resolve("file"), "");
		Archive.configure(file, true); // Directories cannot be created in a file

		record(true, "a", "1");

		assertNull(Archive.replay(KEY));
	}

	private static void slice(String pass, int slice, boolean succeed, String... nameValues) throws Exception {
		try(Archive.Scope scope = Archive.record(KEY, new Archive.Resume(pass, slice))) {
			assertNotNull(scope);

			for(int i = 0; i < nameValues.length; i += 2) {
				scope.put(nameValues[i], bytes(nameValues[i + 1]));
			}

			if(succeed) {
				Archive.markSucceeded();
			}
		}

		Archive.awaitWrites();
	}

	private static List<String> names() {
		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope, "No snapshot");
			return scope.names().stream().filter((n) -> !n.equals("snapshot.properties")).toList();
		}
	}

	private static boolean complete() {
		try(Archive.Scope scope = Archive.replay(KEY)) {
			return scope.isComplete();
		}
	}

	@Test
	void slicesOfOnePassAreAppended() throws Exception {
		slice("p1", 0, true, "a", "1");
		slice("p1", 1, true, "b", "2");
		slice("p1", 2, true, "c", "3");

		assertEquals(List.of("a", "b", "c"), names());
		assertTrue(complete());
		assertEquals("2", replayed("b"));
	}

	@Test
	void aSliceOfAnotherPassStartsAnew() throws Exception {
		slice("p1", 0, true, "a", "1");
		slice("p2", 1, true, "b", "2");

		assertEquals(List.of("b"), names());
		assertTrue(!complete());
	}

	@Test
	void aMissingSliceMakesTheSnapshotStartAnew() throws Exception {
		slice("p1", 0, true, "a", "1");
		slice("p1", 2, true, "c", "3");

		assertEquals(List.of("c"), names());
		assertTrue(!complete());
	}

	@Test
	void aFailedSliceLeavesTheSavedSnapshotForARepeat() throws Exception {
		slice("p1", 0, true, "a", "1");
		slice("p1", 1, false, "b", "2");
		slice("p1", 1, true, "b", "3");

		assertEquals(List.of("a", "b"), names());
		assertEquals("3", replayed("b"));
	}

	@Test
	void theFirstSliceOfANewPassReplacesTheOldSnapshot() throws Exception {
		slice("p1", 0, true, "a", "1");
		slice("p1", 1, true, "b", "2");
		slice("p2", 0, true, "x", "9");

		assertEquals(List.of("x"), names());
		assertTrue(complete());
	}
}
