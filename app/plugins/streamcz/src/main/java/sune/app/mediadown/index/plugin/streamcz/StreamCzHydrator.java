package sune.app.mediadown.index.plugin.streamcz;

import java.net.URI;
import java.util.List;
import java.util.Objects;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.tracking.Payload;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;
import sune.app.mediadown.index.util.LinkedDataHydrator;

/**
 * Hydrates Stream.cz programs from the state of their pages, which have no linked data. The source data
 * are {@code {"show": {...}}}, the state's {@code fetchable.tag.show.data} reduced to what is mapped,
 * with the {@code categories} the listing found the show in.
 */
final class StreamCzHydrator implements LinkedDataHydrator {

	static final String FORMAT = "streamcz/1";

	private static final String KEY_SHOW = "show";
	private static final String PATH_SHOW = "fetchable.tag.show.data";

	// The preferred image usage
	private static final String IMAGE_USAGE = "square";

	private static final List<String> EXTRA_KEYS = List.of("ids", "categories", "service");

	private final Normalizer normalizer;

	StreamCzHydrator(Normalizer normalizer) {
		this.normalizer = Objects.requireNonNull(normalizer);
	}

	private static Document page(URI uri) throws Exception {
		try(Response.OfStream response = Web.requestStream(Requests.of(uri).GET())) {
			int code = response.statusCode();

			if(code < 200 || code >= 300) {
				throw new HttpStatusException(code, uri);
			}

			return HTML.from(response);
		}
	}

	private static void put(JSONCollection target, String name, String value) {
		if(value != null && !value.isBlank()) {
			target.set(name, value);
		}
	}

	/** The show of the page reduced to what is mapped, must be accepted by {@link #map}. */
	SourceData source(Program program, Document page) throws MissingLinkedDataException {
		return source(program, page, Payload.EMPTY);
	}

	/** Adds the payload's categories to the show. */
	SourceData source(Program program, Document page, Payload payload) throws MissingLinkedDataException {
		JSONCollection state = StreamCzState.of(page);
		JSONCollection show = state != null ? state.getCollection(PATH_SHOW) : null;

		// Collections and the like have no show
		if(show == null) {
			throw new MissingLinkedDataException(program.uri(), KEY_SHOW);
		}

		JSONCollection data = JSONCollection.empty();

		for(String key : List.of("id", "dotId", "name", "urlName", "perex")) {
			put(data, key, show.getString(key));
		}

		JSONCollection images = JSONCollection.emptyArray();
		JSONCollection source = show.getCollection("images");

		if(source != null) {
			int index = 0;

			for(JSONCollection image : source.collectionsIterable()) {
				String url = image.getString("url");

				if(url != null && !url.isBlank()) {
					JSONCollection reduced = JSONCollection.empty();
					put(reduced, "usage", image.getString("usage"));
					put(reduced, "url", url);
					images.set(index++, reduced);
				}
			}
		}

		if(!images.isEmpty()) {
			data.set("images", images);
		}

		JSONCollection service = show.getCollection("originServiceTag");

		if(service != null) {
			JSONCollection reduced = JSONCollection.empty();
			put(reduced, "name", service.getString("name"));
			put(reduced, "urlName", service.getString("urlName"));

			if(!reduced.isEmpty()) {
				data.set("service", reduced);
			}
		}

		JSONCollection categories = categories(payload);

		if(!categories.isEmpty()) {
			data.set("categories", categories);
		}

		JSONObject episodes = show.getObject("allEpisodesConnection.totalCount");

		if(episodes != null && episodes.type() == JSONType.INTEGER) {
			data.set("episodeCount", episodes.intValue());
		}

		JSONCollection root = JSONCollection.empty();
		root.set(KEY_SHOW, data);
		return new SourceData(FORMAT, root.toString(true));
	}

	private static JSONCollection categories(Payload payload) {
		JSONCollection categories = JSONCollection.emptyArray();
		JSONCollection listed = payload.data() != null ? payload.data().getCollection("categories") : null;

		if(listed != null) {
			int index = 0;

			for(JSONNode node : listed) {
				if(node instanceof JSONObject object && object.type() == JSONType.STRING) {
					categories.set(index++, object.stringValue());
				}
			}
		}

		return categories;
	}

	private static URI image(JSONCollection show) {
		JSONCollection images = show.getCollection("images");

		if(images == null) {
			return null;
		}

		String first = null;

		for(JSONCollection image : images.collectionsIterable()) {
			String url = image.getString("url");

			if(IMAGE_USAGE.equals(image.getString("usage"))) {
				first = url;
				break;
			}

			if(first == null) {
				first = url;
			}
		}

		// The state has protocol-relative URLs
		return first == null ? null : Net.uri(first.startsWith("//") ? "https:" + first : first);
	}

	void map(Program program, JSONCollection data) {
		JSONCollection show = data.getCollection(KEY_SHOW);

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		program.availability(null);

		if(show == null) {
			return;
		}

		String name = show.getString("name");
		String perex = show.getString("perex");
		program.title(name == null ? null : normalizer.normalizeText(name));
		program.description(perex == null || perex.isBlank() ? null : normalizer.normalizeText(perex));
		program.image(image(show));

		JSONCollection ids = JSONCollection.empty();
		put(ids, "id", show.getString("id"));
		put(ids, "dotId", show.getString("dotId"));
		put(ids, "urlName", show.getString("urlName"));

		if(!ids.isEmpty()) {
			program.extra().set("ids", ids);
		}

		JSONCollection categories = show.getCollection("categories");

		if(categories != null && !categories.isEmpty()) {
			program.extra().set("categories", categories);
		}

		JSONCollection service = show.getCollection("service");

		if(service != null && !service.isEmpty()) {
			program.extra().set("service", service);
		}

		JSONObject episodes = show.getObject("episodeCount");

		if(episodes != null && episodes.type() == JSONType.INTEGER) {
			if(program instanceof TVSeries series) {
				series.numberOfEpisodes(episodes.intValue());
			}

			if(episodes.intValue() > 0) {
				program.availability(ProgramAvailability.VOD);
			}
		}
	}

	@Override
	public <T> T hydrate(T object) throws Exception {
		return hydrate(object, Payload.EMPTY);
	}

	@Override
	public <T> T hydrate(T object, Payload payload) throws Exception {
		if(object instanceof Program program) {
			SourceData data = source(program, page(program.uri()), payload);
			program.sourceData(data);
			// Map the stored data, so that re-mapping the source data later gives the same result
			map(program, JSON.read(data.json()));
		}

		return object;
	}
}
