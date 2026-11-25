package sune.app.mediadown.index.plugin.oneplay;

import java.net.URI;
import java.text.Normalizer.Form;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.DefaultLinkedDataHydrator;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Hydrates Oneplay programs from the JSON-LD and the Nuxt data of their pages. The source data are
 * {@code {"jsonld": {...}, "page": {...}}}, {@code page} being reduced from the Nuxt
 * {@code pinia.content.page}, whose blocks equal those of the API's {@code page.content.display}:
 * {@code id}, {@code contentType}, {@code header} (without volatile keys), {@code info} (the info
 * block's rows) and {@code tileTypes} (e.g. {@code episode}, {@code epgitem}).
 */
final class OneplayLinkedDataHydrator extends DefaultLinkedDataHydrator {

	private static final Logger logger = LoggerFactory.getLogger(OneplayLinkedDataHydrator.class);

	static final String FORMAT = "oneplay/1";

	private static final String KEY_JSONLD = "jsonld";
	private static final String KEY_PAGE = "page";

	/** Extra key, the page's {@code mainAction} and {@code tileTypes}. */
	static final String KEY_DISTRIBUTION = "distribution";

	// Extra keys owned by this hydrator
	private static final List<String> EXTRA_KEYS = List.of(
		"ids", "originalTitle", "rating", "audioLanguages", "yearRange", "links", "images", "category",
		KEY_DISTRIBUTION
	);

	// Volatile or unrelated to the content
	private static final Set<String> HEADER_VOLATILE_KEYS = Set.of(
		"id", "subTitle", "additionalLabels", "cwElement", "refs", "backgroundPlayer"
	);

	private static final String SCHEMA_HEADER = "ContentHeaderBlock";
	private static final String SCHEMA_INFO = "OnairContentInfoBlock";
	private static final String SCHEMA_CAROUSEL = "CarouselBlock";
	// Similar programs
	private static final String TEMPLATE_SIMILAR = "portraitGrid";

	private static final String TILE_EPISODE = "episode";
	private static final String TILE_EPG_ITEM = "epgitem";

	private static final String ICON_CSFD = "csfd";

	// Info row labels, without the colon
	static final String LABEL_YEAR = "Rok";
	static final String LABEL_GENRES = "Žánr";
	static final String LABEL_COUNTRIES = "Země původu";
	static final String LABEL_ORIGINAL_TITLE = "Původní název";
	static final String LABEL_RATING = "Hodnocení";
	static final String LABEL_AGE_RATING = "Věkové hodnocení";
	static final String LABEL_DURATION = "Délka";
	static final String LABEL_SEASONS = "Počet sérií";
	static final String LABEL_AUDIO = "Jazyk zvuku";
	static final String LABEL_DIRECTORS = "Režie";
	static final String LABEL_ACTORS = "Hrají";

	private static final Pattern REGEX_YEAR = Pattern.compile("\\b(\\d{4})\\b");
	private static final Pattern REGEX_INTEGER = Pattern.compile("(\\d+)");
	private static final Pattern REGEX_PERCENT = Pattern.compile("(\\d+)\\s*%");
	private static final Pattern REGEX_DURATION = Pattern.compile(
		"^(?:(\\d+)\\s*h)?\\s*(?:(\\d+)\\s*m(?:in)?)?$", Pattern.CASE_INSENSITIVE
	);
	private static final Pattern REGEX_PERSON_CONTENT_ID = Pattern.compile("^person\\.(\\d+)$");
	private static final Pattern REGEX_PERSON_URL = Pattern.compile("/p/(\\d+)-");

	OneplayLinkedDataHydrator(Common common, Normalizer normalizer) {
		super(common, normalizer);
	}

	private static Map<?, ?> map(Object value) {
		return value instanceof Map ? (Map<?, ?>) value : null;
	}

	private static List<?> list(Object value) {
		return value instanceof List ? (List<?>) value : List.of();
	}

	private static Object value(Object object, String key) {
		Map<?, ?> map = map(object);
		return map != null ? map.get(key) : null;
	}

	private static Object reducedMainAction(Object mainAction) {
		if(map(mainAction) == null) {
			return null;
		}

		Map<String, Object> reduced = new LinkedHashMap<>();
		reduced.put("name", value(mainAction, "name"));
		reduced.put("call", value(value(mainAction, "action"), "call"));
		return reduced;
	}

	private static Map<String, Object> reducedHeader(Map<?, ?> header) {
		Map<String, Object> reduced = new LinkedHashMap<>();

		for(Map.Entry<?, ?> entry : header.entrySet()) {
			String key = String.valueOf(entry.getKey());

			if(!HEADER_VOLATILE_KEYS.contains(key)) {
				reduced.put(key, entry.getValue());
			}
		}

		reduced.computeIfPresent("mainAction", (_, v) -> reducedMainAction(v));
		return reduced;
	}

	/** @return the reduced page, {@code null} if not found */
	static Map<String, Object> page(OneplayNuxt nuxt) {
		Map<?, ?> page = map(nuxt.get("pinia", "content", "page"));

		if(page == null) {
			return null;
		}

		Map<String, Object> reduced = new LinkedHashMap<>();
		Set<String> tileTypes = new TreeSet<>();
		reduced.put("id", page.get("id"));
		reduced.put("contentType", page.get("metaContentType"));

		for(Object block : list(page.get("blocks"))) {
			Object schema = value(block, "schema");

			if(SCHEMA_HEADER.equals(schema) && !reduced.containsKey("header")) {
				reduced.put("header", reducedHeader(map(block)));
			} else if(SCHEMA_INFO.equals(schema) && !reduced.containsKey("info")) {
				reduced.put("info", value(value(block, "additionalContentData"), "lists"));
			} else if(SCHEMA_CAROUSEL.equals(schema) && !TEMPLATE_SIMILAR.equals(value(block, "template"))) {
				for(Object carousel : list(value(block, "carousels"))) {
					for(Object tile : list(value(carousel, "tiles"))) {
						Object type = value(value(tile, "tracking"), "type");

						if(type instanceof String) {
							tileTypes.add((String) type);
						}
					}
				}
			}
		}

		reduced.put("tileTypes", new ArrayList<>(tileTypes));
		return reduced;
	}

	// Null if not available
	private String pageData(Program program, Document page) {
		try {
			OneplayNuxt nuxt = OneplayNuxt.of(page);

			if(nuxt == null) {
				logger.warn("Missing Nuxt data: {}", program.uri());
				return null;
			}

			Map<String, Object> data = page(nuxt);

			if(data == null) {
				logger.warn("Page not found in Nuxt data: {}", program.uri());
				return null;
			}

			return cleaner().clean(OneplayNuxt.toCollection(data));
		} catch(RuntimeException ex) {
			// Optional, a website change must not stop indexing
			logger.warn("Invalid Nuxt data: {}: {}", program.uri(), ex.getMessage());
			return null;
		}
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	@Override
	protected SourceData source(Program program, Document page) throws Exception {
		StringBuilder json = new StringBuilder();
		json.append("{\"").append(KEY_JSONLD).append("\":").append(cleaner().clean(linkedData(program, page)));
		String data = pageData(program, page);

		if(data != null) {
			json.append(",\"").append(KEY_PAGE).append("\":").append(data);
		}

		return new SourceData(FORMAT, json.append('}').toString());
	}

	private static String string(JSONCollection data, String name) {
		if(data == null) {
			return null;
		}

		JSONObject object = data.getObject(name);
		return object != null && object.type() == JSONType.STRING ? object.stringValue() : null;
	}

	private static List<JSONCollection> collections(JSONCollection array) {
		List<JSONCollection> list = new ArrayList<>();

		if(array != null) {
			for(JSONNode node : array) {
				if(node instanceof JSONCollection) {
					list.add((JSONCollection) node);
				}
			}
		}

		return list;
	}

	private static JSONCollection collection(JSONCollection data, String... path) {
		JSONCollection current = data;

		for(String name : path) {
			if(current == null) {
				return null;
			}

			current = current.getCollection(name);
		}

		return current;
	}

	private static String normalizeLabel(String label) {
		String text = java.text.Normalizer.normalize(label, Form.NFC).strip();
		return text.endsWith(":") ? text.substring(0, text.length() - 1).strip() : text;
	}

	/** @return the info rows' values by label */
	static Map<String, List<JSONCollection>> rows(JSONCollection info) {
		Map<String, List<JSONCollection>> rows = new HashMap<>();

		for(JSONCollection row : collections(info)) {
			String label = string(row.getCollection("label"), "name");

			if(label != null) {
				rows.putIfAbsent(normalizeLabel(label), collections(row.getCollection("valueList")));
			}
		}

		return rows;
	}

	private static List<String> names(List<JSONCollection> values) {
		List<String> names = new ArrayList<>();

		if(values != null) {
			for(JSONCollection value : values) {
				String name = string(value, "name");

				if(name != null && !name.isBlank()) {
					names.add(name.strip());
				}
			}
		}

		return names;
	}

	private static String first(Map<String, List<JSONCollection>> rows, String label) {
		List<String> names = names(rows.get(label));
		return names.isEmpty() ? null : names.get(0);
	}

	private static Integer match(Pattern pattern, String text) {
		if(text == null) {
			return null;
		}

		Matcher matcher = pattern.matcher(text);

		if(!matcher.find()) {
			return null;
		}

		try {
			return Integer.valueOf(matcher.group(1));
		} catch(NumberFormatException ex) {
			return null; // Too large
		}
	}

	private static List<Integer> years(String text) {
		List<Integer> years = new ArrayList<>();

		if(text != null) {
			Matcher matcher = REGEX_YEAR.matcher(text);

			while(matcher.find()) {
				years.add(Integer.valueOf(matcher.group(1)));
			}
		}

		return years;
	}

	/** Parses e.g. {@code 1h 23m}, {@code 45m} or {@code 2h}. */
	static Duration parseDuration(String text) {
		if(text == null) {
			return null;
		}

		Matcher matcher = REGEX_DURATION.matcher(text.strip());

		if(!matcher.matches() || (matcher.group(1) == null && matcher.group(2) == null)) {
			return null;
		}

		long hours = matcher.group(1) != null ? Long.parseLong(matcher.group(1)) : 0L;
		long minutes = matcher.group(2) != null ? Long.parseLong(matcher.group(2)) : 0L;
		Duration duration = Duration.ofHours(hours).plusMinutes(minutes);
		return duration.isZero() ? null : duration;
	}

	private static String personId(JSONCollection value) {
		JSONCollection action = value.getCollection("action");
		String contentId = string(collection(action, "params", "payload"), "contentId");
		Matcher matcher;

		if(contentId != null && (matcher = REGEX_PERSON_CONTENT_ID.matcher(contentId)).matches()) {
			return matcher.group(1);
		}

		String url = string(collection(action, "route"), "url");

		if(url != null && (matcher = REGEX_PERSON_URL.matcher(url)).find()) {
			return matcher.group(1);
		}

		return null;
	}

	private List<Person> people(List<JSONCollection> values) {
		List<Person> people = new ArrayList<>();

		if(values != null) {
			for(JSONCollection value : values) {
				String name = string(value, "name");

				if(name != null && !name.isBlank()) {
					people.add(common.getPerson(personId(value), name.strip()));
				}
			}
		}

		return people;
	}

	private static void putString(JSONCollection target, String name, String value) {
		if(value != null && !value.isBlank()) {
			target.set(name, value);
		}
	}

	private static void putCollection(JSONCollection target, String name, JSONCollection value) {
		if(value != null && !value.isEmpty()) {
			target.set(name, value);
		}
	}

	private static String csfd(JSONCollection header) {
		for(JSONCollection label : collections(header != null ? header.getCollection("labels") : null)) {
			if(ICON_CSFD.equals(string(label.getCollection("style"), "iconType"))) {
				String url = string(collection(label, "action", "data"), "url");

				if(url != null) {
					return url;
				}
			}
		}

		return null;
	}

	private static Set<String> tileTypes(JSONCollection page) {
		Set<String> types = new LinkedHashSet<>();
		JSONCollection array = page.getCollection("tileTypes");

		if(array != null) {
			for(JSONObject object : array.objectsIterable()) {
				if(object.type() == JSONType.STRING) {
					types.add(object.stringValue());
				}
			}
		}

		return types;
	}

	private static ProgramAvailability availability(Program program, JSONCollection page) {
		if(program instanceof TVSeries) {
			Set<String> types = tileTypes(page);
			return types.contains(TILE_EPISODE) ? ProgramAvailability.VOD
				: types.contains(TILE_EPG_ITEM) ? ProgramAvailability.EPG
				: ProgramAvailability.UNAVAILABLE;
		}

		JSONCollection mainAction = collection(page, "header", "mainAction");

		if(mainAction == null) {
			return null;
		}

		return string(mainAction, "call") != null ? ProgramAvailability.VOD : ProgramAvailability.UNAVAILABLE;
	}

	private static JSONCollection distribution(JSONCollection page) {
		JSONCollection distribution = JSONCollection.empty();
		JSONCollection mainAction = collection(page, "header", "mainAction");
		JSONCollection tileTypes = page.getCollection("tileTypes");

		if(mainAction != null) {
			distribution.set("mainAction", mainAction.copy());
		}

		if(tileTypes != null) {
			distribution.set("tileTypes", tileTypes.copy());
		}

		return distribution;
	}

	private void fillExtra(Program program, JSONCollection page, Map<String, List<JSONCollection>> rows) {
		JSONCollection extra = program.extra();
		JSONCollection header = page.getCollection("header");

		JSONCollection ids = JSONCollection.empty();
		String id = string(page, "id");
		String contentType = string(page, "contentType");
		putString(ids, "id", id);

		if(id != null && contentType != null) {
			ids.set("contentId", contentType + "." + id);
		}

		putCollection(extra, "ids", ids);
		putString(extra, "originalTitle", first(rows, LABEL_ORIGINAL_TITLE));

		Integer rating = match(REGEX_PERCENT, first(rows, LABEL_RATING));

		if(rating != null) {
			extra.set("rating", rating.intValue());
		}

		List<String> audio = names(rows.get(LABEL_AUDIO));

		if(!audio.isEmpty()) {
			JSONCollection languages = JSONCollection.emptyArray();
			audio.forEach(languages::add);
			extra.set("audioLanguages", languages);
		}

		List<Integer> years = years(first(rows, LABEL_YEAR));

		if(years.size() > 1) {
			JSONCollection range = JSONCollection.empty();
			range.set("from", years.get(0).intValue());
			range.set("to", years.get(years.size() - 1).intValue());
			extra.set("yearRange", range);
		}

		JSONCollection links = JSONCollection.empty();
		putString(links, "csfd", csfd(header));
		putCollection(extra, "links", links);

		JSONCollection images = JSONCollection.empty();
		JSONCollection background = header != null ? header.getCollection("bgImage") : null;
		putString(images, "background", string(background, "normal"));
		putString(images, "backgroundSmall", string(background, "small"));
		putString(images, "logo", string(header, "logo"));
		putCollection(extra, "images", images);

		putString(extra, "category", string(header, "contentCategory"));
		putCollection(extra, KEY_DISTRIBUTION, distribution(page));
	}

	private void mapPage(Program program, JSONCollection page) {
		Map<String, List<JSONCollection>> rows = rows(page.getCollection("info"));

		List<Integer> years = years(first(rows, LABEL_YEAR));
		Integer year = years.isEmpty() ? null : validYear(years.get(0));

		if(year != null) {
			program.year(year);
		}

		Integer ageRating = validAgeRating(match(REGEX_INTEGER, first(rows, LABEL_AGE_RATING)));

		if(ageRating != null) {
			program.ageRating(ageRating);
		}

		Set<Genre> genres = new LinkedHashSet<>();

		for(String name : names(rows.get(LABEL_GENRES))) {
			genres.add(common.getGenre(name));
		}

		if(!genres.isEmpty()) {
			program.genres(genres);
		}

		if(program.countries().isEmpty()) {
			Set<Country> countries = new LinkedHashSet<>();

			for(String name : names(rows.get(LABEL_COUNTRIES))) {
				countries.add(common.getCountryByName(name));
			}

			program.countries(countries);
		}

		// With identifiers, unlike the JSON-LD's
		List<Person> directors = people(rows.get(LABEL_DIRECTORS));
		List<Person> actors = people(rows.get(LABEL_ACTORS));

		if(!directors.isEmpty()) program.directors(directors);
		if(!actors.isEmpty()) program.actors(actors);

		if(program instanceof Movie) {
			Duration duration = parseDuration(first(rows, LABEL_DURATION));

			if(duration != null) {
				((Movie) program).duration(duration);
			}
		} else if(program instanceof TVSeries) {
			Integer seasons = match(REGEX_INTEGER, first(rows, LABEL_SEASONS));

			if(seasons != null && seasons > 0) {
				((TVSeries) program).numberOfSeasons(seasons);
			}
		}

		fillExtra(program, page, rows);
		program.availability(availability(program, page));
	}

	/** Accepts both this hydrator's format and plain JSON-LD. */
	@Override
	public void map(Program program, JSONCollection data) {
		JSONCollection jsonld = data.getCollection(KEY_JSONLD);
		JSONCollection page = data.getCollection(KEY_PAGE);

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		program.availability(null);

		super.map(program, jsonld != null ? jsonld : data);

		if(page != null) {
			mapPage(program, page);
		}
	}
}
