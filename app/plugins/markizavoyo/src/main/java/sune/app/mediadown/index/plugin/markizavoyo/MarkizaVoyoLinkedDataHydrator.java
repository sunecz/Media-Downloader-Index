package sune.app.mediadown.index.plugin.markizavoyo;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.DefaultLinkedDataHydrator;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;
import sune.app.mediadown.index.util.LinkedData;

/**
 * Hydrates Markíza Voyo programs from the JSON-LD of their pages, the type is decided by the page.
 * The source data are {@code {"jsonld": {...}}}.
 */
final class MarkizaVoyoLinkedDataHydrator extends DefaultLinkedDataHydrator
		implements ProgramEntryHandler.TypedHydrator {

	static final String FORMAT = "markizavoyo/1";

	private static final String KEY_JSONLD = "jsonld";

	private static final Set<String> LINKED_DATA_TYPES = Set.of("Movie", "TVSeries");

	// The program's id is the number leading the last path segment, e.g. /serialy/120-dobry-doktor
	private static final Pattern REGEX_ID = Pattern.compile("/(\\d+)-[^/]*$");

	private static final List<String> EXTRA_KEYS = List.of("ids");

	MarkizaVoyoLinkedDataHydrator(Common common, Normalizer normalizer) {
		super(common, normalizer);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	private Document document(URI uri) throws Exception {
		try(Response.OfStream response = Web.requestStream(createRequest(uri))) {
			int code = response.statusCode();

			if(code < 200 || code >= 300) {
				throw new HttpStatusException(code, uri);
			}

			return HTML.from(response);
		}
	}

	@Override
	public Program hydrate(URI uri) throws Exception {
		return extract(uri, document(uri));
	}

	/** As {@link #hydrate(URI)}, with the page given. */
	Program extract(URI uri, Document page) throws MissingLinkedDataException {
		LinkedData data = LinkedData.from(page, LINKED_DATA_TYPES);

		if(data == null) {
			throw new MissingLinkedDataException(uri, String.join("|", LINKED_DATA_TYPES));
		}

		Program program = "Movie".equals(data.data().getString("@type")) ? new Movie() : new TVSeries();
		program.uri(uri);

		SourceData source = new SourceData(
			FORMAT, "{\"" + KEY_JSONLD + "\":" + cleaner().clean(data.data()) + "}"
		);
		program.sourceData(source);
		// Map the stored data, so that re-mapping the source data later gives the same result
		map(program, JSON.read(source.json()));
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

	/** Accepts both this hydrator's format and plain JSON-LD. */
	@Override
	public void map(Program program, JSONCollection data) {
		JSONCollection jsonld = data.getCollection(KEY_JSONLD);
		JSONCollection linkedData = jsonld != null ? jsonld : data;

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		super.map(program, linkedData);

		if(program instanceof TVSeries series) {
			JSONObject episodes = linkedData.getObject("numberOfEpisodes");

			if(episodes != null && episodes.type() == JSONType.INTEGER) {
				series.numberOfEpisodes(episodes.intValue());
			}
		}

		JSONCollection ids = ids(program.uri());

		if(!ids.isEmpty()) {
			program.extra().set("ids", ids);
		}
	}
}
