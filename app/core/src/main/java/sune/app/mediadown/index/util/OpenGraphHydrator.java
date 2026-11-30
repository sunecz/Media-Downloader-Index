package sune.app.mediadown.index.util;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.tracking.Payload;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * Hydrates programs from the OpenGraph tags of their pages, for websites without linked data. The tags
 * are stored as the source data, {@code {"og": {"title", "description", "image", "type", "url"}}}
 * and a subclass may add keys, then mapped to the fields without network access.
 */
public class OpenGraphHydrator implements LinkedDataHydrator {

	public static final String FORMAT = "opengraph/1";

	protected static final String KEY_OG = "og";
	/** A title for pages without {@code og:title}, added by a subclass to the source data. */
	protected static final String KEY_TITLE = "title";

	private static final List<String> OG_PROPERTIES = List.of("title", "description", "image", "type", "url");

	protected static final List<String> EXTRA_KEYS = List.of("ids", "ogType");

	protected final Normalizer normalizer;
	private final Pattern titleSuffix;
	private final Pattern idPattern;

	/**
	 * @param titleSuffix removed from the end of the title, e.g. {@code \s*\|\s*TV Nova$}, may be null
	 * @param idPattern   matched against the URI's path, its first group is the program's id, may be null
	 */
	protected OpenGraphHydrator(Normalizer normalizer, Pattern titleSuffix, Pattern idPattern) {
		this.normalizer = Objects.requireNonNull(normalizer);
		this.titleSuffix = titleSuffix;
		this.idPattern = idPattern;
	}

	private static Document page(Request request) throws Exception {
		try(Response.OfStream response = Web.requestStream(request)) {
			int code = response.statusCode();

			if(code < 200 || code >= 300) {
				throw new HttpStatusException(code, request.uri());
			}

			return HTML.from(response);
		}
	}

	private static String meta(Document page, String property) {
		Element element = page.selectFirst("meta[property=og:" + property + "]");
		String content = element != null ? element.attr("content").strip() : "";
		return content.isEmpty() ? null : content;
	}

	protected Request createRequest(URI uri) {
		return Request.of(uri).GET();
	}

	/** Whether the description is the website's generic text. */
	protected boolean isBoilerplate(String description) {
		return false;
	}

	/** Adds keys to the source data, e.g. a value of the page that is not an OpenGraph tag. */
	protected void sourceExtra(Document page, JSONCollection data) {
	}

	/** The cleaned-up tags of the page, must be accepted by {@link #map}. */
	protected SourceData source(Program program, Document page) throws MissingLinkedDataException {
		JSONCollection og = JSONCollection.empty();

		for(String property : OG_PROPERTIES) {
			String value = meta(page, property);

			if(value != null) {
				og.set(property, value);
			}
		}

		JSONCollection data = JSONCollection.empty();
		data.set(KEY_OG, og);
		sourceExtra(page, data);

		if(og.getString("title") == null && data.getString(KEY_TITLE) == null) {
			throw new MissingLinkedDataException(program.uri(), "og:title");
		}

		return new SourceData(FORMAT, data.toString(true));
	}

	/** Stores the program's source data from its page and returns them. */
	protected JSONCollection fetch(Program program) throws Exception {
		return fetch(program, Payload.EMPTY);
	}

	/** Fetches the page with the payload applied to the request. */
	protected JSONCollection fetch(Program program, Payload payload) throws Exception {
		Request request = createRequest(program.uri());

		if(request == null) {
			throw new IllegalArgumentException("Invalid request");
		}

		request = payload.apply(request);
		SourceData data = source(program, page(request));
		program.sourceData(data);
		// Map the stored data, so that re-mapping the source data later gives the same result
		return JSON.read(data.json());
	}

	private String title(JSONCollection data) {
		String title = data.getString("og.title");

		if(title != null && titleSuffix != null) {
			title = titleSuffix.matcher(title).replaceFirst("");
		}

		if(title == null || title.isBlank()) {
			title = data.getString(KEY_TITLE);
		}

		return title == null ? null : normalizer.normalizeText(title);
	}

	/** @return the program's slug, by default the last segment of the URI's path, may be null */
	protected String slug(URI uri) {
		String slug = null;

		for(String segment : (uri.getPath() == null ? "" : uri.getPath()).split("/")) {
			if(!segment.isBlank()) {
				slug = segment;
			}
		}

		return slug;
	}

	private JSONCollection ids(URI uri) {
		JSONCollection ids = JSONCollection.empty();

		if(idPattern != null) {
			Matcher matcher = idPattern.matcher(uri.getPath() == null ? "" : uri.getPath());

			if(matcher.find()) {
				ids.set("id", matcher.group(1));
			}
		}

		String slug = slug(uri);

		if(slug != null && !slug.isBlank()) {
			ids.set("slug", slug);
		}

		return ids;
	}

	public void map(Program program, JSONCollection data) {
		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		program.availability(null);
		program.title(title(data));

		String description = data.getString("og.description");
		program.description(
			description == null || description.isBlank() || isBoilerplate(description)
				? null
				: normalizer.normalizeText(description)
		);

		String image = data.getString("og.image");
		program.image(image == null ? null : Net.uri(image));

		JSONCollection ids = ids(program.uri());

		if(!ids.isEmpty()) {
			program.extra().set("ids", ids);
		}

		String type = data.getString("og.type");

		if(type != null) {
			program.extra().set("ogType", type);
		}
	}

	@Override
	public <T> T hydrate(T object) throws Exception {
		return hydrate(object, Payload.EMPTY);
	}

	@Override
	public <T> T hydrate(T object, Payload payload) throws Exception {
		if(object instanceof Program program) {
			map(program, fetch(program, payload));
		}

		return object;
	}
}
