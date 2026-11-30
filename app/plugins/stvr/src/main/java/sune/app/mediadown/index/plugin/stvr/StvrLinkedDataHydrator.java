package sune.app.mediadown.index.plugin.stvr;

import java.net.URI;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.DefaultLinkedDataHydrator;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.LinkedData;

/**
 * Hydrates STVR programs from the JSON-LD of their archive pages. The {@code TVSeries} is in the page's
 * {@code @graph}, its image refers to an {@code ImageObject} there. The source data are
 * {@code {"jsonld": {...}}} with the image resolved to its URL.
 */
final class StvrLinkedDataHydrator extends DefaultLinkedDataHydrator {

	static final String FORMAT = "stvr/1";

	private static final String KEY_JSONLD = "jsonld";
	private static final String TYPE_SERIES = "TVSeries";

	// The show's id is the number following /televizia/archiv/
	private static final Pattern REGEX_ID = Pattern.compile("^/televizia/archiv/(\\d+)");

	private static final List<String> EXTRA_KEYS = List.of("ids");

	StvrLinkedDataHydrator(Common common, Normalizer normalizer) {
		super(common, normalizer);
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

	@Override
	protected SourceData source(Program program, Document page) throws Exception {
		return new SourceData(
			FORMAT, "{\"" + KEY_JSONLD + "\":" + cleaner().clean(linkedData(program, page)) + "}"
		);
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

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		super.map(program, jsonld != null ? jsonld : data);

		JSONCollection ids = ids(program.uri());

		if(!ids.isEmpty()) {
			program.extra().set("ids", ids);
		}
	}
}
