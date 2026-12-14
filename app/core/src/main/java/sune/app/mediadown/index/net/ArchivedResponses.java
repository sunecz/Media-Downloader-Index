package sune.app.mediadown.index.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient.Version;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import javax.net.ssl.SSLSession;

import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;

/**
 * Records the responses into the current {@link Archive} scope and replays them from it.
 * Response {@code N} is stored as {@code web/N.meta} (request, status, final URI, headers)
 * and {@code web/N.body}, and the body of a POST request as {@code web/N.req}.
 */
final class ArchivedResponses {

	private static final String PREFIX = "web/";
	private static final String SUFFIX_META = ".meta";
	private static final String SUFFIX_BODY = ".body";
	private static final String SUFFIX_REQUEST = ".req";
	private static final int MAX_BODY_SIZE = 32 << 20; // 32 MiB
	private static final int MAX_REQUEST_SIZE = 1 << 20; // 1 MiB

	// Forbid anyone to create an instance of this class
	private ArchivedResponses() {
	}

	/** @return the body of an in-memory POST request, otherwise {@code null} */
	private static byte[] requestBody(Request request) {
		return request instanceof Request.POST post ? post.content : null;
	}

	private static boolean isArchivable(Request request) {
		return switch(request.method()) {
			case "GET" -> true;
			case "POST" -> requestBody(request) != null && requestBody(request).length <= MAX_REQUEST_SIZE;
			default -> false;
		};
	}

	static Archive.Scope scopeFor(Request request) {
		if(!request.archive() || request.range() != null || !isArchivable(request)) {
			return null;
		}

		return Archive.current();
	}

	/** Only complete 2xx bodies are recorded. */
	static Response.OfStream record(Archive.Scope scope, Request request, Response.OfStream response) {
		int status = response.statusCode();

		if(status < 200 || status >= 300) {
			return response;
		}

		HttpResponse<InputStream> original = response.response();
		byte[] requestBody = requestBody(request);
		TeeInputStream tee = new TeeInputStream(original.body(), (body) -> {
			Exchange exchange = new Exchange(
				request.method(), request.uri(), status, original.uri(), original.headers()
			);
			int index = scope.attachment(Recorder.class, () -> new Recorder(scope)).next++;
			scope.put(PREFIX + index + SUFFIX_META, exchange.meta());
			scope.put(PREFIX + index + SUFFIX_BODY, body);

			if(requestBody != null) {
				scope.put(PREFIX + index + SUFFIX_REQUEST, requestBody);
			}
		});

		return new Response.OfStream(request, new ArchivedHttpResponse(
			original.request(), status, original.headers(), tee,
			original.uri(), original.version(), original.sslSession()
		));
	}

	static Response.OfStream replay(Archive.Scope scope, Request request) throws IOException {
		Replayer replayer = scope.attachment(Replayer.class, () -> new Replayer(scope));
		int index = replayer.find(request);

		if(index < 0) {
			throw new Archive.MissException(scope.key(), describe(request));
		}

		replayer.used[index] = true;
		Exchange exchange = replayer.exchanges.get(index);
		byte[] body = scope.get(PREFIX + replayer.indexes.get(index) + SUFFIX_BODY);

		if(body == null) {
			throw new IOException("Missing body of " + exchange.uri() + " in the snapshot of " + scope.key());
		}

		return new Response.OfStream(request, new ArchivedHttpResponse(
			HttpRequest.newBuilder(request.uri()).method(request.method(), BodyPublishers.noBody()).build(),
			exchange.status(), exchange.headers(), new ByteArrayInputStream(body),
			exchange.finalUri(), Version.HTTP_1_1, Optional.empty()
		));
	}

	private static String describe(Request request) {
		byte[] body = requestBody(request);

		if(body == null) {
			return request.method() + " " + request.uri();
		}

		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(body);
			return request.method() + " " + request.uri() + " (body of " + body.length + " B, SHA-256 "
				+ HexFormat.of().formatHex(digest, 0, 4) + ")";
		} catch(NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static URI withoutQuery(URI uri) {
		return URI.create(uri.getScheme() + "://" + uri.getRawAuthority() + Optional.ofNullable(uri.getRawPath()).orElse(""));
	}

	private static final record Exchange(String method, URI uri, int status, URI finalUri, HttpHeaders headers) {

		static Exchange parse(byte[] meta) throws IOException {
			String[] lines = new String(meta, StandardCharsets.UTF_8).split("\n");

			if(lines.length < 3) {
				throw new IOException("Invalid meta");
			}

			int space = lines[0].indexOf(' ');

			if(space < 0) {
				throw new IOException("Invalid meta");
			}

			Map<String, List<String>> headers = new LinkedHashMap<>();

			for(int i = 3; i < lines.length; ++i) {
				int colon = lines[i].indexOf(": ");

				if(colon > 0) {
					headers.computeIfAbsent(lines[i].substring(0, colon), (_) -> new ArrayList<>())
						.add(lines[i].substring(colon + 2));
				}
			}

			return new Exchange(
				lines[0].substring(0, space), URI.create(lines[0].substring(space + 1)),
				Integer.parseInt(lines[1]), URI.create(lines[2]), Web.Headers.ofMap(headers)
			);
		}

		byte[] meta() {
			StringBuilder meta = new StringBuilder()
				.append(method).append(' ').append(uri).append('\n')
				.append(status).append('\n')
				.append(finalUri).append('\n');
			headers.map().forEach((name, values) -> values.forEach(
				(value) -> meta.append(name).append(": ").append(value).append('\n')
			));
			return meta.toString().getBytes(StandardCharsets.UTF_8);
		}
	}

	private static final class Recorder {

		private int next;

		// Continues after the responses of the snapshot being continued
		private Recorder(Archive.Scope scope) {
			for(String name : scope.names()) {
				if(name.startsWith(PREFIX) && name.endsWith(SUFFIX_META)) {
					try {
						next = Math.max(
							next,
							Integer.parseInt(name.substring(PREFIX.length(), name.length() - SUFFIX_META.length())) + 1
						);
					} catch(NumberFormatException ex) {
						// Not a response
					}
				}
			}
		}
	}

	private static final class Replayer {

		private final List<Exchange> exchanges = new ArrayList<>();
		private final List<String> indexes = new ArrayList<>();
		private final boolean[] used;
		private final Archive.Scope scope;

		private Replayer(Archive.Scope scope) {
			this.scope = scope;

			for(String name : scope.names()) {
				if(!name.startsWith(PREFIX) || !name.endsWith(SUFFIX_META)) {
					continue;
				}

				try {
					exchanges.add(Exchange.parse(scope.get(name)));
					indexes.add(name.substring(PREFIX.length(), name.length() - SUFFIX_META.length()));
				} catch(IOException | RuntimeException ex) {
					throw new IllegalStateException("Invalid " + name + " in the snapshot of " + scope.key(), ex);
				}
			}

			used = new boolean[exchanges.size()];
		}

		private boolean sameBody(int index, byte[] body) {
			return body == null || Arrays.equals(body, scope.get(PREFIX + indexes.get(index) + SUFFIX_REQUEST));
		}

		private int find(Request request) {
			String method = request.method();
			byte[] body = requestBody(request);
			URI uri = request.uri();
			URI path = withoutQuery(uri);
			int byPath = -1, byUri = -1;

			for(int i = 0, l = exchanges.size(); i < l; ++i) {
				Exchange exchange = exchanges.get(i);

				if(!exchange.method().equals(method) || !sameBody(i, body)) {
					continue;
				}

				if(exchange.uri().equals(uri)) {
					if(!used[i]) {
						return i;
					}

					if(byUri < 0) {
						byUri = i;
					}
				} else if(byPath < 0 && !used[i] && withoutQuery(exchange.uri()).equals(path)) {
					byPath = i; // E.g. a different token in the query
				}
			}

			return byPath >= 0 ? byPath : byUri;
		}
	}

	private static final class TeeInputStream extends FilterInputStream {

		private final Consumer<byte[]> onComplete;
		private ByteArrayOutputStream buffer = new ByteArrayOutputStream();
		private boolean eof;
		private boolean closed;

		private TeeInputStream(InputStream in, Consumer<byte[]> onComplete) {
			super(in);
			this.onComplete = onComplete;
		}

		private void capture(byte[] b, int off, int len) {
			if(buffer == null) {
				return;
			}

			if(buffer.size() + len > MAX_BODY_SIZE) {
				buffer = null; // Too large
				return;
			}

			buffer.write(b, off, len);
		}

		@Override
		public int read() throws IOException {
			int c = super.read();

			if(c < 0) {
				eof = true;
			} else {
				capture(new byte[] { (byte) c }, 0, 1);
			}

			return c;
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			int n = super.read(b, off, len);

			if(n < 0) {
				eof = true;
			} else {
				capture(b, off, n);
			}

			return n;
		}

		@Override
		public long skip(long n) throws IOException {
			// Read, so that the bytes are captured
			byte[] skipped = new byte[(int) Math.min(n, 8192L)];
			int num = read(skipped, 0, skipped.length);
			return Math.max(num, 0);
		}

		@Override
		public boolean markSupported() {
			return false;
		}

		@Override
		public void close() throws IOException {
			if(closed) {
				return;
			}

			closed = true;

			try {
				super.close();
			} finally {
				if(eof && buffer != null) {
					onComplete.accept(buffer.toByteArray());
				}

				buffer = null;
			}
		}
	}

	static final class ArchivedHttpResponse implements HttpResponse<InputStream> {

		private final HttpRequest request;
		private final int statusCode;
		private final HttpHeaders headers;
		private final InputStream body;
		private final URI uri;
		private final Version version;
		private final Optional<SSLSession> sslSession;

		ArchivedHttpResponse(
			HttpRequest request, int statusCode, HttpHeaders headers, InputStream body,
			URI uri, Version version, Optional<SSLSession> sslSession
		) {
			this.request = request;
			this.statusCode = statusCode;
			this.headers = headers;
			this.body = body;
			this.uri = uri;
			this.version = version;
			this.sslSession = sslSession;
		}

		@Override public int statusCode() { return statusCode; }
		@Override public HttpRequest request() { return request; }
		@Override public Optional<HttpResponse<InputStream>> previousResponse() { return Optional.empty(); }
		@Override public HttpHeaders headers() { return headers; }
		@Override public InputStream body() { return body; }
		@Override public Optional<SSLSession> sslSession() { return sslSession; }
		@Override public URI uri() { return uri; }
		@Override public Version version() { return version; }
	}
}
