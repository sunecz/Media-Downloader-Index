package sune.app.mediadown.index.plugin.ceskatelevize;

import java.io.IOException;
import java.net.URI;
import java.text.Normalizer.Form;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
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
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.DefaultLinkedDataCleaner;
import sune.app.mediadown.index.util.DefaultLinkedDataHydrator;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;
import sune.app.mediadown.index.util.LinkedData;

/**
 * Hydrates ČT programs from the JSON-LD and the Next.js data of their pages, the type is decided
 * by the page. The source data are {@code {"jsonld": {...}, "next": {...}, "creatorsPage": [...]}},
 * {@code next} being the Next.js {@code programme} and {@code creatorsPage} the rows of the creators
 * page, if the program links one (see {@link CreatorsPage}).
 */
final class CeskaTelevizeLinkedDataHydrator extends DefaultLinkedDataHydrator
		implements ProgramEntryHandler.TypedHydrator {

	private static final Logger logger = LoggerFactory.getLogger(CeskaTelevizeLinkedDataHydrator.class);

	static final String FORMAT = "ceskatelevize/1";

	static final String ROLE_ACTOR = Program.ROLE_ACTOR;
	static final String ROLE_DIRECTOR = Program.ROLE_DIRECTOR;

	private static final String KEY_JSONLD = "jsonld";
	private static final String KEY_NEXT = "next";
	private static final String KEY_CREATORS_PAGE = "creatorsPage";

	static final String KEY_IS_PLAYABLE = "isPlayable";

	// Extra keys owned by this hydrator
	private static final List<String> EXTRA_KEYS = List.of(
		"ids", "showType", KEY_IS_PLAYABLE, "playabilityError", "playableEpisodeCount", "expires",
		"shortDescription", "labels", "properties", "images", "genres"
	);

	private static final Set<String> LINKED_DATA_TYPES = Set.of("Movie", "TVSeries");

	// Volatile, presentational or derivable keys of the Next.js programme
	private static final DefaultLinkedDataCleaner CLEANER = new DefaultLinkedDataCleaner(Set.of(
		"__typename", "resetCacheAt", "homepageHero", "colorConfig", "sortingOptions", "actionButton",
		"socialSites", "playabilityErrorLongDescription", "defaultSort", "displayOnlyPlayableEpisodes", "robots",
		"placeholderWithFallback", "placeholder", "placeholder2x", "subpage", "subpage2x", "card2x", "logo2x",
		"logoInverted", "logoInverted2x", "poster2x", "desktop2x", "tablet2x", "mobile2x",
		"fallbackDesktop", "fallbackDesktop2x", "fallbackTablet", "fallbackTablet2x",
		"fallbackMobile", "fallbackMobile2x"
	));

	private static final String SHOW_TYPE_MOVIE = "movie";
	private static final String SEASON_PREFIX = "season:";
	private static final String LINK_CREATORS = "Tvůrci";
	private static final String ROLE_LABEL_DIRECTOR = "režie";
	// Headings of the creators page whose labels are characters
	private static final Set<String> CAST_HEADINGS = Set.of("účinkují", "hrají", "obsazení", "osoby a obsazení");

	private static final Pattern REGEX_PEGI = Pattern.compile("^PEGI_(\\d+)$");
	private static final Pattern REGEX_AGE = Pattern.compile("^(\\d+)\\s*\\+$");
	// The website's own split of namesakes, e.g. jan-novak-2
	private static final Pattern REGEX_SUFFIXED_SLUG = Pattern.compile("^.+-\\d+$");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private final Clock clock;

	CeskaTelevizeLinkedDataHydrator(Common common, Normalizer normalizer) {
		this(common, normalizer, Clock.systemUTC());
	}

	CeskaTelevizeLinkedDataHydrator(Common common, Normalizer normalizer, Clock clock) {
		super(common, normalizer);
		this.clock = clock;
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	// Null if optional and not found
	private Document document(URI uri, boolean optional) throws Exception {
		try(Response.OfStream response = Web.requestStream(createRequest(uri))) {
			int code = response.statusCode();

			if(optional && code == 404) {
				return null;
			}

			if(code < 200 || code >= 300) {
				// Not a page failure, the program's own page is accessible
				if(optional) throw new IOException("HTTP " + code + ": " + uri);
				throw new HttpStatusException(code, uri);
			}

			return HTML.from(response);
		}
	}

	@Override
	public Program hydrate(URI uri) throws Exception {
		return extract(uri, document(uri, false), (creators) -> document(creators, true));
	}

	/** As {@link #hydrate(URI)}, with the program's page and the creators page fetcher given. */
	Program extract(URI uri, Document page, PageFetcher creatorsPage) throws Exception {
		JSONCollection jsonld = linkedData(page);
		JSONCollection next = next(uri, page);

		if(jsonld == null && next == null) {
			throw new MissingLinkedDataException(uri, String.join("|", LINKED_DATA_TYPES));
		}

		Program program = create(jsonld, next);
		program.uri(uri);

		List<CreatorsPage.Row> creatorsRows = null;
		URI creators = creatorsUri(next, uri);

		if(creators != null) {
			Document document = creatorsPage.fetch(creators);

			if(document != null) {
				creatorsRows = CreatorsPage.parse(document);
			}
		}

		SourceData data = source(jsonld, next, creatorsRows);
		program.sourceData(data);
		// Map the stored data, so that re-mapping the source data later gives the same result
		map(program, JSON.read(data.json()));
		return program;
	}

	private static Program create(JSONCollection jsonld, JSONCollection next) {
		String type = jsonld != null ? jsonld.getString("@type") : null;

		if(type == null && next != null) {
			type = SHOW_TYPE_MOVIE.equals(next.getString("showType")) ? "Movie" : "TVSeries";
		}

		return "Movie".equals(type) ? new Movie() : new TVSeries();
	}

	private static JSONCollection linkedData(Document page) {
		LinkedData data = LinkedData.from(page, LINKED_DATA_TYPES);
		return data != null ? data.data() : null;
	}

	/** @return the Next.js programme, {@code null} if not found */
	static JSONCollection next(URI uri, Document page) {
		Element script = page.selectFirst("script#__NEXT_DATA__");

		if(script == null) {
			logger.warn("Missing Next.js data: {}", uri);
			return null;
		}

		try {
			JSONCollection programme = collection(JSON.read(script.data()), "props", "pageProps", "data", "programme");

			if(programme == null) {
				logger.warn("Programme not found in Next.js data: {}", uri);
			}

			return programme;
		} catch(RuntimeException ex) {
			// Optional, a website change must not stop indexing
			logger.warn("Invalid Next.js data: {}: {}", uri, ex.getMessage());
			return null;
		}
	}

	private static URI creatorsUri(JSONCollection next, URI uri) {
		for(JSONCollection link : collections(next, "externalLinks")) {
			String url = link.getString("url");

			if(LINK_CREATORS.equals(link.getString("title")) && url != null) {
				URI resolved = uri.resolve(url.strip());
				return uri.getHost().equalsIgnoreCase(resolved.getHost()) ? resolved : null;
			}
		}

		return null;
	}

	private static JSONCollection creatorsPageJson(List<CreatorsPage.Row> rows) {
		JSONCollection array = JSONCollection.emptyArray();

		for(CreatorsPage.Row row : rows) {
			JSONCollection item = JSONCollection.empty();
			item.set("heading", row.heading());

			if(row.label() != null) {
				item.set("label", row.label());
			}

			JSONCollection people = JSONCollection.emptyArray();

			for(CreatorsPage.Person person : row.people()) {
				JSONCollection value = JSONCollection.empty();
				value.set("name", person.name());

				if(person.slug() != null) {
					value.set("slug", person.slug());
				}

				people.add(value);
			}

			item.set("people", people);
			array.add(item);
		}

		return array;
	}

	private SourceData source(JSONCollection jsonld, JSONCollection next, List<CreatorsPage.Row> creatorsRows) {
		List<String> parts = new ArrayList<>(3);

		if(jsonld != null) {
			parts.add("\"" + KEY_JSONLD + "\":" + cleaner().clean(jsonld));
		}

		if(next != null) {
			parts.add("\"" + KEY_NEXT + "\":" + CLEANER.clean(next));
		}

		if(creatorsRows != null && !creatorsRows.isEmpty()) {
			parts.add("\"" + KEY_CREATORS_PAGE + "\":" + cleaner().clean(creatorsPageJson(creatorsRows)));
		}

		return new SourceData(FORMAT, "{" + String.join(",", parts) + "}");
	}

	@Override
	protected SourceData source(Program program, Document page) throws Exception {
		return source(linkedData(page), next(program.uri(), page), null);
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

	private static List<JSONCollection> collections(JSONCollection data, String name) {
		List<JSONCollection> list = new ArrayList<>();
		JSONCollection array = data != null ? data.getCollection(name) : null;

		if(array != null) {
			for(JSONNode node : array) {
				if(node instanceof JSONCollection item) {
					list.add(item);
				}
			}
		}

		return list;
	}

	private static String string(JSONCollection data, String... path) {
		if(data == null || path.length == 0) {
			return null;
		}

		JSONCollection parent = collection(data, java.util.Arrays.copyOf(path, path.length - 1));
		String value = parent != null ? parent.getString(path[path.length - 1]) : null;
		return value != null && !value.isBlank() ? value.strip() : null;
	}

	private static Integer integer(JSONCollection data, String name) {
		JSONObject object = data.getObject(name);
		return object != null && object.type() == JSONType.INTEGER ? object.intValue() : null;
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

	private static Integer match(Pattern pattern, String text) {
		if(text == null) {
			return null;
		}

		Matcher matcher = pattern.matcher(text.strip());

		if(!matcher.matches()) {
			return null;
		}

		try {
			return Integer.valueOf(matcher.group(1));
		} catch(NumberFormatException ex) {
			return null; // Too large
		}
	}

	private static Integer ageRating(JSONCollection next) {
		for(JSONCollection label : collections(next, "labels")) {
			Integer age = match(REGEX_PEGI, label.getString("icon"));

			if(age == null) {
				age = match(REGEX_AGE, label.getString("text"));
			}

			if(age != null) {
				return validAgeRating(age);
			}
		}

		return null;
	}

	private static OffsetDateTime parseDateTime(String value) {
		if(value == null) {
			return null;
		}

		try {
			return OffsetDateTime.parse(value);
		} catch(DateTimeParseException ex) {
			logger.warn("Invalid date-time: '{}'", value);
			return null;
		}
	}

	private static URI uri(String value) {
		return value != null ? Net.uri(value) : null;
	}

	private void mapNext(Program program, JSONCollection next, JSONCollection jsonld) {
		String title = string(next, "title");

		if(title != null) {
			program.title(normalizer.normalizeText(title));
		}

		String description = string(next, "description");

		if(description == null) description = string(next, "shortDescription");
		if(description == null && program.description() == null) description = string(jsonld, "video", "description");

		if(description != null) {
			program.description(normalizer.normalizeHtmlToText(description));
		}

		URI image = uri(string(next, "images", "metaImage"));

		if(image == null) image = uri(string(next, "images", "card"));
		if(image != null) program.image(image);

		// The linked data's dateCreated is the upload date, not the production year
		program.year(parseYear(next.getObject("year")));
		program.ageRating(ageRating(next));

		if(next.getCollection("flatGenres") != null) {
			Set<Genre> genres = new LinkedHashSet<>();

			for(JSONCollection genre : collections(next, "flatGenres")) {
				String name = string(genre, "title");

				if(name != null) {
					genres.add(common.getGenre(name));
				}
			}

			program.genres(genres);
		}

		if(next.getCollection("countriesOfOrigin") != null) {
			Set<Country> countries = new LinkedHashSet<>();

			for(JSONCollection country : collections(next, "countriesOfOrigin")) {
				String code = string(country, "id");

				if(code != null) {
					countries.add(common.getCountry(code, string(country, "title")));
				}
			}

			program.countries(countries);
		}

		if(program instanceof Movie movie) {
			Integer seconds = integer(next, "duration");

			if(seconds != null && seconds > 0) {
				movie.duration(Duration.ofSeconds(seconds));
			}

			OffsetDateTime uploaded = parseDateTime(string(next, "uploadDate"));

			if(uploaded != null) {
				movie.datePublished(uploaded);
			}
		} else if(program instanceof TVSeries series) {
			int seasons = 0;

			for(JSONCollection season : collections(next, "seasons")) {
				String id = string(season, "id");

				if(id != null && id.startsWith(SEASON_PREFIX)) {
					++seasons;
				}
			}

			series.numberOfSeasons(seasons > 0 ? seasons : null);
		}

		fillExtra(program, next);
	}

	private static void fillExtra(Program program, JSONCollection next) {
		JSONCollection extra = program.extra();

		JSONCollection ids = JSONCollection.empty();
		putString(ids, "id", string(next, "id"));
		putString(ids, "sidp", string(next, "sidp"));
		putString(ids, "idec", string(next, "idec"));
		putString(ids, "programmeId", string(next, "programmeId"));
		putCollection(extra, "ids", ids);

		putString(extra, "showType", string(next, "showType"));
		JSONObject playable = next.getObject("isPlayable");

		if(playable != null && playable.type() == JSONType.BOOLEAN) {
			extra.set(KEY_IS_PLAYABLE, playable.booleanValue());
			program.availability(playable.booleanValue() ? ProgramAvailability.VOD : ProgramAvailability.UNAVAILABLE);
		}

		putString(extra, "playabilityError", string(next, "playabilityError"));
		Integer episodes = integer(next, "playableEpisodeCount");

		if(episodes != null) {
			extra.set("playableEpisodeCount", episodes.intValue());
		}

		putString(extra, "expires", string(next, "expires"));
		putString(extra, "shortDescription", string(next, "shortDescription"));

		JSONCollection labels = JSONCollection.emptyArray();

		for(JSONCollection label : collections(next, "labels")) {
			String icon = string(label, "icon");

			if(icon != null && !REGEX_PEGI.matcher(icon).matches()) {
				labels.add(icon);
			}
		}

		putCollection(extra, "labels", labels);

		JSONCollection properties = JSONCollection.emptyArray();

		for(JSONCollection property : collections(next, "properties")) {
			String code = string(property, "code");

			if(code != null) {
				properties.add(code);
			}
		}

		putCollection(extra, "properties", properties);

		JSONCollection images = JSONCollection.empty();
		putString(images, "card", string(next, "images", "card"));
		putString(images, "logo", string(next, "images", "logo"));
		putString(images, "poster", string(next, "images", "poster"));
		putString(images, "hero", string(next, "images", "heroWithFallback", "desktop"));
		putCollection(extra, "images", images);

		JSONCollection genres = JSONCollection.emptyArray();

		for(JSONCollection genre : collections(next, "flatGenres")) {
			JSONCollection value = JSONCollection.empty();
			putString(value, "id", string(genre, "id"));
			putString(value, "slug", string(genre, "slug"));

			if(!value.isEmpty()) {
				genres.add(value);
			}
		}

		putCollection(extra, "genres", genres);
	}

	private static String normalizeRole(String role) {
		String text = java.text.Normalizer.normalize(role, Form.NFC).strip().toLowerCase(Locale.ROOT);
		return WHITESPACE.matcher(text).replaceAll(" ");
	}

	/** @return the role of the creators page's row, {@code null} if none */
	static String role(String heading, String label) {
		if(heading != null && CAST_HEADINGS.contains(normalizeRole(heading))) {
			return ROLE_ACTOR;
		}

		String value = label != null ? label : heading;

		if(value == null || value.isBlank()) {
			return null;
		}

		String role = normalizeRole(value);
		return ROLE_LABEL_DIRECTOR.equals(role) ? ROLE_DIRECTOR : role;
	}

	private Person person(String name, String slug) {
		String identifier = slug != null && REGEX_SUFFIXED_SLUG.matcher(slug).matches() ? slug : null;
		return common.getPerson(identifier, name);
	}

	private static void add(Map<String, List<Person>> credits, String role, Person person) {
		credits.computeIfAbsent(role, (_) -> new ArrayList<>()).add(person);
	}

	/** People of the creators page if any, otherwise of the creators text. */
	private Map<String, List<Person>> credits(JSONCollection creatorsPageData, JSONCollection next) {
		Map<String, List<Person>> credits = new LinkedHashMap<>();

		if(creatorsPageData != null && !creatorsPageData.isEmpty()) {
			for(JSONNode node : creatorsPageData) {
				if(!(node instanceof JSONCollection row)) {
					continue;
				}

				String role = role(string(row, "heading"), string(row, "label"));

				if(role == null) {
					continue;
				}

				for(JSONCollection person : collections(row, "people")) {
					String name = string(person, "name");

					if(name != null) {
						add(credits, role, person(name, string(person, "slug")));
					}
				}
			}
		} else if(next != null) {
			CreatorsTextParser.parse(string(next, "creators")).forEach((role, names) -> {
				for(String name : names) {
					add(credits, role, person(name, null));
				}
			});
		}

		return credits;
	}

	// The earliest future time of the message and a playable program's expiry
	private OffsetDateTime expectedChangeAt(Program program, JSONCollection next) {
		ZonedDateTime now = ZonedDateTime.now(clock);
		List<OffsetDateTime> times = new ArrayList<>(PlayabilityMessage.times(string(next, "playabilityError"), now));

		if(program.availability() == ProgramAvailability.VOD) {
			OffsetDateTime expires = parseDateTime(string(next, "expires"));

			if(expires != null) {
				times.add(expires);
			}
		}

		return times.stream()
			.filter((time) -> time.toInstant().isAfter(now.toInstant()))
			.min(OffsetDateTime::compareTo)
			.orElse(null);
	}

	@Override
	public void map(Program program, JSONCollection data) {
		JSONCollection jsonld = data.getCollection(KEY_JSONLD);
		JSONCollection next = data.getCollection(KEY_NEXT);

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		program.availability(null);
		program.expectedChangeAt(null);

		if(jsonld != null) {
			super.map(program, jsonld);
		}

		if(next != null) {
			mapNext(program, next, jsonld);
			program.expectedChangeAt(expectedChangeAt(program, next));
		}

		program.credits(credits(data.getCollection(KEY_CREATORS_PAGE), next));
	}

	@FunctionalInterface
	static interface PageFetcher {

		/** @return the page, {@code null} if not found */
		Document fetch(URI uri) throws Exception;
	}
}
