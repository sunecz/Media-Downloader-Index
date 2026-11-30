package sune.app.mediadown.index.plugin.jojplay;

import java.net.URI;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.listing.Lister;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * Lists the published series or the movies from the Firestore database, page by page. Only the names,
 * update times and the fields that tell a program from other records are read; the update time is
 * the version. A series is a program if it has seasons, a movie if it is a film without a season
 * or episode number.
 */
final class JojPlayLister implements Lister {

	enum Kind {

		SERIES("contents", "series"),
		MOVIES("videos", "videos");

		private final String collection;
		private final String path;

		private Kind(String collection, String path) {
			this.collection = collection;
			this.path = path;
		}

		String collection() {
			return collection;
		}

		/** @return the program's URI, its identity (the page is not read) */
		URI program(String id) {
			return Net.uri("https://play.joj.sk/" + path + "/" + id);
		}
	}

	private static final int PAGE_SIZE = 300;

	private static final String CONTENT_TYPE_FILM = "FILM";

	private final Kind kind;
	private final Firestore.Api api;

	JojPlayLister(Kind kind, Function<URI, Request.Builder> requests) {
		this(kind, Firestore.api(requests));
	}

	JojPlayLister(Kind kind, Firestore.Api api) {
		this.kind = Objects.requireNonNull(kind);
		this.api = Objects.requireNonNull(api);
	}

	private JSONCollection where() {
		return switch(kind) {
			case SERIES -> Firestore.and(
				Firestore.filter("organizationRef", "EQUAL", Firestore.referenceValue(Firestore.ORGANIZATION)),
				Firestore.filter("publishedStatus", "EQUAL", Firestore.stringValue("PUBLISHED")),
				Firestore.filter("type", "EQUAL", Firestore.stringValue("SERIES"))
			);
			case MOVIES -> Firestore.and(
				Firestore.filter("tags", "ARRAY_CONTAINS", Firestore.referenceValue(Firestore.TAG_MOVIE)),
				Firestore.filter("publishedStatus", "EQUAL", Firestore.stringValue("PUBLISHED")),
				Firestore.filter("transcodingStatus", "EQUAL", Firestore.stringValue("ENCODING_DONE")),
				Firestore.filter("processingStatus", "EQUAL", Firestore.stringValue("DONE"))
			);
		};
	}

	private JSONCollection query(String after) {
		return switch(kind) {
			case SERIES -> Firestore.query(kind.collection(), where(), PAGE_SIZE, after, "name", "availableSeasons");
			// An episode has the season or the episode number, and may be of another type than a film
			case MOVIES -> Firestore.query(
				kind.collection(), where(), PAGE_SIZE, after, "name", "seasonNumber", "episodeNumber", "contentType"
			);
		};
	}

	/** Whether the document is a named series with seasons or a film. */
	private boolean isProgram(JSONCollection fields) {
		if(Firestore.localized(fields.get("name")) == null) {
			return false;
		}

		if(kind == Kind.SERIES) {
			return fields.get("availableSeasons") instanceof JSONCollection seasons && !seasons.isEmpty();
		}

		if(kind == Kind.MOVIES) {
			if(fields.has("seasonNumber") || fields.has("episodeNumber")) {
				return false;
			}

			// A film has the type FILM or none
			String type = fields.getString("contentType");
			return type == null || CONTENT_TYPE_FILM.equals(type);
		}

		return true;
	}

	private static Listed listed(URI uri, String updateTime) {
		try {
			return updateTime == null ? Listed.of(uri) : Listed.ofTimestamp(uri, OffsetDateTime.parse(updateTime));
		} catch(DateTimeParseException ex) {
			return Listed.of(uri);
		}
	}

	@Override
	public List<Listed> list(URI uri) throws Exception {
		Map<URI, Listed> programs = new LinkedHashMap<>();
		String after = null;

		while(true) {
			List<JSONCollection> documents = Firestore.resultDocuments(api.runQuery(Firestore.DOCUMENTS, query(after)));

			for(JSONCollection document : documents) {
				if(!isProgram(Firestore.fields(document))) {
					continue;
				}

				URI program = kind.program(Firestore.id(document.getString("name", "")));
				programs.putIfAbsent(program, listed(program, document.getString("updateTime")));
			}

			if(documents.size() < PAGE_SIZE) {
				break;
			}

			after = documents.get(documents.size() - 1).getString("name");
		}

		if(programs.isEmpty()) {
			throw new IllegalStateException("No programs of " + kind + " in " + uri);
		}

		return new ArrayList<>(programs.values());
	}
}
