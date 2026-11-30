package sune.app.mediadown.index.plugin.streamcz;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.listing.Lister;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.Payload;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Lists the shows of all the categories in the page's state, from the GraphQL API page by page. A show
 * is in more categories, which are its payload, and its version is its newest episode's
 * publication. The API also lists collections, which are not programs.
 */
final class StreamCzLister implements Lister {

	static final URI URI_API = Net.uri("https://api.stream.cz/graphql");
	static final URI URI_BASE = Net.uri("https://www.stream.cz/");

	static final String CATEGORY_SHOW = "show";

	private static final int PAGE_SIZE = 100;

	private static final String QUERY = """
		query LoadTag($id: ID, $first: Int, $after: String) {
			childTagsData: tag(id: $id) {
				directTagsConnection(first: $first, after: $after, categories: [show, tag], mediaTypes: [video]) {
					pageInfo { endCursor hasNextPage }
					edges { node {
						id name urlName category
						allEpisodesConnection(first: 1, mediaTypes: [video]) {
							edges { node { publishTime { timestamp } } }
						}
					} }
				}
			}
		}
		""";

	private final Pages pages;
	private final Api api;

	StreamCzLister(Function<URI, Request.Builder> requests) {
		this(page(requests), api(requests));
	}

	StreamCzLister(Pages pages, Api api) {
		this.pages = Objects.requireNonNull(pages);
		this.api = Objects.requireNonNull(api);
	}

	private static Pages page(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (uri) -> {
			try(Response.OfStream response = Web.requestStream(requests.apply(uri).GET())) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, uri);
				}

				return HTML.from(response);
			}
		};
	}

	private static Api api(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (body) -> {
			Request request = requests.apply(URI_API)
				.header("Referer", URI_BASE.toString())
				.POST(body, "application/json");

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, URI_API);
				}

				return JSON.read(response.stream());
			}
		};
	}

	record Category(String id, String urlName) {}

	static List<Category> categories(JSONCollection state) {
		List<Category> categories = new ArrayList<>();
		JSONCollection navigation = state.getCollection("page.navigationCategories.data");

		if(navigation != null) {
			for(JSONCollection category : navigation.collectionsIterable()) {
				add(categories, category);
			}
		}

		JSONCollection channel = state.getCollection("fetchable.tag.channel.data");

		if(channel != null) {
			add(categories, channel);
		}

		return categories;
	}

	private static void add(List<Category> categories, JSONCollection node) {
		String id = node.getString("id");
		String urlName = node.getString("urlName");

		if(id != null && urlName != null && categories.stream().noneMatch((c) -> c.id().equals(id))) {
			categories.add(new Category(id, urlName));
		}
	}

	static String body(String id, String after) {
		JSONCollection variables = JSONCollection.ofObject(
			"id", id, "first", PAGE_SIZE, "after", after == null ? "" : after
		);
		return JSONCollection.ofObject("query", QUERY, "variables", variables).toString(true);
	}

	private static final class Show {

		private final Set<String> categories = new TreeSet<>();
		private OffsetDateTime newest;

		private void add(String category, OffsetDateTime published) {
			categories.add(category);

			if(published != null && (newest == null || published.isAfter(newest))) {
				newest = published;
			}
		}

		private Listed listed(URI uri) {
			JSONCollection array = JSONCollection.emptyArray();
			int index = 0;

			for(String category : categories) {
				array.set(index++, category);
			}

			Payload payload = Payload.ofData(JSONCollection.ofObject("categories", array));
			return Listed.ofTimestamp(uri, newest).withPayload(payload);
		}
	}

	private static OffsetDateTime published(JSONCollection node) {
		JSONObject timestamp = node.getObject("allEpisodesConnection.edges.0.node.publishTime.timestamp");

		return timestamp != null && timestamp.type() == JSONType.INTEGER
			? Instant.ofEpochSecond(timestamp.longValue()).atOffset(ZoneOffset.UTC)
			: null;
	}

	private void shows(Category category, Map<URI, Show> shows) throws Exception {
		String after = null;

		do {
			JSONCollection response = api.request(body(category.id(), after));
			JSONCollection connection = response.getCollection("data.childTagsData.directTagsConnection");

			if(connection == null) {
				throw new IOException("Invalid response for category " + category.urlName() + ": " + response);
			}

			JSONCollection edges = connection.getCollection("edges");

			if(edges != null) {
				for(JSONCollection edge : edges.collectionsIterable()) {
					JSONCollection node = edge.getCollection("node");
					String urlName = node != null ? node.getString("urlName") : null;

					if(urlName != null && CATEGORY_SHOW.equals(node.getString("category"))) {
						shows.computeIfAbsent(URI_BASE.resolve(urlName), (_) -> new Show())
							.add(category.urlName(), published(node));
					}
				}
			}

			after = connection.getBoolean("pageInfo.hasNextPage", false)
				? connection.getString("pageInfo.endCursor")
				: null;
		} while(after != null);
	}

	@Override
	public List<Listed> list(URI uri) throws Exception {
		JSONCollection state = StreamCzState.of(pages.page(uri));

		if(state == null) {
			throw new IllegalStateException("No state in " + uri);
		}

		List<Category> categories = categories(state);

		if(categories.isEmpty()) {
			throw new IllegalStateException("No categories in " + uri);
		}

		Map<URI, Show> shows = new LinkedHashMap<>();

		for(Category category : categories) {
			shows(category, shows);
		}

		if(shows.isEmpty()) {
			throw new IllegalStateException("No shows in " + uri);
		}

		return shows.entrySet().stream().map((e) -> e.getValue().listed(e.getKey())).toList();
	}

	@FunctionalInterface
	interface Pages {

		Document page(URI uri) throws Exception;
	}

	@FunctionalInterface
	interface Api {

		JSONCollection request(String body) throws Exception;
	}
}
