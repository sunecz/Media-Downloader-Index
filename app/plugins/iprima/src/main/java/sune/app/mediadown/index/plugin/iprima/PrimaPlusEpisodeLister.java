package sune.app.mediadown.index.plugin.iprima;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Lists the episodes of a series from the website's JSON-RPC gateway, season by season, anonymously (only
 * the website's origin is required). The programs of the subdomains have no listing.
 */
final class PrimaPlusEpisodeLister implements EpisodeLister {

	static final URI URI_RPC = Net.uri("https://gateway-api.prod.iprima.cz/json-rpc/");
	static final String ORIGIN = "https://www.iprima.cz";

	static final String METHOD_SEASONS = "vdm.frontend.season.list.hbbtv";
	static final String METHOD_EPISODES = "vdm.frontend.episodes.list.hbbtv";

	private static final int LIMIT = 999;
	// The same request number keeps the body stable
	private static final String REQUEST_ID = "web-1";

	// The user levels from the least privileged
	private static final List<String> LEVELS = List.of("unregistered", "free", "light", "premium");

	private final Rpc rpc;

	PrimaPlusEpisodeLister(Function<URI, Request.Builder> requests) {
		this(rpc(requests), null);
	}

	private PrimaPlusEpisodeLister(Rpc rpc, Void unused) {
		this.rpc = Objects.requireNonNull(rpc);
	}

	/** Lists through the given calls instead of the network, for tests. */
	static PrimaPlusEpisodeLister of(Rpc rpc) {
		return new PrimaPlusEpisodeLister(rpc, null);
	}

	private static Rpc rpc(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (body) -> {
			Request request = requests.apply(URI_RPC)
				.header("Origin", ORIGIN)
				.header("Referer", ORIGIN + "/")
				.header("Accept", "application/json")
				.POST(body, "application/json");

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, URI_RPC);
				}

				return JSON.read(response.stream());
			}
		};
	}

	@FunctionalInterface
	interface Rpc {

		/** @return the whole response */
		JSONCollection call(String body) throws Exception;
	}

	static String body(String method, JSONCollection params) {
		return JSONCollection.ofObject(
			"id", REQUEST_ID, "jsonrpc", "2.0", "method", method, "params", params
		).toString(true);
	}

	private JSONCollection result(String method, JSONCollection params) throws Exception {
		JSONCollection response = rpc.call(body(method, params));
		JSONCollection error = response.getCollection("error");

		if(error != null) {
			throw new IllegalStateException("RPC " + method + " failed: " + error.getString("message"));
		}

		JSONCollection result = response.getCollection("result.data");

		if(result == null) {
			throw new IllegalStateException("RPC " + method + " has no data: " + response);
		}

		return result;
	}

	private static JSONCollection params(String id, boolean episodes) {
		JSONCollection pager = JSONCollection.ofObject("limit", LIMIT, "offset", 0);

		if(!episodes) {
			return JSONCollection.ofObject("id", id, "pager", pager);
		}

		return JSONCollection.ofObject(
			"id", id,
			"pager", pager,
			"ordering", JSONCollection.ofObject("field", "episodeNumber", "direction", "desc")
		);
	}

	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		String programId = program.extra() != null ? program.extra().getString("ids.id") : null;

		// Subdomain programs have no such identifier
		if(programId == null) {
			return new Listing(List.of(), false);
		}

		List<Episode> episodes = new ArrayList<>();
		JSONCollection seasons = result(METHOD_SEASONS, params(programId, false));

		for(JSONCollection season : seasons.collectionsIterable()) {
			String id = season.getString("id");

			if(id == null || season.getInt("episodeCount", 1) <= 0) {
				continue;
			}

			JSONCollection data = result(METHOD_EPISODES, params(id, true));
			JSONCollection items = data.getCollection("episodes");

			if(items == null) {
				continue;
			}

			for(JSONCollection item : items.collectionsIterable()) {
				Episode episode = episode(program, item, data.getInt("seasonNumber", 0));

				if(episode != null) {
					episodes.add(episode);
				}
			}
		}

		return new Listing(episodes, true);
	}

	static Episode episode(TVSeries program, JSONCollection item, int seasonNumber) {
		String title = item.getString("title");
		JSONCollection additionals = item.getCollection("additionals", JSONCollection.empty());
		URI uri = uri(program, item, additionals);

		if(uri == null || title == null || title.isBlank()) {
			return null;
		}

		Episode episode = new Episode();
		episode.uri(uri);
		episode.title(title.strip());
		episode.description(blankToNull(item.getString("perex")));

		String image = item.getString("images.16x9");

		if(image != null) {
			episode.image(Net.uri(image));
		}

		int season = additionals.getInt("seasonNumber", seasonNumber);
		int number = additionals.getInt("episodeNumber", 0);
		episode.season(season > 0 ? season : null);
		episode.number(number > 0 ? number : null);
		episode.datePublished(date(additionals.getString("premiereDateTime")));

		int length = additionals.getInt("videoLength", 0);
		episode.duration(length > 0 ? Duration.ofSeconds(length) : null);
		episode.availability(availability(item.getCollection("distributions")));

		JSONCollection ids = JSONCollection.empty();
		putString(ids, "id", item.getString("id"));
		putString(ids, "playId", item.getString("playId"));
		putString(ids, "drupalId", item.getString("drupalId"));
		episode.extra().set("ids", ids);
		return episode;
	}

	private static void putString(JSONCollection collection, String name, String value) {
		if(value != null) {
			collection.set(name, JSONObject.ofString(value));
		}
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

	private static URI uri(TVSeries program, JSONCollection item, JSONCollection additionals) {
		String url = additionals.getString("webUrl");

		if(url != null && !url.isBlank()) {
			return Net.uri(url);
		}

		String slug = item.getString("slug");

		if(slug == null || slug.isBlank()) {
			return null;
		}

		// The slug starts at the program's last path segment
		String base = program.uri().toString();
		return Net.uri(base.substring(0, base.lastIndexOf('/') + 1) + slug);
	}

	private static OffsetDateTime date(String text) {
		try {
			return text != null ? OffsetDateTime.parse(text) : null;
		} catch(DateTimeParseException ex) {
			return null;
		}
	}

	/**
	 * The lowest user level that plays the video in full: not registered is free, a free account
	 * needs a sign-in and the other levels a subscription. Nobody plays it: unavailable.
	 */
	static EpisodeAvailability availability(JSONCollection distributions) {
		if(distributions == null) {
			return null;
		}

		for(String level : LEVELS) {
			for(JSONCollection distribution : distributions.collectionsIterable()) {
				if(!level.equals(distribution.getString("userLevel"))) {
					continue;
				}

				JSONNode error = distribution.get("error", null);
				boolean failed = error != null && !(error instanceof JSONObject object && object.type() == JSONType.NULL);
				boolean playable = !failed
					&& !distribution.getBoolean("showLock")
					&& "video".equals(distribution.getString("autoplay"));

				if(playable) {
					return switch(level) {
						case "unregistered" -> EpisodeAvailability.FREE;
						case "free"         -> EpisodeAvailability.ACCOUNT;
						default             -> EpisodeAvailability.PAID;
					};
				}
			}
		}

		return EpisodeAvailability.UNAVAILABLE;
	}
}
