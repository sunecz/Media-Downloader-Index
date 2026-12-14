package sune.app.mediadown.index.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient.Version;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Arrays;

import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;

class ArchivedResponsesTest {

	private static final URI KEY = URI.create("https://www.example.com/filmy/a");
	private static final String PAGE = "<html><head><title>A</title></head><body>a</body></html>";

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

	private static Request request(String uri) {
		return Request.of(URI.create(uri)).archive(true).GET();
	}

	// As if from the network
	private static Response.OfStream network(Request request, int status, String body) {
		return new Response.OfStream(request, new ArchivedResponses.ArchivedHttpResponse(
			HttpRequest.newBuilder(request.uri()).method(request.method(), BodyPublishers.noBody()).build(), status,
			Web.Headers.ofSingle("content-type", "text/html"),
			new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)),
			request.uri(), Version.HTTP_2, Optional.empty()
		));
	}

	private static void fetch(Request request, int status, String body, boolean readAll) throws Exception {
		Archive.Scope scope = ArchivedResponses.scopeFor(request);
		assertNotNull(scope);

		try(Response.OfStream response = ArchivedResponses.record(scope, request, network(request, status, body))) {
			if(readAll) {
				response.stream().readAllBytes();
			} else {
				response.stream().read();
			}
		}
	}

	private static void record(Request request, int status, String body, boolean readAll) throws Exception {
		try(Archive.Scope _ = Archive.record(KEY)) {
			fetch(request, status, body, readAll);
			Archive.markSucceeded();
		}

		Archive.awaitWrites();
	}

	private static String read(Request request) throws Exception {
		try(Response.OfStream response = Web.requestStream(request)) {
			return new String(response.stream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static String replay(Request request) throws Exception {
		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope, "No snapshot");
			return read(request);
		}
	}

	@Test
	void replaysRecordedResponseThroughWeb() throws Exception {
		Request request = request(KEY.toString());
		record(request, 200, PAGE, true);

		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope);

			try(Response.OfStream response = Web.requestStream(request)) {
				assertEquals(200, response.statusCode());
				assertEquals(KEY, response.uri());
				assertEquals("text/html", response.headers().firstValue("content-type").orElse(null));

				Document document = HTML.from(response);
				assertEquals("A", document.title());
			}
		}
	}

	@Test
	void replaysMultipleResponsesOfOneNode() throws Exception {
		Request page = request(KEY.toString());
		Request master = request("https://cdn.example.com/master.m3u8?token=a");
		Request variant = request("https://cdn.example.com/720p.m3u8?token=a");

		try(Archive.Scope _ = Archive.record(KEY)) {
			fetch(page, 200, PAGE, true);
			fetch(master, 200, "#EXTM3U master", true);
			fetch(variant, 200, "#EXTM3U 720p, first", true);
			fetch(variant, 200, "#EXTM3U 720p, second", true);
			Archive.markSucceeded();
		}

		Archive.awaitWrites();
		List<String> replayed = new ArrayList<>();

		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope);
			// Tokens differ on each fetch
			replayed.add(read(request("https://cdn.example.com/master.m3u8?token=b")));
			replayed.add(read(request("https://cdn.example.com/720p.m3u8?token=b")));
			replayed.add(read(request("https://cdn.example.com/720p.m3u8?token=b")));
			replayed.add(read(page).substring(0, 6));
		}

		assertEquals(List.of("#EXTM3U master", "#EXTM3U 720p, first", "#EXTM3U 720p, second", "<html>"), replayed);
	}

	@Test
	void partiallyReadBodyIsNotArchived() throws Exception {
		record(request(KEY.toString()), 200, PAGE, false);

		assertNull(Archive.replay(KEY));
	}

	@Test
	void errorStatusIsNotArchived() throws Exception {
		record(request(KEY.toString()), 404, PAGE, true);

		assertNull(Archive.replay(KEY));
	}

	@Test
	void requestNotMarkedIsNotArchived() throws Exception {
		try(Archive.Scope _ = Archive.record(KEY)) {
			assertNull(ArchivedResponses.scopeFor(Request.of(KEY).GET()));
			assertNull(ArchivedResponses.scopeFor(Request.of(KEY).archive(true).HEAD()));
		}
	}

	@Test
	void missingResponseThrows() throws Exception {
		record(request(KEY.toString()), 200, PAGE, true);

		assertThrows(Archive.MissException.class, () -> replay(request("https://www.example.com/other")));
	}

	private static Request post(String uri, String body) {
		return Request.of(URI.create(uri)).archive(true).POST(body, "application/json");
	}

	@Test
	void replaysRecordedPostWithTheSameBody() throws Exception {
		record(post(KEY.toString(), "{\"q\":1}"), 200, PAGE, true);

		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope);
			assertTrue(scope.names().contains("web/0.req"));

			try(Response.OfStream response = Web.requestStream(post(KEY.toString(), "{\"q\":1}"))) {
				assertEquals("POST", response.response().request().method());
				assertEquals(PAGE, new String(response.stream().readAllBytes(), Shared.CHARSET));
			}
		}
	}

	@Test
	void replaysPostsOfOneUriByTheirBodies() throws Exception {
		try(Archive.Scope _ = Archive.record(KEY)) {
			fetch(post(KEY.toString(), "a"), 200, "first", true);
			fetch(post(KEY.toString(), "b"), 200, "second", true);
			Archive.markSucceeded();
		}

		Archive.awaitWrites();

		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope);
			assertEquals("second", read(post(KEY.toString(), "b")));
			assertEquals("first", read(post(KEY.toString(), "a")));
		}
	}

	@Test
	void postWithAnotherBodyOrAnotherMethodIsAMiss() throws Exception {
		record(post(KEY.toString(), "a"), 200, PAGE, true);

		assertThrows(Archive.MissException.class, () -> replay(post(KEY.toString(), "b")));
		assertThrows(Archive.MissException.class, () -> replay(request(KEY.toString())));
	}

	@Test
	void getIsNotReplayedByPost() throws Exception {
		record(request(KEY.toString()), 200, PAGE, true);

		assertThrows(Archive.MissException.class, () -> replay(post(KEY.toString(), "a")));
	}

	@Test
	void missOfPostNamesTheBody() throws Exception {
		record(post(KEY.toString(), "a"), 200, PAGE, true);

		Archive.MissException miss = assertThrows(
			Archive.MissException.class, () -> replay(post(KEY.toString(), "b"))
		);

		assertTrue(miss.getMessage().contains("POST " + KEY + " (body of 1 B, SHA-256 "));
	}

	@Test
	void postWithoutABodyInMemoryIsNotArchived() throws Exception {
		try(Archive.Scope _ = Archive.record(KEY)) {
			Request.Builder builder = Request.of(KEY).archive(true);

			assertNull(ArchivedResponses.scopeFor(builder.POST(new ByteArrayInputStream(new byte[1]))));
			assertNull(ArchivedResponses.scopeFor(builder.POST(BodyPublishers.ofString("a"), "text/plain")));
		}
	}

	@Test
	void postBodyIsArchivedUpToTheLimit() throws Exception {
		byte[] limit = new byte[1 << 20];
		Arrays.fill(limit, (byte) 'a');
		byte[] over = new byte[limit.length + 1];
		Arrays.fill(over, (byte) 'a');

		try(Archive.Scope _ = Archive.record(KEY)) {
			assertNotNull(ArchivedResponses.scopeFor(Request.of(KEY).archive(true).POST(limit, "text/plain")));
			assertNull(ArchivedResponses.scopeFor(Request.of(KEY).archive(true).POST(over, "text/plain")));
		}
	}

	@Test
	void ofUriKeepsThePostBody() throws Exception {
		Request request = post(KEY.toString(), "a").ofURI(URI.create("https://www.example.com/other"));

		try(Archive.Scope _ = Archive.record(KEY)) {
			assertNotNull(ArchivedResponses.scopeFor(request));
		}
	}

	@Test
	void slicesOfOnePassKeepTheEarlierResponses() throws Exception {
		Request first = request("https://www.example.com/page/1");
		Request second = request("https://www.example.com/page/2");

		try(Archive.Scope _ = Archive.record(KEY, new Archive.Resume("p", 0))) {
			fetch(first, 200, "one", true);
			Archive.markSucceeded();
		}

		Archive.awaitWrites();

		try(Archive.Scope _ = Archive.record(KEY, new Archive.Resume("p", 1))) {
			fetch(second, 200, "two", true);
			Archive.markSucceeded();
		}

		Archive.awaitWrites();

		try(Archive.Scope scope = Archive.replay(KEY)) {
			assertNotNull(scope);
			assertTrue(scope.isComplete());
			assertEquals("one", read(first));
			assertEquals("two", read(second));
		}
	}
}
