package sune.app.mediadown.index.plugin.stvr;

import java.io.IOException;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Lists the episodes of a show from the JSON the archive page loads them from, newest first. The
 * season, number and duration are not given.
 */
final class StvrEpisodeLister implements EpisodeLister {

	static final int PAGE_SIZE = 500;

	private static final String URL_ARCHIVE = "https://" + StvrWebsite.HOST + "/televizia/archiv/";
	private static final String URL_LIST = "https://" + StvrWebsite.HOST + "/json/tv/archiv?e=1&archive=1&o=desc";

	private static final ZoneId ZONE = ZoneId.of("Europe/Bratislava");
	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private final Api api;

	StvrEpisodeLister(Function<URI, Request.Builder> requests) {
		this(api(requests), null);
	}

	private StvrEpisodeLister(Api api, Void unused) {
		this.api = Objects.requireNonNull(api);
	}

	/** Lists through the given calls instead of the network, for tests. */
	static StvrEpisodeLister of(Api api) {
		return new StvrEpisodeLister(api, null);
	}

	private static Api api(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (uri) -> {
			Request request = requests.apply(uri).header("Accept", "application/json").GET();

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, uri);
				}

				return JSON.read(response.stream());
			}
		};
	}

	@FunctionalInterface
	interface Api {

		/** @return the whole response */
		JSONCollection request(URI uri) throws Exception;
	}

	static URI uri(String series, int page) {
		return Net.uri(URL_LIST + "&s=" + series + "&p=" + page + "&l=" + PAGE_SIZE);
	}

	@Override
	public boolean newestFirst() {
		return true;
	}

	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		String series = program.extra() != null ? program.extra().getString("ids.id") : null;

		if(series == null) {
			return new Page(List.of(), null, true);
		}

		int page = position != null ? Math.max(position.getInt("page", 1), 1) : 1;
		JSONCollection response = api.request(uri(series, page));
		JSONCollection items = response.getCollection("program");

		if(items == null) {
			throw new IOException("Invalid response for " + program.uri() + ": " + response);
		}

		List<Episode> episodes = new ArrayList<>();

		for(JSONCollection item : items.collectionsIterable()) {
			Episode episode = episode(series, item);

			if(episode != null) {
				episodes.add(episode);
			}
		}

		long total = number(response.get("paging.results"));
		boolean more = !items.isEmpty() && (long) page * PAGE_SIZE < total;
		return new Page(episodes, more ? JSONCollection.ofObject("page", page + 1) : null);
	}

	static Episode episode(String series, JSONCollection item) {
		long id = number(item.get("ID"));
		String name = text(item.get("name"));
		String subtitle = text(item.get("subtitle"));
		String title = subtitle != null ? subtitle : name;

		if(id <= 0 || title == null) {
			return null;
		}

		Episode episode = new Episode();
		episode.uri(Net.uri(URL_ARCHIVE + series + "/" + id));
		episode.title(title);
		episode.description(text(item.get("description")));
		episode.datePublished(date(text(item.get("air"))));
		episode.availability(EpisodeAvailability.FREE);

		String image = text(item.get("image"));

		if(image != null) {
			episode.image(Net.uri(image));
		}

		episode.extra().set("ids", JSONCollection.ofObject("id", Long.toString(id)));

		OffsetDateTime license = date(text(item.get("license")));

		if(license != null) {
			episode.extra().set("licensedUntil", license.toString());
		}

		String premiere = text(item.get("status_premiere"));

		if(premiere != null) {
			episode.extra().set("premiere", "Y".equals(premiere));
		}

		return episode;
	}

	// The values are strings or numbers, depending on the field
	private static String text(JSONNode node) {
		if(node instanceof JSONObject object) {
			String text = switch(object.type()) {
				case STRING  -> object.stringValue();
				case INTEGER -> Long.toString(object.longValue());
				default      -> null;
			};

			return text == null || text.isBlank() ? null : text.strip();
		}

		return null;
	}

	private static long number(JSONNode node) {
		if(node instanceof JSONObject object && object.type() == JSONType.INTEGER) {
			return object.longValue();
		}

		String text = text(node);

		try {
			return text != null ? Long.parseLong(text) : 0L;
		} catch(NumberFormatException ex) {
			return 0L;
		}
	}

	// The times are local
	private static OffsetDateTime date(String text) {
		try {
			return text != null ? LocalDateTime.parse(text, DATE_TIME).atZone(ZONE).toOffsetDateTime() : null;
		} catch(DateTimeParseException ex) {
			return null;
		}
	}
}
