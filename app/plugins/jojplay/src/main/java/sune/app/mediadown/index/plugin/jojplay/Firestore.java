package sune.app.mediadown.index.plugin.jojplay;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/** The website's Firestore database, read through its REST API without authentication. */
final class Firestore {

	static final String DATABASE = "projects/tivio-production/databases/(default)";
	static final String DOCUMENTS = DATABASE + "/documents";
	static final String ORGANIZATION = DOCUMENTS + "/organizations/dEpbY0V54AE34rFO7dB2";
	// The tag the website's movies have
	static final String TAG_MOVIE = ORGANIZATION + "/tags/ATpCZv0eXYImMvftr7x0";

	private static final String URI_API = "https://firestore.googleapis.com/v1/";
	private static final String ORIGIN = "https://play.joj.sk";

	// Preferred languages of a translated value, any other if none of them is present
	private static final List<String> LANGUAGES = List.of("sk", "cs", "en");

	private static final String DOCUMENTS_MARK = "/documents/";

	private Firestore() {
	}

	/** Runs a structured query below the parent, the response is an array of results. */
	@FunctionalInterface
	interface Api {

		JSONCollection runQuery(String parent, JSONCollection query) throws Exception;
	}

	/** Reads a document by its path below the documents, e.g. {@code contents/abc}. */
	@FunctionalInterface
	interface Documents {

		JSONCollection document(String path) throws Exception;
	}

	private static Request.Builder headers(Request.Builder builder) {
		return builder.header("Referer", ORIGIN + "/").header("Origin", ORIGIN);
	}

	private static JSONCollection read(Response.OfStream response, URI uri) throws Exception {
		int code = response.statusCode();

		if(code < 200 || code >= 300) {
			throw new HttpStatusException(code, uri);
		}

		return JSON.read(response.stream());
	}

	static Api api(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (parent, query) -> {
			URI uri = Net.uri(URI_API + parent + ":runQuery");
			String body = JSONCollection.ofObject("structuredQuery", query).toString(true);

			try(Response.OfStream response = Web.requestStream(headers(requests.apply(uri)).POST(body, "application/json"))) {
				return read(response, uri);
			}
		};
	}

	static Documents documents(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (path) -> {
			URI uri = Net.uri(URI_API + DOCUMENTS + "/" + path);

			try(Response.OfStream response = Web.requestStream(headers(requests.apply(uri)).GET())) {
				return read(response, uri);
			}
		};
	}


	static JSONCollection stringValue(String value) {
		return JSONCollection.ofObject("stringValue", value);
	}

	static JSONCollection referenceValue(String path) {
		return JSONCollection.ofObject("referenceValue", path);
	}

	static JSONCollection filter(String field, String operation, JSONCollection value) {
		return JSONCollection.ofObject(
			"fieldFilter", JSONCollection.ofObject(
				"field", JSONCollection.ofObject("fieldPath", field),
				"op", operation,
				"value", value
			)
		);
	}

	static JSONCollection and(JSONCollection... filters) {
		return JSONCollection.ofObject(
			"compositeFilter", JSONCollection.ofObject("op", "AND", "filters", JSONCollection.ofArray((JSONNode[]) filters))
		);
	}

	/**
	 * The results of the collection ordered by name and paged after the previous page's last name. Only
	 * the given fields are returned, and always the name and the times.
	 */
	static JSONCollection query(
			String collection, JSONCollection where, int limit, String after, String... fields
	) {
		JSONCollection select = JSONCollection.emptyArray();
		select.set(0, JSONCollection.ofObject("fieldPath", "__name__"));

		for(int i = 0; i < fields.length; ++i) {
			select.set(i + 1, JSONCollection.ofObject("fieldPath", fields[i]));
		}

		JSONCollection query = JSONCollection.ofObject(
			"from", JSONCollection.ofArray(JSONCollection.ofObject("collectionId", collection)),
			"where", where,
			"select", JSONCollection.ofObject("fields", select),
			"orderBy", JSONCollection.ofArray(JSONCollection.ofObject(
				"field", JSONCollection.ofObject("fieldPath", "__name__"), "direction", "ASCENDING"
			)),
			"limit", limit
		);

		if(after != null) {
			query.set("startAt", JSONCollection.ofObject(
				"values", JSONCollection.ofArray(referenceValue(after)), "before", false
			));
		}

		return query;
	}


	/** @return the documents of a {@code runQuery} response */
	static List<JSONCollection> resultDocuments(JSONCollection response) {
		return response.collections().stream()
			.map((result) -> result.getCollection("document"))
			.filter(Objects::nonNull)
			.toList();
	}

	/** @return the last segment of a path, e.g. a document's id */
	static String id(String path) {
		return path.substring(path.lastIndexOf('/') + 1);
	}

	/** @return the document's fields as plain JSON, see {@link #decode} */
	static JSONCollection fields(JSONCollection document) {
		JSONCollection fields = document.getCollection("fields");
		return fields != null ? decodeFields(fields) : JSONCollection.empty();
	}

	private static JSONCollection decodeFields(JSONCollection fields) {
		JSONCollection decoded = JSONCollection.empty();

		for(JSONNode node : fields) {
			if(node instanceof JSONCollection value) {
				decoded.set(node.name(), decode(value));
			}
		}

		return decoded;
	}

	/**
	 * Converts a typed Firestore value, e.g. {@code {"stringValue": "a"}}, to plain JSON. A reference
	 * becomes its path below the documents root and a timestamp stays a string.
	 */
	static JSONNode decode(JSONCollection value) {
		if(value.has("stringValue")) {
			return JSONObject.ofString(value.getString("stringValue", ""));
		}

		if(value.has("integerValue")) {
			try {
				return JSONObject.ofLong(Long.parseLong(value.getObject("integerValue").stringValue()));
			} catch(NumberFormatException ex) {
				return JSONObject.ofNull();
			}
		}

		if(value.has("doubleValue")) {
			return JSONObject.ofDouble(value.getDouble("doubleValue", 0.0));
		}

		if(value.has("booleanValue")) {
			return JSONObject.ofBoolean(value.getBoolean("booleanValue", false));
		}

		if(value.has("timestampValue")) {
			return JSONObject.ofString(value.getString("timestampValue", ""));
		}

		if(value.has("referenceValue")) {
			String reference = value.getString("referenceValue", "");
			int index = reference.indexOf(DOCUMENTS_MARK);
			return JSONObject.ofString(index < 0 ? reference : reference.substring(index + DOCUMENTS_MARK.length()));
		}

		if(value.has("mapValue")) {
			JSONCollection fields = value.getCollection("mapValue.fields");
			return fields != null ? decodeFields(fields) : JSONCollection.empty();
		}

		if(value.has("arrayValue")) {
			JSONCollection array = JSONCollection.emptyArray();
			JSONCollection values = value.getCollection("arrayValue.values");

			if(values != null) {
				int index = 0;

				for(JSONNode node : values) {
					if(node instanceof JSONCollection item) {
						array.set(index++, decode(item));
					}
				}
			}

			return array;
		}

		return JSONObject.ofNull();
	}

	/**
	 * @return the text of a decoded translated value, e.g. {@code {"cs": "a", "sk": "b"}}, in the
	 *         preferred language, a plain string as it is, otherwise {@code null}
	 */
	static String localized(JSONNode node) {
		if(node instanceof JSONObject object) {
			return object.type() == JSONType.STRING ? object.stringValue() : null;
		}

		if(!(node instanceof JSONCollection translations)) {
			return null;
		}

		for(String language : LANGUAGES) {
			String text = translations.getString(language);

			if(text != null && !text.isBlank()) {
				return text;
			}
		}

		for(JSONNode translation : translations) {
			if(translation instanceof JSONObject object && object.type() == JSONType.STRING
					&& !object.stringValue().isBlank()) {
				return object.stringValue();
			}
		}

		return null;
	}
}
