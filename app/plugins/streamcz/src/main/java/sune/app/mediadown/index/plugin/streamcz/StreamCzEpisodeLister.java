package sune.app.mediadown.index.plugin.streamcz;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.util.EpisodeNumbers;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Lists the videos of a show from the GraphQL API, newest first. Season and number come only from
 * the episodes' prefix, e.g. "S1:E3".
 */
final class StreamCzEpisodeLister implements EpisodeLister {

	// The API silently lowers a higher number
	static final int PAGE_SIZE = 100;

	private static final String QUERY_SEASONS = """
		query LoadSeasons($id: ID) {
			tagData: tag(id: $id) {
				directTagsConnection(first: 50, categories: [season], mediaTypes: [video]) {
					edges { node { id name } }
				}
			}
		}
		""";

	private static final Pattern EPISODES = Pattern.compile("(?iuU)^epizody$");
	private static final Pattern SEASON = Pattern.compile("(?iuU)^.*\\b(?:série|řada)$");

	private static final String QUERY = """
		query LoadTag($id: ID, $first: Int, $after: String) {
			tagData: tag(id: $id) {
				allEpisodesConnection(mediaTypes: [video], first: $first, after: $after) {
					pageInfo { endCursor hasNextPage }
					edges { node {
						id dotId name namePrefix urlName perex duration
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

	static String seasonsBody(String id) {
		return JSONCollection.ofObject(
			"query", QUERY_SEASONS, "variables", JSONCollection.ofObject("id", id)
		).toString(true);
	}

	static String body(String id, String after) {
		JSONCollection variables = JSONCollection.ofObject(
			"id", id, "first", PAGE_SIZE, "after", after == null ? "" : after
		);
		return JSONCollection.ofObject("query", QUERY, "variables", variables).toString(true);
	}

	@Override
	public boolean newestFirst() {
		return true;
	}
	
	/**
	 * The tags to list the episodes from: "Epizody" or, without it, the seasons, which leaves out the
	 * bonuses and the like. Without either, e.g. a feed of clips, the show itself, which may have tens
	 * of thousands of videos.
	 * @return the tags as {@code {id, name}}
	 */
	private JSONCollection sources(String id) throws Exception {
		JSONCollection response = api.request(seasonsBody(id));
		JSONCollection edges = response.getCollection("data.tagData.directTagsConnection.edges");
		List<JSONCollection> episodes = new ArrayList<>();
		List<JSONCollection> seasons = new ArrayList<>();
		
		if(edges != null) {
			for(JSONCollection edge : edges.collectionsIterable()) {
				String tag = edge.getString("node.id");
				String name = edge.getString("node.name");
				
				if(tag == null || name == null) {
					continue;
				}
				
				JSONCollection source = JSONCollection.ofObject("id", tag, "name", name.strip());

				if(EPISODES.matcher(name.strip()).matches()) {
					episodes.add(source);
				} else if(SEASON.matcher(name.strip()).matches()) {
					seasons.add(source);
				}
			}
		}
		
		JSONCollection sources = JSONCollection.emptyArray();

		if(episodes.isEmpty() && seasons.isEmpty()) {
			sources.add(JSONCollection.ofObject("id", id));
		} else {
			(!episodes.isEmpty() ? episodes : seasons).forEach(sources::add);
		}

		return sources;
	}
	
	private static JSONCollection position(JSONCollection sources, int index, String after) {
		JSONCollection position = JSONCollection.empty();
		position.set("sources", sources);
		position.set("index", index);
		
		if(after != null) {
			position.set("after", after);
		}
		
		return position;
	}
	
	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		String id = program.extra() != null ? program.extra().getString("ids.id") : null;
		
		if(id == null) {
			return new Page(List.of(), null, true);
		}
		
		JSONCollection sources = position != null ? position.getCollection("sources") : sources(id);
		int index = position != null ? position.getInt("index") : 0;
		String after = position != null ? position.getString("after") : null;
		JSONCollection source = sources.getCollection(index);
		JSONCollection response = api.request(body(source.getString("id"), after));
		JSONCollection connection = response.getCollection("data.tagData.allEpisodesConnection");
		
		if(connection == null) {
			throw new IOException("Invalid response for " + program.uri() + ": " + response);
		}
		
		JSONCollection edges = connection.getCollection("edges");
		List<Episode> episodes = new ArrayList<>();
		
		if(edges != null) {
			for(JSONCollection edge : edges.collectionsIterable()) {
				Episode episode = episode(program.uri(), edge.getCollection("node"), source.getString("name"));
				
				if(episode != null) {
					episodes.add(episode);
				}
			}
		}
		
		String cursor = connection.getString("pageInfo.endCursor");
		boolean more = connection.getBoolean("pageInfo.hasNextPage") && cursor != null && !episodes.isEmpty();
		JSONCollection following = index + 1 < sources.length() ? position(sources, index + 1, null) : null;
		
		return new Page(episodes, more ? position(sources, index, cursor) : following, following);
	}
	
	static Episode episode(URI program, JSONCollection node) {
		return episode(program, node, null);
	}

	/** @param group the name of the tag the episode is listed in, {@code null} if the show itself */
	static Episode episode(URI program, JSONCollection node, String group) {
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
		JSONCollection ids = JSONCollection.ofObject("id", id);

		if(node.getString("dotId") != null) {
			ids.set("dotId", node.getString("dotId"));
		}

		episode.extra().set("ids", ids);

		if(group != null) {
			episode.extra().set("group", group);
		}

		return episode;
	}
}
