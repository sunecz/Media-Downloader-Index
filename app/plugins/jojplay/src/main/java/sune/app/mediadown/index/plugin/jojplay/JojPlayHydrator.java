package sune.app.mediadown.index.plugin.jojplay;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.plugin.jojplay.JojPlayTags.Tag;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;
import sune.app.mediadown.index.util.LinkedDataHydrator;

/**
 * Hydrates JOJ Play programs from their Firestore documents, the pages have no data. The source data
 * are {@code {"firestore": {...}, "tags": [...]}}: the document's mapped fields as plain JSON, and
 * the genre, actor and director tags it refers to, each {@code {"id", "type", "name"}}.
 */
final class JojPlayHydrator implements LinkedDataHydrator {

	static final String FORMAT = "jojplay/1";

	private static final String KEY_FIRESTORE = "firestore";
	private static final String KEY_TAGS = "tags";

	// The program's tags in its snapshot, the dictionary is not archived
	private static final String ENTRY_TAGS = "jojplay/tags.json";

	private static final String COLLECTION_SERIES = "contents";
	private static final String COLLECTION_MOVIES = "videos";

	// Fields of the document that are mapped, the rest (markers, sources, ...) is volatile or unused
	private static final List<String> FIELDS = List.of(
		"name", "description", "actors", "availableSeasons", "assets", "created", "originalTagId",
		"originalSeriesTagRef", "duration",
		"year", "pgRating", "rating", "contentType", "cover", "tags", "externals"
	);

	// Fields that refer to tags: the tags of a movie, the actors of a series
	private static final List<String> TAG_FIELDS = List.of("tags", "actors");

	private static final Pattern REGEX_AGE = Pattern.compile("^(\\d+)\\s*\\+?$");

	private static final List<String> EXTRA_KEYS = List.of("ids", "created", "contentType", "pgRating", "rating", "images");

	// The images: extra key, then the name of the series' asset and of the movie's asset. A series
	// without the tag images has only a small cover.
	private static final String[][] IMAGES = {
		{ "landscape", "tag_landscape_cover", "cover" },
		{ "portrait", "tag_portrait_cover", "portrait" },
		{ "banner", "tag_banner", "banner" },
		{ "cover", "series_cover", null },
	};

	private final Common common;
	private final Normalizer normalizer;
	private final Firestore.Documents documents;
	private final JojPlayTags tags;

	JojPlayHydrator(Common common, Normalizer normalizer, Firestore.Documents documents, JojPlayTags tags) {
		this.common = Objects.requireNonNull(common);
		this.normalizer = Objects.requireNonNull(normalizer);
		this.documents = Objects.requireNonNull(documents);
		this.tags = Objects.requireNonNull(tags);
	}

	/** @return the path of the program's document */
	static String path(Program program) {
		String collection = program instanceof Movie ? COLLECTION_MOVIES : COLLECTION_SERIES;
		return collection + "/" + Firestore.id(program.uri().getPath());
	}

	private static String id(String reference) {
		return Firestore.id(reference);
	}

	/** The reduced fields of the document and its tags, see the class description. */
	SourceData source(JSONCollection document) throws Exception {
		JSONCollection fields = Firestore.fields(document);
		JSONCollection reduced = JSONCollection.empty();

		for(String field : FIELDS) {
			JSONNode value = fields.get(field);

			if(value != null) {
				reduced.set(field, value);
			}
		}

		JSONCollection root = JSONCollection.empty();
		root.set(KEY_FIRESTORE, reduced);
		root.set(KEY_TAGS, programTags(fields));
		return new SourceData(FORMAT, root.toString(true));
	}

	/** The document's tags, from the snapshot when replaying one that has them. */
	private JSONCollection programTags(JSONCollection fields) throws Exception {
		Archive.Scope scope = Archive.current();
		byte[] archived = scope != null && scope.isReplay() ? scope.get(ENTRY_TAGS) : null;

		if(archived != null) {
			return JSON.read(new String(archived, Shared.CHARSET));
		}

		JSONCollection resolved = fromDictionary(fields);

		if(scope != null && !scope.isReplay()) {
			scope.put(ENTRY_TAGS, resolved.toString(true).getBytes(Shared.CHARSET));
		}

		return resolved;
	}

	private JSONCollection fromDictionary(JSONCollection fields) throws Exception {
		Map<String, Tag> dictionary = tags.get();
		JSONCollection resolved = JSONCollection.emptyArray();
		Set<String> seen = new LinkedHashSet<>();
		int index = 0;

		for(String field : TAG_FIELDS) {
			if(!(fields.get(field) instanceof JSONCollection references)) {
				continue;
			}

			for(JSONNode reference : references) {
				if(!(reference instanceof JSONObject object) || object.type() != JSONType.STRING) {
					continue;
				}

				Tag tag = dictionary.get(id(object.stringValue()));

				if(tag != null && seen.add(tag.id())) {
					JSONCollection entry = JSONCollection.empty();
					entry.set("id", tag.id());
					entry.set("type", tag.type());
					entry.set("name", tag.name());
					resolved.set(index++, entry);
				}
			}
		}

		return resolved;
	}

	private static Integer integer(JSONNode node) {
		if(node instanceof JSONObject object && object.type() == JSONType.INTEGER) {
			return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, object.longValue()));
		}

		return null;
	}

	private static String image(JSONCollection firestore, String asset) {
		String url = firestore.getString("assets." + asset + ".@1.background");
		return url != null && !url.isBlank() ? url : null;
	}

	private static String firstOf(String... values) {
		for(String value : values) {
			if(value != null && !value.isBlank()) {
				return value;
			}
		}

		return null;
	}

	private static void put(JSONCollection target, String name, String value) {
		if(value != null && !value.isBlank()) {
			target.set(name, value);
		}
	}

	private String text(JSONNode node) {
		String text = Firestore.localized(node);
		return text == null || text.isBlank() ? null : normalizer.normalizeText(text);
	}

	private void mapTags(Program program, JSONCollection data) {
		Set<Genre> genres = new LinkedHashSet<>();
		List<Person> actors = new ArrayList<>();
		List<Person> directors = new ArrayList<>();

		if(data.getCollection(KEY_TAGS) != null) {
			for(JSONCollection tag : data.getCollection(KEY_TAGS).collectionsIterable()) {
				String name = tag.getString("name");

				if(name == null || name.isBlank()) {
					continue;
				}

				switch(tag.getString("type", "")) {
					case JojPlayTags.TYPE_GENRE -> genres.add(common.getGenre(name));
					case JojPlayTags.TYPE_ACTOR -> actors.add(common.getPerson(null, name));
					case JojPlayTags.TYPE_DIRECTOR -> directors.add(common.getPerson(null, name));
					default -> { /* Not mapped */ }
				}
			}
		}

		program.genres(genres);
		program.actors(actors);
		program.directors(directors);
	}

	void map(Program program, JSONCollection data) {
		JSONCollection firestore = data.getCollection(KEY_FIRESTORE);

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		program.availability(null);
		program.countries(Set.of());

		if(firestore == null) {
			return;
		}

		boolean movie = program instanceof Movie;
		program.title(text(firestore.get("name")));
		program.description(text(firestore.get("description")));
		program.year(movie ? validYear(integer(firestore.get("year"))) : null);

		Matcher age = REGEX_AGE.matcher(firestore.getString("pgRating", "").strip());
		program.ageRating(age.matches() ? Integer.valueOf(age.group(1)) : null);

		mapTags(program, data);

		JSONCollection images = JSONCollection.empty();

		for(String[] image : IMAGES) {
			String asset = image[movie ? 2 : 1];

			if(asset != null) {
				put(images, image[0], image(firestore, asset));
			}
		}

		// The landscape image, a movie has its cover also as a plain field, then the others
		String cover = firstOf(
			images.getString("landscape"), movie ? firestore.getString("cover") : null,
			images.getString("cover"), images.getString("portrait"), images.getString("banner")
		);
		program.image(cover == null ? null : Net.uri(cover));

		if(!images.isEmpty()) {
			program.extra().set("images", images);
		}

		JSONCollection ids = JSONCollection.empty();
		put(ids, "id", Firestore.id(program.uri().getPath()));
		// Older series have a slug as the original tag ID
		String tagRef = firestore.getString("originalSeriesTagRef");
		put(ids, "tagId", tagRef != null ? Firestore.id(tagRef) : firestore.getString("originalTagId"));
		program.extra().set("ids", ids);
		put(program.extra(), "created", firestore.getString("created"));
		put(program.extra(), "contentType", firestore.getString("contentType"));
		put(program.extra(), "pgRating", firestore.getString("pgRating"));
		Integer rating = integer(firestore.get("rating"));

		if(rating != null) {
			program.extra().set("rating", rating.intValue());
		}

		if(program instanceof Movie film) {
			Integer duration = integer(firestore.get("duration"));
			film.duration(duration != null && duration > 0 ? Duration.ofMillis(duration) : null);
			// A film is read only when it is published and encoded
			program.availability(ProgramAvailability.VOD);
		} else if(program instanceof TVSeries series) {
			JSONCollection seasons = firestore.getCollection("availableSeasons");
			int count = seasons != null ? seasons.length() : 0;
			series.numberOfSeasons(count > 0 ? count : null);

			if(count > 0) {
				program.availability(ProgramAvailability.VOD);
			}
		}
	}

	private static Integer validYear(Integer year) {
		return year != null && year >= Short.MIN_VALUE && year <= Short.MAX_VALUE ? year : null;
	}

	@Override
	public <T> T hydrate(T object) throws Exception {
		if(object instanceof Program program) {
			SourceData data = source(documents.document(path(program)));
			program.sourceData(data);
			// Map the stored data, so that re-mapping the source data later gives the same result
			map(program, JSON.read(data.json()));
		}

		return object;
	}
}
