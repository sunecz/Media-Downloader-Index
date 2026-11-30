package sune.app.mediadown.index.plugin.jojplay;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * The organization's genre, actor and director tags, loaded once and kept for a day. A program only
 * refers to its tags by their ids.
 */
final class JojPlayTags {

	static final String TYPE_GENRE = "genre";
	static final String TYPE_ACTOR = "actor";
	static final String TYPE_DIRECTOR = "director";

	record Tag(String id, String type, String name) {
	}

	// Ids of the global tag types, the actors have two
	private static final Map<String, String> TYPES = Map.of(
		"jpUxtFrOk7ce9NWnvOpF", TYPE_GENRE,
		"o3bkScX5GkTONI4AOC3J", TYPE_ACTOR,
		"actorTagTypeId", TYPE_ACTOR,
		"gO1NrBLxN5qZcJ00arcs", TYPE_DIRECTOR
	);

	private static final Duration MAX_AGE = Duration.ofDays(1);
	private static final int PAGE_SIZE = 1000;

	private final Firestore.Api api;
	private final Clock clock;

	private Map<String, Tag> tags;
	private Instant loadedAt;

	JojPlayTags(Firestore.Api api) {
		this(api, Clock.systemUTC());
	}

	JojPlayTags(Firestore.Api api, Clock clock) {
		this.api = Objects.requireNonNull(api);
		this.clock = Objects.requireNonNull(clock);
	}

	private void load(String typeId, String type, Map<String, Tag> into) throws Exception {
		JSONCollection where = Firestore.filter(
			"tagTypeRef", "EQUAL", Firestore.referenceValue(Firestore.DOCUMENTS + "/globalTagTypes/" + typeId)
		);
		String after = null;

		while(true) {
			List<JSONCollection> documents = Firestore.resultDocuments(
				api.runQuery(Firestore.ORGANIZATION, Firestore.query("tags", where, PAGE_SIZE, after, "name"))
			);

			for(JSONCollection document : documents) {
				String id = Firestore.id(document.getString("name", ""));
				String name = Firestore.localized(Firestore.fields(document).get("name"));

				if(!id.isEmpty() && name != null) {
					into.put(id, new Tag(id, type, name.strip()));
				}
			}

			if(documents.size() < PAGE_SIZE) {
				return;
			}

			after = documents.get(documents.size() - 1).getString("name");
		}
	}

	/** @return the tags by their ids */
	synchronized Map<String, Tag> get() throws Exception {
		Instant now = clock.instant();

		if(tags == null || Duration.between(loadedAt, now).compareTo(MAX_AGE) > 0) {
			Map<String, Tag> loaded = new HashMap<>();

			for(Map.Entry<String, String> type : TYPES.entrySet()) {
				load(type.getKey(), type.getValue(), loaded);
			}

			tags = Map.copyOf(loaded);
			loadedAt = now;
		}

		return tags;
	}
}
