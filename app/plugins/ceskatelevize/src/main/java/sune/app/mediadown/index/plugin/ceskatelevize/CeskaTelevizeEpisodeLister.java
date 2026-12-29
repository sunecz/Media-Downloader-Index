package sune.app.mediadown.index.plugin.ceskatelevize;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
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
 * Lists all the episodes of a series from the GraphQL API, page by page, newest first, the unplayable
 * ones too. The show's list is paged by a cursor, episodesPreviewFind ends at 10,000 episodes. An episode
 * names its season, e.g. "II. řada", and its number in it in the title, e.g. "3/26 Svatba".
 */
final class CeskaTelevizeEpisodeLister implements EpisodeLister {

	static final URI URI_API = Net.uri("https://api.ceskatelevize.cz/graphql/");
	static final String REFERER = "https://www.ceskatelevize.cz/";

	// Requests with a much higher limit fail
	static final int PAGE_SIZE = 100;

	private static final String QUERY = """
		query GetEpisodes($id: String!, $limit: PaginationAmount!, $after: String) {
			show(id: $id) {
				episodes(limit: $limit, orderBy: newest, after: $after) {
					nextCursor
					items {
						id playable title description duration
						season { title }
						date { datetime }
						images { card(width: 480, height: 270) }
					}
				}
			}
		}
		""";

	private static final Pattern NUMBER_IN_TITLE = Pattern.compile("^(?:Epizoda[\\s\\u00a0]+)?(\\d{1,5})/(\\d{1,5})(?:[\\s\\u00a0]+(.+))?$");

	private final Api api;

	CeskaTelevizeEpisodeLister(Function<URI, Request.Builder> requests) {
		this(api(requests), null);
	}

	private CeskaTelevizeEpisodeLister(Api api, Void unused) {
		this.api = Objects.requireNonNull(api);
	}

	/** Lists through the given calls instead of the network, for tests. */
	static CeskaTelevizeEpisodeLister of(Api api) {
		return new CeskaTelevizeEpisodeLister(api, null);
	}

	@FunctionalInterface
	interface Api {

		/** @return the whole response */
		JSONCollection request(String body) throws Exception;
	}

	private static Api api(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (body) -> {
			Request request = requests.apply(URI_API)
				.header("Referer", REFERER)
				.POST(body, "application/json");

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code != 200) {
					throw new HttpStatusException(code, URI_API);
				}

				return JSON.read(response.stream());
			}
		};
	}

	/** @param after the cursor of the previous page, {@code null} for the first one */
	static String body(String sidp, String after) {
		JSONCollection variables = JSONCollection.ofObject("id", sidp, "limit", PAGE_SIZE);

		if(after != null) {
			variables.set("after", after);
		}

		return JSONCollection.ofObject(
			"operationName", "GetEpisodes", "query", QUERY, "variables", variables
		).toString(true);
	}

	@Override
	public boolean newestFirst() {
		return true;
	}

	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		String sidp = program.extra() != null ? program.extra().getString("ids.sidp") : null;
		
		if(sidp == null) {
			return new Page(List.of(), null, true);
		}
		
		String base = program.uri().toString();
		base = base.endsWith("/") ? base : base + "/";
		String after = position != null ? position.getString("after") : null;
		JSONCollection response = api.request(body(sidp, after));
		JSONCollection result = response.getCollection("data.show.episodes");
		
		if(result == null) {
			throw new IllegalStateException("Invalid response for " + program.uri() + ": " + response);
		}
		
		JSONCollection items = result.getCollection("items");
		List<Episode> episodes = new ArrayList<>();
		
		if(items != null) {
			for(JSONCollection item : items.collectionsIterable()) {
				Episode episode = episode(base, item);
				
				if(episode != null) {
					episodes.add(episode);
				}
			}
		}
		
		String cursor = result.getString("nextCursor");
		JSONCollection next = null;
		
		if(cursor != null && items != null && items.length() > 0) {
			next = JSONCollection.ofObject("after", cursor);
		}
		
		return new Page(episodes, next);
	}
	
	static Episode episode(String base, JSONCollection item) {
		String id = item.getString("id");
		String title = item.getString("title");

		if(id == null || title == null) {
			return null;
		}

		Episode episode = new Episode();
		episode.uri(Net.uri(base + id + "/"));
		title = text(title);

		Matcher matcher = NUMBER_IN_TITLE.matcher(title);

		if(matcher.matches()) {
			int number = Integer.parseInt(matcher.group(1));
			episode.number(number > 0 ? number : null);
			title = matcher.group(3) != null ? matcher.group(3) : title;
			int total = Integer.parseInt(matcher.group(2));

			if(total > 0) {
				episode.extra().set("seasonEpisodes", total);
			}
		}

		episode.title(title);
		episode.season(season(item.getString("season.title")));

		String group = item.getString("season.title");

		if(group != null && !text(group).isEmpty()) {
			episode.extra().set("group", text(group));
		}

		String description = item.getString("description");
		episode.description(description == null || description.isBlank() ? null : text(description));

		String image = item.getString("images.card");

		if(image != null) {
			episode.image(Net.uri(image));
		}

		JSONObject duration = item.getObject("duration");

		if(duration != null && duration.type() == JSONType.INTEGER && duration.longValue() > 0) {
			episode.duration(Duration.ofSeconds(duration.longValue()));
		}

		String date = item.getString("date.datetime");

		if(date != null) {
			try {
				episode.datePublished(OffsetDateTime.parse(date));
			} catch(DateTimeParseException ex) {
				// Optional
			}
		}

		episode.availability(item.getBoolean("playable") ? EpisodeAvailability.FREE : EpisodeAvailability.UNAVAILABLE);
		episode.extra().set("ids", JSONCollection.ofObject("id", id));
		return episode;
	}

	// The texts use non-breaking spaces
	private static String text(String value) {
		return value.replace('\u00a0', ' ').strip();
	}
	
	static Integer season(String title) {
		return EpisodeNumbers.season(title != null ? title.replace('\u00a0', ' ') : null);
	}
}
