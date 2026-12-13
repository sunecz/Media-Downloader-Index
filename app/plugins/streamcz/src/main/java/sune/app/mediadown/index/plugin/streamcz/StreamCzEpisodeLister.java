package sune.app.mediadown.index.plugin.streamcz;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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
import sune.app.mediadown.index.util.EpisodeNumbers;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Lists the videos of a show from the GraphQL API, newest first. Some shows are streams of clips, so
 * only the newest {@value #MAX_PAGES} pages are listed, which never counts as the whole show. Season
 * and number come only from the episodes' prefix, e.g. "S1:E3".
 */
final class StreamCzEpisodeLister implements EpisodeLister {

	static final int PAGE_SIZE = 50;
	static final int MAX_PAGES = 20;

	private static final String QUERY = """
		query LoadTag($id: ID, $first: Int, $after: String) {
			tagData: tag(id: $id) {
				allEpisodesConnection(mediaTypes: [video], first: $first, after: $after) {
					pageInfo { endCursor hasNextPage }
					edges { node {
						id name namePrefix urlName perex duration
						publishTime { timestamp }
						images { usage url }
					} }
				}
			}
		}
		""";

	private final Api api;

	StreamCzEpisodeLister(Function<URI, Request.Builder> requests) {
		this(api(requests), null);
	}

	private StreamCzEpisodeLister(Api api, Void unused) {
		this.api = Objects.requireNonNull(api);
	}

	/** Lists through the given calls instead of the network, for tests. */
	static StreamCzEpisodeLister of(Api api) {
		return new StreamCzEpisodeLister(api, null);
	}

	private static Api api(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (body) -> {
			Request request = requests.apply(StreamCzLister.URI_API)
				.header("Referer", StreamCzLister.URI_BASE.toString())
				.POST(body, "application/json");

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, StreamCzLister.URI_API);
				}

				return JSON.read(response.stream());
			}
		};
	}

	@FunctionalInterface
	interface Api {

		/** @return the whole response */
		JSONCollection request(String body) throws Exception;
	}

	static String body(String id, String after) {
		JSONCollection variables = JSONCollection.ofObject(
			"id", id, "first", PAGE_SIZE, "after", after == null ? "" : after
		);
		return JSONCollection.ofObject("query", QUERY, "variables", variables).toString(true);
	}

	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		String id = program.extra() != null ? program.extra().getString("ids.id") : null;

		if(id == null) {
			return new Listing(List.of(), false);
		}

		List<Episode> episodes = new ArrayList<>();
		String after = null;
		boolean more = true, reachedKnown = false;

		for(int page = 0; more; ++page) {
			if(page >= MAX_PAGES) {
				// Not the whole show, but the newest ones
				return new Listing(episodes, false);
			}

			JSONCollection response = api.request(body(id, after));
			JSONCollection connection = response.getCollection("data.tagData.allEpisodesConnection");

			if(connection == null) {
				throw new IOException("Invalid response for " + program.uri() + ": " + response);
			}

			JSONCollection edges = connection.getCollection("edges");
			boolean newOnes = false, any = false;

			if(edges != null) {
				for(JSONCollection edge : edges.collectionsIterable()) {
					Episode episode = episode(program.uri(), edge.getCollection("node"));

					if(episode != null) {
						any = true;
						newOnes |= !known.contains(episode.uri());
						episodes.add(episode);
					}
				}
			}

			after = connection.getString("pageInfo.endCursor");
			more = connection.getBoolean("pageInfo.hasNextPage") && after != null && any;
			reachedKnown = mode == Mode.INCREMENTAL && any && !newOnes;

			if(reachedKnown) {
				return new Listing(episodes, false);
			}
		}

		return new Listing(episodes, mode == Mode.FULL);
	}

	static Episode episode(URI program, JSONCollection node) {
		if(node == null) {
			return null;
		}

		String id = node.getString("id");
		String name = node.getString("name");
		String urlName = node.getString("urlName");

		if(id == null || name == null || name.isBlank() || urlName == null) {
			return null;
		}

		Episode episode = new Episode();
		episode.uri(Net.uri(Net.uriConcat(program.toString(), urlName)));
		episode.title(name.strip());

		int[] numbers = EpisodeNumbers.seasonAndNumber(node.getString("namePrefix"));

		if(numbers != null) {
			episode.season(numbers[0] > 0 ? numbers[0] : null);
			episode.number(numbers[1] > 0 ? numbers[1] : null);
		}

		String perex = node.getString("perex");
		episode.description(perex == null || perex.isBlank() ? null : perex.strip());

		JSONObject duration = node.getObject("duration");

		if(duration != null && duration.type() == JSONType.INTEGER && duration.longValue() > 0) {
			episode.duration(Duration.ofSeconds(duration.longValue()));
		}

		JSONObject timestamp = node.getObject("publishTime.timestamp");

		if(timestamp != null && timestamp.type() == JSONType.INTEGER) {
			episode.datePublished(Instant.ofEpochSecond(timestamp.longValue()).atOffset(ZoneOffset.UTC));
		}

		JSONCollection images = node.getCollection("images");

		if(images != null) {
			for(JSONCollection image : images.collectionsIterable()) {
				String url = image.getString("url");

				if(url != null && "poster".equals(image.getString("usage"))) {
					episode.image(Net.uri(Net.uriFix(url)));
					break;
				}
			}
		}

		episode.availability(EpisodeAvailability.FREE);
		episode.extra().set("ids", JSONCollection.ofObject("id", id));
		return episode;
	}
}
