package sune.app.mediadown.index.plugin.stvr;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.tracking.Payload;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.DefaultLinkedDataHydrator;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.LinkedData;

/**
 * Hydrates STVR programs from their archive pages: a movie if the page is in the movies genre,
 * else a series. The {@code TVSeries} JSON-LD is in the page's {@code @graph}. The source data are
 * {@code {"jsonld": {...}, "genres": [{"path", "name"}], "video": {"duration", "datePublished"},
 * "parts": [{"url", "title", "datePublished"}]}}, with the JSON-LD's image resolved to its URL, the
 * video from the page's {@code VideoObject} and the parts, oldest first, of a movie in more parts.
 */
final class StvrLinkedDataHydrator extends DefaultLinkedDataHydrator
		implements ProgramEntryHandler.TypedHydrator {

	static final String FORMAT = "stvr/2";

	private static final String KEY_JSONLD = "jsonld";
	private static final String KEY_GENRES = "genres";
	private static final String KEY_VIDEO = "video";
	private static final String KEY_PARTS = "parts";
	private static final int MAX_PART_PAGES = 4;
	private static final String TYPE_SERIES = "TVSeries";
	private static final String TYPE_VIDEO = "VideoObject";

	// The genres that tell the type, not genres of the program
	static final String PATH_MOVIES = "/televizia/archiv/filmy";
	static final String PATH_TV_SERIES = "/televizia/archiv/serialy";
	private static final Set<String> PATHS_TYPE = Set.of(PATH_MOVIES, PATH_TV_SERIES);

	// The show's id is the number following /televizia/archiv/
	private static final Pattern REGEX_ID = Pattern.compile("^/televizia/archiv/(\\d+)");

	private static final List<String> EXTRA_KEYS = List.of("ids", KEY_PARTS);

	private final StvrEpisodeLister lister;

	StvrLinkedDataHydrator(Common common, Normalizer normalizer) {
		this(common, normalizer, new StvrEpisodeLister(Requests::of));
	}

	StvrLinkedDataHydrator(Common common, Normalizer normalizer, StvrEpisodeLister lister) {
		super(common, normalizer);
		this.lister = Objects.requireNonNull(lister);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	private static String type(JSONCollection node) {
		return node.getString("@type");
	}

	private static JSONCollection find(JSONCollection graph, String id) {
		for(JSONCollection node : graph.collectionsIterable()) {
			if(id.equals(node.getString("@id"))) {
				return node;
			}
		}

		return null;
	}

	// Replaces the image reference with the URL of the referenced image, drops it if unknown
	private static void resolveImage(JSONCollection series, JSONCollection graph) {
		JSONNode image = series.get("image");

		if(!(image instanceof JSONCollection reference)) {
			return;
		}

		String id = reference.getString("@id");
		JSONCollection target = id != null && graph != null ? find(graph, id) : null;
		String url = target != null ? target.getString("url") : reference.getString("url");

		if(url != null) {
			series.set("image", url);
		} else {
			series.remove("image");
		}
	}

	/** The {@code TVSeries} of the page, in the graph or at the top level. */
	@Override
	protected JSONCollection linkedData(Program program, Document page) throws MissingLinkedDataException {
		for(LinkedData linkedData : LinkedData.from(page)) {
			JSONCollection data = linkedData.data();

			if(TYPE_SERIES.equals(type(data))) {
				resolveImage(data, null);
				return data;
			}

			JSONCollection graph = data.getCollection("@graph");

			if(graph == null) {
				continue;
			}

			for(JSONCollection node : graph.collectionsIterable()) {
				if(TYPE_SERIES.equals(type(node))) {
					resolveImage(node, graph);
					return node;
				}
			}
		}

		throw new MissingLinkedDataException(program.uri(), TYPE_SERIES);
	}

	// Empty if the page has no genres block
	private static JSONCollection genres(Document page) {
		JSONCollection genres = JSONCollection.emptyArray();

		for(Element link : page.select(".content__genres a.hero-genre[href]")) {
			Element name = link.selectFirst("span");
			String path = Net.uri(link.attr("href")).getPath();

			if(name != null && !name.text().isBlank() && path != null) {
				genres.add(JSONCollection.ofObject("path", path, "name", name.text().strip()));
			}
		}

		return genres;
	}

	private static JSONCollection video(Document page) {
		LinkedData data = LinkedData.from(page, TYPE_VIDEO);
		JSONCollection video = JSONCollection.empty();

		if(data != null) {
			for(String key : List.of("duration", "datePublished")) {
				String value = data.data().getString(key);

				if(value != null && !value.isBlank()) {
					video.set(key, value.strip());
				}
			}
		}

		return video;
	}

	// The show's episodes are the parts of a movie, empty if it is in one part
	private JSONCollection parts(URI uri) throws Exception {
		TVSeries series = new TVSeries();
		series.uri(uri);
		series.extra().set("ids", ids(uri));

		List<Episode> episodes = new ArrayList<>();
		JSONCollection position = null;

		for(int i = 0; i < MAX_PART_PAGES; ++i) {
			EpisodeLister.Page page = lister.page(series, position);
			episodes.addAll(page.episodes());
			position = page.next();

			if(position == null) {
				break;
			}
		}

		JSONCollection parts = JSONCollection.emptyArray();

		if(episodes.size() > 1) {
			// Listed newest first
			for(Episode episode : episodes.reversed()) {
				JSONCollection part = JSONCollection.ofObject("url", episode.uri().toString(), "title", episode.title());

				if(episode.datePublished() != null) {
					part.set("datePublished", episode.datePublished().toString());
				}

				parts.add(part);
			}
		}

		return parts;
	}

	@Override
	protected SourceData source(Program program, Document page) throws Exception {
		JSONCollection genres = genres(page);
		JSONCollection parts = movie(genres) ? parts(program.uri()) : JSONCollection.emptyArray();

		return new SourceData(
			FORMAT,
			"{\"" + KEY_JSONLD + "\":" + cleaner().clean(linkedData(program, page))
				+ ",\"" + KEY_GENRES + "\":" + genres.toString(true)
				+ ",\"" + KEY_VIDEO + "\":" + video(page).toString(true)
				+ ",\"" + KEY_PARTS + "\":" + parts.toString(true) + "}"
		);
	}

	/** @return whether the genres, as stored, are of a movie */
	static boolean movie(JSONCollection genres) {
		if(genres == null) {
			return false;
		}

		for(JSONCollection genre : genres.collectionsIterable()) {
			if(PATH_MOVIES.equals(genre.getString("path"))) {
				return true;
			}
		}

		return false;
	}

	@Override
	public Program hydrate(URI uri) throws Exception {
		return hydrate(uri, Payload.EMPTY);
	}

	@Override
	public Program hydrate(URI uri, Payload payload) throws Exception {
		TVSeries probe = new TVSeries();
		probe.uri(uri);
		fetch(probe, payload);
		return program(uri, probe.sourceData());
	}

	/** Creates the program of the stored source data. */
	Program program(URI uri, SourceData source) {
		JSONCollection data = JSON.read(source.json());
		Program program = movie(data.getCollection(KEY_GENRES)) ? new Movie() : new TVSeries();
		program.uri(uri);
		program.sourceData(source);
		map(program, data);
		return program;
	}

	private static JSONCollection ids(URI uri) {
		Matcher matcher = REGEX_ID.matcher(uri.getPath() == null ? "" : uri.getPath());
		JSONCollection ids = JSONCollection.empty();

		if(matcher.find()) {
			ids.set("id", matcher.group(1));
		}

		return ids;
	}

	private Set<Genre> genres(JSONCollection stored) {
		Set<Genre> genres = new LinkedHashSet<>();

		if(stored != null) {
			for(JSONCollection genre : stored.collectionsIterable()) {
				String name = genre.getString("name");

				if(name != null && !name.isBlank() && !PATHS_TYPE.contains(genre.getString("path"))) {
					genres.add(common.getGenre(name));
				}
			}
		}

		return genres;
	}

	private static void video(Movie movie, JSONCollection video) {
		if(video == null) {
			return;
		}

		try {
			String duration = video.getString("duration");
			movie.duration(duration != null ? Duration.parse(duration) : null);
		} catch(DateTimeParseException ex) {
			// Left unset
		}

		try {
			String date = video.getString("datePublished");
			movie.datePublished(date != null ? LocalDate.parse(date).atStartOfDay().atOffset(ZoneOffset.UTC) : null);
		} catch(DateTimeParseException ex) {
			// Left unset
		}
	}

	/** Accepts both this hydrator's format and plain JSON-LD. */
	@Override
	public void map(Program program, JSONCollection data) {
		JSONCollection jsonld = data.getCollection(KEY_JSONLD);

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		super.map(program, jsonld != null ? jsonld : data);
		program.genres(genres(data.getCollection(KEY_GENRES)));

		if(program instanceof Movie movie) {
			video(movie, data.getCollection(KEY_VIDEO));
			JSONCollection parts = data.getCollection(KEY_PARTS);

			if(parts != null && !parts.isEmpty()) {
				movie.extra().set(KEY_PARTS, parts);
			}
		}

		JSONCollection ids = ids(program.uri());

		if(!ids.isEmpty()) {
			program.extra().set("ids", ids);
		}
	}
}
