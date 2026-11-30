package sune.app.mediadown.index.plugin.streamcz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.plugin.streamcz.StreamCzLister.Category;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class StreamCzListerTest {

	private static final URI SEED = URI.create("https://www.stream.cz/videa/filmy");

	private static String node(String urlName, String category) {
		return node(urlName, category, 1700000000L);
	}

	private static String node(String urlName, String category, long published) {
		return "{\"node\": {\"id\": \"id-" + urlName + "\", \"name\": \"" + urlName + "\", \"urlName\": \""
			+ urlName + "\", \"category\": \"" + category + "\", \"allEpisodesConnection\": {\"edges\": "
			+ "[{\"node\": {\"publishTime\": {\"timestamp\": " + published + "}}}]}}}";
	}

	private static JSONCollection response(boolean hasNext, String cursor, String... nodes) {
		return JSON.read("""
			{"data": {"childTagsData": {"directTagsConnection": {
				"pageInfo": {"endCursor": "%s", "hasNextPage": %s},
				"edges": [%s]
			}}}}
			""".formatted(cursor, hasNext, String.join(",", nodes)));
	}

	// Requests are answered per category and cursor, "category|cursor"
	private static StreamCzLister lister(Map<String, JSONCollection> responses, List<String> requested) {
		return new StreamCzLister((_) -> StreamCzHydratorTest.page("filmy"), (body) -> {
			JSONCollection variables = JSON.read(body).getCollection("variables");
			String key = variables.getString("id") + "|" + variables.getString("after");
			requested.add(key);
			JSONCollection response = responses.get(key);

			if(response == null) {
				throw new IOException("Unexpected request " + key);
			}

			return response;
		});
	}

	@Test
	void categoriesAreTheNavigationAndTheChannel() throws Exception {
		JSONCollection state = StreamCzState.of(StreamCzHydratorTest.page("filmy"));

		assertEquals(
			List.of(
				new Category("VGFnOjI", "stream"),
				new Category("VGFnOjEyNTE1MTY", "nove-porady"),
				new Category("VGFnOjg4MTI", "zabava"),
				new Category("VGFnOjEyNDA3MDg", "zpravodajstvi"),
				new Category("VGFnOjEyNDQyNTc", "magazin"),
				new Category("VGFnOjEyNTE4NDE", "varime-jednoduse-a-chutne"),
				new Category("VGFnOjkwNTI", "pohadky"),
				new Category("VGFnOjg3NTc", "serial"),
				new Category("VGFnOjEyNDc0MTE", "filmy")
			),
			StreamCzLister.categories(state)
		);
	}

	@Test
	void listsTheShowsOfAllCategoriesOnceFollowingThePages() throws Exception {
		Map<String, JSONCollection> responses = new java.util.HashMap<>();
		// The first category has two pages, a show is also in the second category
		responses.put("VGFnOjI|", response(true, "c1", node("a", "show"), node("b", "show")));
		responses.put("VGFnOjI|c1", response(false, "", node("c", "show")));
		responses.put("VGFnOjEyNTE1MTY|", response(false, "", node("b", "show"), node("d", "show")));
		// A collection is not a program
		responses.put("VGFnOjg4MTI|", response(false, "", node("nejlepsi-filmy", "tag"), node("e", "show")));
		for(String id : List.of("VGFnOjEyNDA3MDg", "VGFnOjEyNDQyNTc", "VGFnOjEyNTE4NDE", "VGFnOjkwNTI",
				"VGFnOjg3NTc", "VGFnOjEyNDc0MTE")) {
			responses.put(id + "|", response(false, ""));
		}
		List<String> requested = new ArrayList<>();

		List<Listed> listed = lister(responses, requested).list(SEED);

		assertEquals(
			List.of("a", "b", "c", "d", "e").stream().map((n) -> URI.create("https://www.stream.cz/" + n)).toList(),
			listed.stream().map(Listed::uri).toList()
		);
		assertEquals(10, requested.size());
		assertEquals("VGFnOjI|c1", requested.get(1));
	}

	@Test
	void showsGetTheirCategoriesAndTheNewestEpisodeAsTheVersion() throws Exception {
		Map<String, JSONCollection> responses = new java.util.HashMap<>();
		responses.put("VGFnOjI|", response(false, "", node("a", "show", 1700000000L), node("b", "show")));
		responses.put("VGFnOjg4MTI|", response(false, "", node("a", "show", 1700003600L)));
		responses.put("VGFnOjg3NTc|", response(false, "", node("a", "show", 1700000000L)));
		for(String id : List.of("VGFnOjEyNTE1MTY", "VGFnOjEyNDA3MDg", "VGFnOjEyNDQyNTc", "VGFnOjEyNTE4NDE",
				"VGFnOjkwNTI", "VGFnOjEyNDc0MTE")) {
			responses.put(id + "|", response(false, ""));
		}

		List<Listed> listed = lister(responses, new ArrayList<>()).list(SEED);
		Listed a = listed.get(0);
		Listed b = listed.get(1);

		assertEquals(URI.create("https://www.stream.cz/a"), a.uri());
		assertEquals(OffsetDateTime.parse("2023-11-14T23:13:20Z"), a.changedAt());
		assertEquals(Listed.timestampVersion(a.changedAt()), a.version());
		assertEquals(
			"{\"categories\":[\"serial\",\"stream\",\"zabava\"]}", a.payload().data().toString(true)
		);
		assertEquals("{\"categories\":[\"stream\"]}", b.payload().data().toString(true));
	}

	@Test
	void showWithoutEpisodesHasNoVersion() throws Exception {
		Map<String, JSONCollection> responses = new java.util.HashMap<>();
		responses.put("VGFnOjI|", response(false, "", "{\"node\": {\"urlName\": \"a\", \"category\": \"show\"}}"));
		for(Category category : StreamCzLister.categories(StreamCzState.of(StreamCzHydratorTest.page("filmy")))) {
			responses.putIfAbsent(category.id() + "|", response(false, ""));
		}

		Listed listed = lister(responses, new ArrayList<>()).list(SEED).get(0);

		assertNull(listed.version());
		assertNull(listed.changedAt());
	}

	@Test
	void noShowsFailsTheListing() throws Exception {
		Map<String, JSONCollection> responses = new java.util.HashMap<>();
		for(Category category : StreamCzLister.categories(StreamCzState.of(StreamCzHydratorTest.page("filmy")))) {
			responses.put(category.id() + "|", response(false, ""));
		}

		assertThrows(IllegalStateException.class, () -> lister(responses, new ArrayList<>()).list(SEED));
	}

	@Test
	void invalidResponseFailsTheListing() {
		Map<String, JSONCollection> responses = Map.of("VGFnOjI|", JSON.read("{\"errors\": [{\"message\": \"x\"}]}"));

		assertThrows(IOException.class, () -> lister(responses, new ArrayList<>()).list(SEED));
	}

	@Test
	void requestBodyCarriesTheCategoryAndTheCursor() {
		JSONCollection body = JSON.read(StreamCzLister.body("VGFnOjI", "abc"));

		assertEquals("VGFnOjI", body.getString("variables.id"));
		assertEquals("abc", body.getString("variables.after"));
		assertEquals(100, body.getObject("variables.first").intValue());
	}
}
