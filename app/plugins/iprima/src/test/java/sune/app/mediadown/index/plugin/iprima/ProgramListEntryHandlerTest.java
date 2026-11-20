package sune.app.mediadown.index.plugin.iprima;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.net.HTML;

class ProgramListEntryHandlerTest {

	private static final URI SEED_ZOOM = URI.create("https://zoom.iprima.cz/porady");
	private static final URI SEED_CNN = URI.create("https://cnn.iprima.cz/porady");

	private static String fixture(String name) throws IOException {
		try(InputStream stream = ProgramListEntryHandlerTest.class.getResourceAsStream(name + ".html")) {
			assertNotNull(stream, "Missing fixture " + name);
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static List<URI> uris(String... uris) {
		return List.of(uris).stream().map(URI::create).toList();
	}

	private static String snippetPage(int from, int count) {
		StringBuilder html = new StringBuilder();

		for(int i = from; i < from + count; ++i) {
			html.append("<article><h4 class=\"card-small-heading\"><a href=\"https://zoom.iprima.cz/porady/p")
				.append(i).append("\">P").append(i).append("</a></h4></article>\n");
		}

		return html.toString();
	}

	@Test
	void normalizesProgramUris() {
		String host = "zoom.iprima.cz";
		assertEquals(URI.create("https://zoom.iprima.cz/porady/a"), ProgramListEntryHandler.programUri("https://zoom.iprima.cz/porady/a", host));
		assertEquals(URI.create("https://zoom.iprima.cz/porady/a"), ProgramListEntryHandler.programUri("http://ZOOM.iprima.cz/porady/a/?x=1#_il=top", host));
		assertNull(ProgramListEntryHandler.programUri("https://zoom.iprima.cz/porady/a/episode", host));
		assertNull(ProgramListEntryHandler.programUri("https://zoom.iprima.cz/porady", host));
		assertNull(ProgramListEntryHandler.programUri("https://www.iprima.cz/porady/a", host));
		assertNull(ProgramListEntryHandler.programUri("https://zoom.iprima.cz/clanek/a", host));
		assertNull(ProgramListEntryHandler.programUri("mailto:a@b.cz", host));
		assertNull(ProgramListEntryHandler.programUri("", host));
	}

	@Test
	void parsesStaticPageOfOwnHostOnly() throws Exception {
		List<URI> programs = ProgramListEntryHandler.StaticPage.parse(HTML.parse(fixture("cnn-porady"), SEED_CNN), SEED_CNN);

		// No www, episode, listing link or duplicate
		assertEquals(uris(
			"https://cnn.iprima.cz/porady/partie",
			"https://cnn.iprima.cz/porady/360deg",
			"https://cnn.iprima.cz/porady/k-veci"
		), programs);
	}

	@Test
	void listsStaticPageFromSeed() throws Exception {
		List<URI> fetched = new ArrayList<>();
		String page = fixture("cnn-porady");
		List<URI> programs = new ProgramListEntryHandler.StaticPage((uri) -> { fetched.add(uri); return page; }).list(SEED_CNN);

		assertEquals(List.of(SEED_CNN), fetched);
		assertEquals(3, programs.size());
	}

	@Test
	void parsesSnippetItems() throws Exception {
		List<URI> fetched = new ArrayList<>();
		String page = fixture("zoom-snippet");
		List<URI> programs = new ProgramListEntryHandler.Snippet((uri) -> { fetched.add(uri); return page; }).list(SEED_ZOOM);

		// A short page is the last one
		assertEquals(List.of(URI.create("https://zoom.iprima.cz/snippet/programme/1000/0/programme")), fetched);
		assertEquals(uris(
			"https://zoom.iprima.cz/porady/10-koncu-sveta",
			"https://zoom.iprima.cz/porady/10-nejvetsich-tajemstvi-a-zahad",
			"https://zoom.iprima.cz/porady/10-skvostu-architektury"
		), programs);
	}

	@Test
	void paginatesSnippetUntilShortPage() throws Exception {
		int size = ProgramListEntryHandler.PAGE_SIZE;
		List<URI> fetched = new ArrayList<>();
		List<URI> programs = new ProgramListEntryHandler.Snippet((uri) -> {
			fetched.add(uri);
			return fetched.size() == 1 ? snippetPage(0, size) : snippetPage(size, 521);
		}).list(SEED_ZOOM);

		assertEquals(uris(
			"https://zoom.iprima.cz/snippet/programme/1000/0/programme",
			"https://zoom.iprima.cz/snippet/programme/1000/1000/programme"
		), fetched);
		assertEquals(size + 521, programs.size());
		assertEquals(URI.create("https://zoom.iprima.cz/porady/p0"), programs.get(0));
		assertEquals(URI.create("https://zoom.iprima.cz/porady/p1520"), programs.get(programs.size() - 1));
	}

	@Test
	void stopsSnippetOnEmptyPage() throws Exception {
		int size = ProgramListEntryHandler.PAGE_SIZE;
		List<URI> fetched = new ArrayList<>();
		List<URI> programs = new ProgramListEntryHandler.Snippet((uri) -> {
			fetched.add(uri);
			return fetched.size() == 1 ? snippetPage(0, size) : "";
		}).list(SEED_ZOOM);

		assertEquals(2, fetched.size());
		assertEquals(size, programs.size());
	}

	@Test
	void stopsSnippetIgnoringOffset() throws Exception {
		int size = ProgramListEntryHandler.PAGE_SIZE;
		List<URI> fetched = new ArrayList<>();
		List<URI> programs = new ProgramListEntryHandler.Snippet((uri) -> {
			fetched.add(uri);
			return snippetPage(0, size); // Always the same full page
		}).list(SEED_ZOOM);

		assertEquals(2, fetched.size());
		assertEquals(size, programs.size());
	}
}
