package sune.app.mediadown.index.plugin.oneplay;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import sune.app.mediadown.index.Shared;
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
import sune.app.mediadown.index.util.EpisodeNumbers;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Lists the episodes of a show from the website's CMS API, anonymously. The show's page holds the
 * carousel of its episodes, paged newest first. The server caps a page at 12 tiles and does not tell
 * whether more follow, so paging ends on the first empty page.
 * <p>
 * The request body is deterministic: the identifiers in it are fixed and the request's one derives
 * from the call.
 */
final class OneplayEpisodeLister implements EpisodeLister {

	static final String URL_API = "https://http.cms.jyxo.cz/api/v1.15/";
	static final String ORIGIN = "https://www.oneplay.cz";
	static final String APP_VERSION = "R15.21";

	static final String PATH_CONTENT = "page.content.display";
	static final String PATH_CAROUSEL = "carousel.display";

	static final int PAGE_SIZE = 12;
	// More than the longest show has, a lower number fails the listing instead of truncating it
	static final int MAX_PAGES = 500;

	private static final String CLIENT_ID = "6b2c3f0e-4d1a-4e57-9a3c-1f0d2b7c8e41";
	private static final String SESSION_ID = "c4a9d8b2-7e35-4f16-8d0b-52a1e9f3c670";
	private static final String SERVER_ID = "0e7f5a31-9c28-4b64-a1d3-8b4c6d2e9f05";

	private static final String TYPE_EPISODE = "episode";

	private final Api api;

	OneplayEpisodeLister(Function<URI, Request.Builder> requests) {
		this(api(requests), null);
	}

	private OneplayEpisodeLister(Api api, Void unused) {
		this.api = Objects.requireNonNull(api);
	}

	/** Lists through the given calls instead of the network, for tests. */
	static OneplayEpisodeLister of(Api api) {
		return new OneplayEpisodeLister(api, null);
	}

	@FunctionalInterface
	interface Api {

		/** @return the response's data */
		JSONCollection request(String path, JSONCollection payload) throws Exception;
	}

	private static Api api(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (path, payload) -> {
			URI uri = Net.uri(URL_API + path);
			Request request = requests.apply(uri)
				.header("Origin", ORIGIN)
				.header("Referer", ORIGIN + "/")
				.POST(body(path, payload), "application/json");

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code != 200) {
					throw new HttpStatusException(code, uri);
				}

				JSONCollection json = JSON.read(response.stream());

				if(!"Ok".equals(json.getString("result.status"))) {
					throw new IllegalStateException("Oneplay " + path + " failed: " + json.getString("result.status"));
				}

				JSONCollection data = json.getCollection("data");

				if(data == null) {
					throw new IllegalStateException("Oneplay " + path + " has no data");
				}

				return data;
			}
		};
	}

	static String body(String path, JSONCollection payload) {
		String content = payload.toString(true);
		String requestId = UUID.nameUUIDFromBytes((path + '\n' + content).getBytes(Shared.CHARSET)).toString();

		return JSONCollection.ofObject(
			"deviceInfo", JSONCollection.ofObject(
				"deviceType", "web",
				"appVersion", APP_VERSION,
				"deviceManufacturer", "Unknown",
				"deviceOs", "Windows"
			),
			"capabilities", JSONCollection.ofObject("async", "websockets"),
			"context", JSONCollection.ofObject(
				"clientId", CLIENT_ID,
				"sessionId", SESSION_ID,
				"serverId", SERVER_ID,
				"requestId", requestId
			),
			"payload", payload
		).toString(true);
	}

	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		String contentId = program.extra() != null ? program.extra().getString("ids.contentId") : null;

		if(contentId == null) {
			return new Listing(List.of(), false);
		}

		JSONCollection page = api.request(PATH_CONTENT, JSONCollection.ofObject("contentId", contentId));
		JSONCollection carousel = carousel(page.getCollection("layout.blocks"));

		if(carousel == null) {
			return new Listing(List.of(), false);
		}

		Map<URI, Episode> episodes = new LinkedHashMap<>();
		JSONCollection tiles = carousel.getCollection("tiles");
		boolean more = collect(tiles, episodes, mode, known);
		String carouselId = carousel.getString("id");

		// The page shows only the first tiles
		for(int index = 1; more && tiles != null && carouselId != null; ++index) {
			if(index > MAX_PAGES) {
				throw new IllegalStateException("Too many pages of " + program.uri());
			}

			JSONCollection paging = JSONCollection.ofObject("count", PAGE_SIZE, "position", index * PAGE_SIZE + 1);
			JSONCollection data = api.request(
				PATH_CAROUSEL, JSONCollection.ofObject("carouselId", carouselId, "paging", paging)
			);

			tiles = data.getCollection("carousel.tiles");

			if(tiles == null || tiles.length() == 0) {
				break;
			}

			more = collect(tiles, episodes, mode, known);
		}

		return new Listing(List.copyOf(episodes.values()), mode == Mode.FULL);
	}

	// The first carousel of the episodes, the others list similar shows
	static JSONCollection carousel(JSONCollection blocks) {
		if(blocks == null) {
			return null;
		}

		List<JSONCollection> nested = new ArrayList<>();

		for(JSONCollection block : blocks.collectionsIterable()) {
			JSONCollection carousels = block.getCollection("carousels");

			if(carousels != null) {
				for(JSONCollection carousel : carousels.collectionsIterable()) {
					if(isEpisodes(carousel)) {
						return carousel;
					}
				}
			}

			JSONCollection inner = block.getCollection("layout.blocks");

			if(inner != null) {
				nested.add(inner);
			}
		}

		for(JSONCollection inner : nested) {
			JSONCollection carousel = carousel(inner);

			if(carousel != null) {
				return carousel;
			}
		}

		return null;
	}

	private static boolean isEpisodes(JSONCollection carousel) {
		JSONCollection tiles = carousel.getCollection("tiles");

		if(tiles == null) {
			return false;
		}

		for(JSONCollection tile : tiles.collectionsIterable()) {
			if(TYPE_EPISODE.equals(tile.getString("tracking.type"))) {
				return true;
			}
		}

		return false;
	}

	// Returns whether to continue to the older ones
	private static boolean collect(JSONCollection tiles, Map<URI, Episode> episodes, Mode mode, Set<URI> known) {
		boolean newOnes = false, any = false;

		if(tiles != null) {
			for(JSONCollection tile : tiles.collectionsIterable()) {
				Episode episode = episode(tile);

				if(episode == null) {
					continue;
				}

				any = true;
				newOnes |= !known.contains(episode.uri());
				episodes.putIfAbsent(episode.uri(), episode);
			}
		}

		return mode == Mode.FULL || newOnes || !any;
	}

	static Episode episode(JSONCollection tile) {
		JSONCollection tracking = tile.getCollection("tracking");
		String url = tile.getString("action.route.url");
		String title = tile.getString("title");

		// Not broadcasted yet: no page to point to
		if(tracking == null || !TYPE_EPISODE.equals(tracking.getString("type")) || url == null || title == null) {
			return null;
		}

		Episode episode = new Episode();
		episode.uri(Net.uri(url));
		episode.title(title.strip());
		episode.season(EpisodeNumbers.season(tracking.getString("season")));
		episode.number(number(tracking.getString("episodeNumber"), title));
		episode.availability(availability(tracking));

		String image = tile.getString("image.image");

		if(image != null) {
			episode.image(Net.uri(image.replace("{WIDTH}", "640").replace("{HEIGHT}", "360")));
		}

		String id = tracking.getString("cleanId");

		if(id != null) {
			episode.extra().set("ids", JSONCollection.ofObject("id", id, "contentId", tracking.getString("id")));
		}

		return episode;
	}

	private static Integer number(String value, String title) {
		if(value != null && value.matches("\\d{1,5}")) {
			int number = Integer.parseInt(value);
			return number > 0 ? number : null;
		}

		return EpisodeNumbers.number(title);
	}

	// A premium episode needs a subscription, any other plays for everyone
	static EpisodeAvailability availability(JSONCollection tracking) {
		JSONObject premium = tracking.getObject("isPremium");

		if(premium == null || premium.type() != JSONType.BOOLEAN) {
			return null;
		}

		return premium.booleanValue() ? EpisodeAvailability.PAID : EpisodeAvailability.FREE;
	}
}
