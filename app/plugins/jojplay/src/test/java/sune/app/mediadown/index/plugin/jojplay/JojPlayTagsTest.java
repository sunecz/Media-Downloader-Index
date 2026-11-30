package sune.app.mediadown.index.plugin.jojplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.plugin.jojplay.JojPlayTags.Tag;
import sune.app.mediadown.index.util.JSON;

class JojPlayTagsTest {

	private static final String GENRE = "jpUxtFrOk7ce9NWnvOpF";
	private static final String ACTOR = "o3bkScX5GkTONI4AOC3J";
	private static final String DIRECTOR = "gO1NrBLxN5qZcJ00arcs";

	private static String tag(String id, String name) {
		return "{\"document\": {\"name\": \"" + Firestore.ORGANIZATION + "/tags/" + id + "\", \"fields\": "
			+ "{\"name\": {\"mapValue\": {\"fields\": {\"sk\": {\"stringValue\": \"" + name + "\"}}}}}}}";
	}

	// Tags by the type asked for, the type of a query is the last segment of its reference
	private static Firestore.Api api(Map<String, List<String>> tagsByType, List<String> asked) {
		return (parent, query) -> {
			String type = Firestore.id(query.getString("where.fieldFilter.value.referenceValue"));
			asked.add(parent + "|" + type);
			return JSON.read("[" + String.join(",", tagsByType.getOrDefault(type, List.of("{\"readTime\": \"t\"}"))) + "]");
		};
	}

	private static Clock clock(Instant[] now) {
		return new Clock() {

			@Override
			public ZoneOffset getZone() {
				return ZoneOffset.UTC;
			}

			@Override
			public Clock withZone(java.time.ZoneId zone) {
				return this;
			}

			@Override
			public Instant instant() {
				return now[0];
			}
		};
	}

	@Test
	void loadsTheTagsOfTheDescribingTypes() throws Exception {
		List<String> asked = new ArrayList<>();
		JojPlayTags tags = new JojPlayTags(api(Map.of(
			GENRE, List.of(tag("g1", "Dráma"), tag("g2", " Komédia ")),
			ACTOR, List.of(tag("a1", "Jan Novák")),
			"actorTagTypeId", List.of(tag("a2", "Eva Nováková")),
			DIRECTOR, List.of(tag("d1", "Petr Režisér"))
		), asked));

		Map<String, Tag> loaded = tags.get();

		assertEquals(new Tag("g1", "genre", "Dráma"), loaded.get("g1"));
		assertEquals(new Tag("g2", "genre", "Komédia"), loaded.get("g2"));
		assertEquals(new Tag("a1", "actor", "Jan Novák"), loaded.get("a1"));
		assertEquals(new Tag("a2", "actor", "Eva Nováková"), loaded.get("a2"));
		assertEquals(new Tag("d1", "director", "Petr Režisér"), loaded.get("d1"));
		assertEquals(5, loaded.size());
		assertEquals(4, asked.size());
		assertEquals(true, asked.stream().allMatch((a) -> a.startsWith(Firestore.ORGANIZATION + "|")));
	}

	@Test
	void keepsTheTagsForADayThenReloads() throws Exception {
		List<String> asked = new ArrayList<>();
		Instant[] now = { Instant.parse("2026-11-26T00:00:00Z") };
		JojPlayTags tags = new JojPlayTags(api(Map.of(GENRE, List.of(tag("g1", "Dráma"))), asked), clock(now));

		Map<String, Tag> first = tags.get();
		now[0] = now[0].plusSeconds(23 * 3600);
		assertSame(first, tags.get());
		assertEquals(4, asked.size());

		now[0] = now[0].plusSeconds(2 * 3600);
		tags.get();
		assertEquals(8, asked.size());
	}

	@Test
	void tagWithoutAnNameIsSkipped() throws Exception {
		JojPlayTags tags = new JojPlayTags(api(Map.of(
			GENRE, List.of("{\"document\": {\"name\": \"" + Firestore.ORGANIZATION + "/tags/g1\", \"fields\": {}}}")
		), new ArrayList<>()));

		assertEquals(0, tags.get().size());
	}

	@Test
	void unusedTypeIsNotAnError() throws Exception {
		JojPlayTags tags = new JojPlayTags(api(Map.of(), new ArrayList<>()));

		assertEquals(0, tags.get().size());
	}
}
