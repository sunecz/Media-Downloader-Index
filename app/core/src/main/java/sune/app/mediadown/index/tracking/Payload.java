package sune.app.mediadown.index.tracking;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.StreamSupport;

import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * What a listing gives a child entry.
 *
 * @param method  {@code GET} (default) or {@code POST}
 * @param headers added to the plugin's own
 * @param content the POST body, sent as is
 * @param data    for the hydrator, never sent
 */
public final record Payload(
	String method,
	Map<String, List<String>> headers,
	String content,
	JSONCollection data
) {

	public static final String GET = "GET";
	public static final String POST = "POST";

	public static final Payload EMPTY = new Payload(null, null, null, null);

	private static final String CONTENT_TYPE = "Content-Type";
	private static final String DEFAULT_CONTENT_TYPE = "application/json";

	private static final String KEY_METHOD = "method";
	private static final String KEY_HEADERS = "headers";
	private static final String KEY_CONTENT = "content";
	private static final String KEY_DATA = "data";

	public Payload {
		method = method == null || method.isBlank() ? GET : method.strip().toUpperCase(Locale.ROOT);

		if(!GET.equals(method) && !POST.equals(method)) {
			throw new IllegalArgumentException("Unsupported method: " + method);
		}

		if(content != null && !POST.equals(method)) {
			throw new IllegalArgumentException("Content needs the POST method");
		}

		headers = copyOf(headers);
		data = data == null || data.isEmpty() ? null : data;
	}

	private static Map<String, List<String>> copyOf(Map<String, List<String>> headers) {
		if(headers == null || headers.isEmpty()) {
			return Map.of();
		}

		// Sorted by name, so that the JSON is stable
		Map<String, List<String>> copy = new TreeMap<>();

		for(Map.Entry<String, List<String>> entry : headers.entrySet()) {
			String name = entry.getKey();
			List<String> values = entry.getValue();

			if(name != null && !name.isBlank() && values != null && !values.isEmpty()) {
				copy.put(name, List.copyOf(values));
			}
		}

		return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
	}

	/** Compares the data by their JSON text. */
	@Override
	public boolean equals(Object obj) {
		return obj instanceof Payload other
			&& method.equals(other.method)
			&& headers.equals(other.headers)
			&& Objects.equals(content, other.content)
			&& Objects.equals(text(data), text(other.data));
	}

	@Override
	public int hashCode() {
		return Objects.hash(method, headers, content, text(data));
	}

	private static String text(JSONCollection data) {
		return data == null ? null : data.toString(true);
	}

	public static Payload ofData(JSONCollection data) {
		return new Payload(null, null, null, data);
	}

	public static Payload ofHeaders(Map<String, List<String>> headers) {
		return new Payload(null, headers, null, null);
	}

	public static Payload post(String content, Map<String, List<String>> headers) {
		return new Payload(POST, headers, content == null ? "" : content, null);
	}

	public Payload withData(JSONCollection data) {
		return new Payload(method, headers, content, data);
	}

	public boolean isEmpty() {
		return !hasRequest() && data == null;
	}

	public boolean hasRequest() {
		return !GET.equals(method) || !headers.isEmpty() || content != null;
	}

	/** Applies the method, headers and content to the request, which is consumed. */
	public Web.Request apply(Web.Request request) {
		if(!hasRequest()) {
			return request;
		}

		Web.Request.Builder builder = Web.Request.Builder.of(request);
		String contentType = DEFAULT_CONTENT_TYPE;

		for(Map.Entry<String, List<String>> header : headers.entrySet()) {
			String name = header.getKey();

			// The content type belongs to the POST body
			if(POST.equals(method) && CONTENT_TYPE.equalsIgnoreCase(name)) {
				contentType = header.getValue().get(0);
			} else {
				builder.header(name, header.getValue());
			}
		}

		return POST.equals(method) ? builder.POST(content == null ? "" : content, contentType) : builder.GET();
	}

	/** @return the canonical form, without empty members */
	public JSONCollection toJSON() {
		JSONCollection json = JSONCollection.empty();

		if(!GET.equals(method)) {
			json.set(KEY_METHOD, method);
		}

		if(!headers.isEmpty()) {
			JSONCollection collection = JSONCollection.empty();

			for(Map.Entry<String, List<String>> header : headers.entrySet()) {
				List<String> values = header.getValue();

				if(values.size() == 1) {
					collection.set(header.getKey(), values.get(0));
				} else {
					JSONCollection array = JSONCollection.emptyArray();

					for(int i = 0; i < values.size(); ++i) {
						array.set(i, values.get(i));
					}

					collection.set(header.getKey(), array);
				}
			}

			json.set(KEY_HEADERS, collection);
		}

		if(content != null) {
			json.set(KEY_CONTENT, content);
		}

		if(data != null) {
			json.set(KEY_DATA, data);
		}

		return json;
	}

	/** Unknown members are ignored, {@code null} is empty. */
	public static Payload fromJSON(JSONCollection json) {
		if(json == null || json.isEmpty()) {
			return EMPTY;
		}

		Map<String, List<String>> headers = new LinkedHashMap<>();
		JSONCollection stored = json.getCollection(KEY_HEADERS);

		if(stored != null) {
			for(JSONNode node : stored) {
				List<String> values = values(node);

				if(!values.isEmpty()) {
					headers.put(node.name(), values);
				}
			}
		}

		return new Payload(
			json.getString(KEY_METHOD), headers, json.getString(KEY_CONTENT), json.getCollection(KEY_DATA)
		);
	}

	private static List<String> values(JSONNode node) {
		if(node instanceof JSONObject object) {
			return object.type() == JSONType.STRING ? List.of(object.stringValue()) : List.of();
		}

		if(node instanceof JSONCollection array) {
			return StreamSupport.stream(array.spliterator(), false)
				.filter((n) -> n instanceof JSONObject o && o.type() == JSONType.STRING)
				.map((n) -> ((JSONObject) n).stringValue())
				.toList();
		}

		return List.of();
	}
}
