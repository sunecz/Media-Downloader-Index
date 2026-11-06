package sune.app.mediadown.index.util;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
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

/**
 * Hydrates programs from the schema.org linked data (JSON-LD) of their pages in two steps:
 * <ol>
 * <li>Fetch: the linked data are downloaded, cleaned up and stored as the program's source data.</li>
 * <li>Map: the data are mapped to the program's fields without network access,
 *     so the mapping can be re-run on the stored source data.</li>
 * </ol>
 */
@Component
public class DefaultLinkedDataHydrator implements LinkedDataHydrator {

	private static final Logger logger = LoggerFactory.getLogger(DefaultLinkedDataHydrator.class);

	private static final Regex REGEX_SPLIT_COUNTRIES = Regex.of("\\s*[/,]\\s*");
	private static final Regex REGEX_DATE = Regex.of("^\\d{4}-\\d{2}-\\d{2}");

	protected final Common common;
	protected final Normalizer normalizer;

	protected DefaultLinkedDataHydrator(Common common, Normalizer normalizer) {
		this.common = Objects.requireNonNull(common);
		this.normalizer = Objects.requireNonNull(normalizer);
	}

	private static JSON.JSONCollection linkedData(Request request, String type) throws Exception {
		try(Response.OfStream response = Web.requestStream(request)) {
			final int code = response.statusCode();

			if(code < 200 || code >= 300) {
				throw new HttpStatusException(code, request.uri());
			}

			LinkedData data = LinkedData.from(HTML.from(response), type);

			if(data == null) {
				throw new MissingLinkedDataException(request.uri(), type);
			}

			return data.data();
		}
	}

	private static URI imageObject(JSON.JSONNode node) {
		if(node instanceof JSON.JSONCollection coll) {
			return Optional.ofNullable(coll.getString("url")).map(Net::uri).orElse(null);
		} else if(node instanceof JSON.JSONObject object && object.type() == JSON.JSONType.STRING) {
			return Net.uri(object.stringValue());
		} else {
			return null;
		}
	}

	private static String string(JSON.JSONNode node) {
		return node instanceof JSON.JSONObject object && object.type() == JSON.JSONType.STRING
			? object.stringValue()
			: null;
	}

	// Elements of an array, or the single value itself (objects are not iterated)
	private static List<JSON.JSONNode> elements(JSON.JSONNode node) {
		if(node instanceof JSON.JSONCollection coll && coll.type() == JSON.JSONType.ARRAY) {
			List<JSON.JSONNode> elements = new ArrayList<>();
			coll.forEach(elements::add);
			return elements;
		}

		return node == null ? List.of() : List.of(node);
	}

	// Text values, or the names of objects (e.g. {"@type": "Country", "name": "..."})
	private static List<String> names(JSON.JSONNode node) {
		return elements(node).stream()
			.map((e) -> e instanceof JSON.JSONCollection coll ? coll.getString("name") : string(e))
			.filter((v) -> v != null && !v.isBlank())
			.toList();
	}

	private static Integer getInteger(JSON.JSONCollection data, String name) {
		JSON.JSONObject object = data.getObject(name);
		return object != null && object.type() == JSON.JSONType.INTEGER ? object.intValue() : null;
	}

	private static <T> T parse(String value, Function<String, T> parser, String what) {
		if(value == null || value.isBlank()) {
			return null;
		}

		try {
			return parser.apply(value.strip());
		} catch(DateTimeParseException ex) {
			logger.warn("Invalid {}: '{}'", what, value);
			return null;
		}
	}

	private static OffsetDateTime parseDateTime(String value) {
		return parse(value, (v) -> {
			if(v.length() == 10 && REGEX_DATE.matcher(v).find()) {
				return LocalDate.parse(v).atStartOfDay().atOffset(ZoneOffset.UTC);
			}

			return OffsetDateTime.parse(v);
		}, "date-time");
	}

	private static LocalDate parseDate(String value) {
		return parse(value, (v) -> {
			if(!REGEX_DATE.matcher(v).find()) {
				throw new DateTimeParseException("Not a date", v, 0);
			}

			return LocalDate.parse(v.substring(0, 10));
		}, "date");
	}

	private static Duration parseDuration(String value) {
		return parse(value, Duration::parse, "duration");
	}

	private Set<Country> countries(JSON.JSONNode node) {
		return names(node).stream()
			.flatMap((name) -> Stream.of(REGEX_SPLIT_COUNTRIES.split(name)))
			.filter((name) -> !name.isBlank())
			.map(common::getCountryByName)
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private Person person(JSON.JSONNode node) {
		if(node instanceof JSON.JSONCollection coll) {
			String name = coll.getString("name");

			if(name == null || name.isBlank()) {
				return null;
			}

			String identifier = Optional.ofNullable(coll.getString("@id")).orElseGet(() -> coll.getString("url"));
			return common.getPerson(identifier, name);
		}

		String name = string(node);
		return name == null || name.isBlank() ? null : common.getPerson(null, name);
	}

	// Ordered, the order is the billing order
	private List<Person> persons(JSON.JSONNode node) {
		return elements(node).stream()
			.map(this::person)
			.filter(Objects::nonNull)
			.toList();
	}

	private Set<Genre> genres(JSON.JSONNode node) {
		return names(node).stream()
			.map(common::getGenre)
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private JSON.JSONCollection linkedData(URI uri, String type) throws Exception {
		Web.Request request = createRequest(uri);

		if(request == null) {
			throw new IllegalArgumentException("Invalid request");
		}

		return linkedData(request, type);
	}

	protected Web.Request createRequest(URI uri) {
		return Web.Request.of(uri).GET();
	}

	protected LinkedDataCleaner cleaner() {
		return DefaultLinkedDataCleaner.INSTANCE;
	}

	private static String linkedDataType(Program program) {
		return switch(program.type()) {
			case MOVIE -> "Movie";
			case TV_SERIES -> "TVSeries";
		};
	}

	/** Fetches the program's linked data, stores them cleaned up as its source data and returns them. */
	protected JSON.JSONCollection fetch(Program program) throws Exception {
		JSON.JSONCollection data = linkedData(program.uri(), linkedDataType(program));
		String json = cleaner().clean(data);
		program.sourceData(new SourceData(SourceData.FORMAT_JSONLD, json));
		// Map the stored data, so that re-mapping the source data later gives the same result
		return JSON.read(json);
	}

	protected void mapProgram(Program program, JSON.JSONCollection data) {
		program.title(normalizer.normalizeText(data.getString("name")));
		program.description(normalizer.normalizeHtmlToText(data.getString("description")));
		program.image(imageObject(data.get("image")));
		program.countries(countries(data.get("countryOfOrigin")));
		program.actors(persons(data.get("actor")));
		program.directors(persons(data.get("director")));
		program.genres(genres(data.get("genre")));
	}

	protected void map(Movie movie, JSON.JSONCollection data) {
		mapProgram(movie, data);
		movie.datePublished(parseDateTime(data.getString("datePublished")));
		movie.duration(parseDuration(data.getString("duration")));
	}

	protected void map(TVSeries series, JSON.JSONCollection data) {
		mapProgram(series, data);
		series.startDate(parseDate(data.getString("startDate")));
		series.endDate(parseDate(data.getString("endDate")));
		series.numberOfSeasons(getInteger(data, "numberOfSeasons"));
	}

	/** Maps the cleaned-up linked data to the program's fields. */
	public void map(Program program, JSON.JSONCollection data) {
		if(program instanceof TVSeries series) {
			map(series, data);
		} else if(program instanceof Movie movie) {
			map(movie, data);
		} else {
			mapProgram(program, data);
		}
	}

	@Override
	public <T> T hydrate(T object) throws Exception {
		if(object instanceof Program program) {
			map(program, fetch(program));
		}

		return object;
	}
}
