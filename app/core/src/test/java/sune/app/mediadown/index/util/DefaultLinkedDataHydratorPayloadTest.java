package sune.app.mediadown.index.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.tracking.Payload;

class DefaultLinkedDataHydratorPayloadTest {

	private static final String PAGE = """
		<html><head><script type="application/ld+json">
		{"@context": "https://schema.org", "@type": "Movie", "name": "Příklad"}
		</script></head><body></body></html>
		""";

	private record Seen(String method, String header, String contentType, String body) {}

	private HttpServer server;
	private final AtomicReference<Seen> seen = new AtomicReference<>();

	@BeforeEach
	void startServer() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", (exchange) -> {
			seen.set(new Seen(
				exchange.getRequestMethod(),
				exchange.getRequestHeaders().getFirst("X-Test"),
				exchange.getRequestHeaders().getFirst("Content-Type"),
				new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
			));
			byte[] body = PAGE.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
			exchange.sendResponseHeaders(200, body.length);

			try(OutputStream stream = exchange.getResponseBody()) {
				stream.write(body);
			}
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	private static DefaultLinkedDataHydrator hydrator() throws Exception {
		var constructor = Class.forName("sune.app.mediadown.index.normalization.DefaultNormalizer")
			.getDeclaredConstructor();
		constructor.setAccessible(true);
		Common common = new Common() {

			@Override
			public Country getCountryByName(String name) {
				return new Country(Country.CODE_UNKNOWN, name);
			}

			@Override
			public Country getCountryByCode(String code) {
				return new Country(code, code);
			}

			@Override
			public Person getPerson(String identifier, String name) {
				return new Person(Person.keyOf(identifier, name), name);
			}

			@Override
			public Genre getGenre(String name) {
				return new Genre(Genre.slugOf(name), name);
			}
		};
		return new DefaultLinkedDataHydrator(common, (Normalizer) constructor.newInstance());
	}

	private Movie movie() {
		Movie movie = new Movie();
		movie.uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/page"));
		return movie;
	}

	@Test
	void emptyPayloadFetchesWithAPlainGet() throws Exception {
		Movie movie = hydrator().hydrate(movie(), Payload.EMPTY);

		assertEquals(java.text.Normalizer.normalize("Příklad", java.text.Normalizer.Form.NFKD), movie.title());
		assertEquals(new Seen("GET", null, null, ""), seen.get());
	}

	@Test
	void singleArgumentHydrationIsTheSameAsAnEmptyPayload() throws Exception {
		hydrator().hydrate(movie());

		assertEquals(new Seen("GET", null, null, ""), seen.get());
	}

	@Test
	void payloadHeadersAreSentWithTheGet() throws Exception {
		hydrator().hydrate(movie(), Payload.ofHeaders(Map.of("X-Test", List.of("1"))));

		assertEquals(new Seen("GET", "1", null, ""), seen.get());
	}

	@Test
	void payloadPostContentIsSent() throws Exception {
		Payload payload = Payload.post("{\"q\":1}", Map.of("X-Test", List.of("2")));

		Movie movie = hydrator().hydrate(movie(), payload);

		assertEquals(new Seen("POST", "2", "application/json", "{\"q\":1}"), seen.get());
		assertEquals(java.text.Normalizer.normalize("Příklad", java.text.Normalizer.Form.NFKD), movie.title());
	}

	@Test
	void payloadDataIsNotSent() throws Exception {
		hydrator().hydrate(movie(), Payload.ofData(JSON.read("{\"channels\": [\"serial\"]}")));

		assertEquals(new Seen("GET", null, null, ""), seen.get());
		assertNull(seen.get().header());
	}
}
