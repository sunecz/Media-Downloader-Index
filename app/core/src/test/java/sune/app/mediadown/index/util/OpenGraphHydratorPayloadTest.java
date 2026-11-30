package sune.app.mediadown.index.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.tracking.Payload;

class OpenGraphHydratorPayloadTest {

	private static final String PAGE = """
		<html><head><meta property="og:title" content="Show"></head><body></body></html>
		""";

	private record Seen(String method, String header, String body) {}

	private HttpServer server;
	private final AtomicReference<Seen> seen = new AtomicReference<>();

	@BeforeEach
	void startServer() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", (exchange) -> {
			seen.set(new Seen(
				exchange.getRequestMethod(),
				exchange.getRequestHeaders().getFirst("X-Test"),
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

	private static OpenGraphHydrator hydrator() throws Exception {
		var constructor = Class.forName("sune.app.mediadown.index.normalization.DefaultNormalizer")
			.getDeclaredConstructor();
		constructor.setAccessible(true);
		return new OpenGraphHydrator((Normalizer) constructor.newInstance(), Pattern.compile("$^"), null);
	}

	private TVSeries series() {
		TVSeries series = new TVSeries();
		series.uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/show"));
		return series;
	}

	@Test
	void sendsThePayloadRequest() throws Exception {
		hydrator().hydrate(series(), Payload.post("body", Map.of("X-Test", List.of("1"))));

		assertEquals(new Seen("POST", "1", "body"), seen.get());
	}

	@Test
	void withoutAPayloadItIsAPlainGet() throws Exception {
		TVSeries series = hydrator().hydrate(series());

		assertEquals("Show", series.title());
		assertEquals(new Seen("GET", null, ""), seen.get());
	}
}
