package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class PayloadTest {

	private static final URI URI_PAGE = URI.create("https://example.com/page");

	private static Web.Request get() {
		return Web.Request.of(URI_PAGE).GET();
	}

	@Test
	void emptyHasNoMembers() {
		assertTrue(Payload.EMPTY.isEmpty());
		assertFalse(Payload.EMPTY.hasRequest());
		assertEquals("GET", Payload.EMPTY.method());
		assertEquals("{}", Payload.EMPTY.toJSON().toString(true));
		assertEquals(Payload.EMPTY, Payload.fromJSON(null));
		assertEquals(Payload.EMPTY, Payload.fromJSON(JSONCollection.empty()));
	}

	@Test
	void emptyMembersAreNormalizedAway() {
		Payload payload = new Payload(
			" get ", Map.of("Empty", List.of(), " ", List.of("a")), null, JSONCollection.empty()
		);

		assertEquals(Payload.EMPTY, payload);
		assertTrue(payload.isEmpty());
		assertNull(payload.data());
	}

	@Test
	void canonicalFormOmitsDefaultsAndRoundTrips() {
		Map<String, List<String>> headers = new LinkedHashMap<>();
		headers.put("Accept", List.of("application/json"));
		headers.put("X-Many", List.of("a", "b"));
		Payload payload = new Payload("post", headers, "{\"q\":1}", JSON.read("{\"channels\": [\"serial\"]}"));

		JSONCollection json = payload.toJSON();

		assertEquals("POST", json.getString("method"));
		assertEquals("application/json", json.getString("headers.Accept"));
		assertEquals("b", json.getString("headers.X-Many.1"));
		assertEquals("{\"q\":1}", json.getString("content"));
		assertEquals("serial", json.getString("data.channels.0"));
		assertEquals(payload, Payload.fromJSON(JSON.read(json.toString(true))));

		JSONCollection get = Payload.ofHeaders(Map.of("Accept", List.of("x"))).toJSON();
		assertFalse(get.has("method"));
		assertFalse(get.has("content"));
		assertFalse(get.has("data"));
	}

	@Test
	void headersAreSortedByName() {
		Map<String, List<String>> reversed = new LinkedHashMap<>();
		reversed.put("X-B", List.of("2"));
		reversed.put("Accept", List.of("1"));
		Map<String, List<String>> sorted = new LinkedHashMap<>();
		sorted.put("Accept", List.of("1"));
		sorted.put("X-B", List.of("2"));

		Payload payload = Payload.ofHeaders(reversed);

		assertEquals(Payload.ofHeaders(sorted).toJSON().toString(true), payload.toJSON().toString(true));
		assertEquals(List.of("Accept", "X-B"), List.copyOf(payload.headers().keySet()));
	}

	@Test
	void dataOnlyIsNotARequest() {
		Payload payload = Payload.ofData(JSON.read("{\"channels\": [\"serial\"]}"));

		assertFalse(payload.isEmpty());
		assertFalse(payload.hasRequest());
		assertSame(get().uri(), payload.apply(get()).uri());
	}

	@Test
	void unknownMembersAreIgnoredWhenReading() {
		Payload payload = Payload.fromJSON(JSON.read("{\"data\": {\"a\": 1}, \"other\": true}"));

		assertEquals(Payload.ofData(JSON.read("{\"a\": 1}")), payload);
	}

	@Test
	void unsupportedMethodsAndContentWithoutPostAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> new Payload("PUT", null, null, null));
		assertThrows(IllegalArgumentException.class, () -> new Payload("GET", null, "body", null));
	}

	@Test
	void applyingNothingKeepsTheRequest() {
		Web.Request request = get();

		assertSame(request, Payload.EMPTY.apply(request));
		assertSame(request, Payload.ofData(JSON.read("{\"a\": 1}")).apply(request));
	}

	@Test
	void applyingHeadersKeepsTheGetMethod() {
		Map<String, List<String>> headers = new LinkedHashMap<>();
		headers.put("Referer", List.of("https://example.com/"));
		headers.put("X-Many", List.of("a", "b"));

		Web.Request request = Payload.ofHeaders(headers).apply(get());

		assertEquals("GET", request.method());
		assertEquals(URI_PAGE, request.uri());
		assertEquals(List.of("https://example.com/"), request.headers().get("Referer"));
		assertEquals(List.of("a", "b"), request.headers().get("X-Many"));
	}

	@Test
	void applyingPostSetsTheBodyAndTheContentType() throws Exception {
		Web.Request request = Payload.post("{\"q\":1}", Map.of("Accept", List.of("text/plain"))).apply(get());
		HttpRequest http = request.toHttpRequest();

		assertEquals("POST", request.method());
		assertEquals("application/json", http.headers().firstValue("content-type").orElseThrow());
		assertEquals(List.of("text/plain"), http.headers().allValues("accept"));
		assertEquals(7, http.bodyPublisher().orElseThrow().contentLength());
	}

	@Test
	void postContentTypeHeaderOverridesTheDefaultAndIsNotSentTwice() throws Exception {
		Web.Request request = Payload.post("a=1", Map.of("content-type", List.of("application/x-www-form-urlencoded")))
			.apply(get());
		HttpRequest http = request.toHttpRequest();

		assertEquals(List.of("application/x-www-form-urlencoded"), http.headers().allValues("content-type"));
	}

	@Test
	void postWithoutContentSendsAnEmptyBody() throws Exception {
		Web.Request request = new Payload("POST", null, null, null).apply(get());

		assertEquals(0, request.toHttpRequest().bodyPublisher().orElseThrow().contentLength());
	}
}
