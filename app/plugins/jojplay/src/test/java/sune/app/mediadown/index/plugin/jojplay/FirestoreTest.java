package sune.app.mediadown.index.plugin.jojplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class FirestoreTest {

	private static final String DOC = Firestore.DOCUMENTS;

	@Test
	void decodesTheTypedValues() {
		JSONCollection document = JSON.read("""
			{"name": "x", "fields": {
				"text": {"stringValue": "a"},
				"count": {"integerValue": "3123000"},
				"ratio": {"doubleValue": 1.5},
				"flag": {"booleanValue": true},
				"created": {"timestampValue": "2026-09-18T09:21:19.766Z"},
				"ref": {"referenceValue": "%s/organizations/o/tags/t"},
				"nothing": {"nullValue": null},
				"map": {"mapValue": {"fields": {"@1": {"mapValue": {"fields": {"background": {"stringValue": "u"}}}}}}},
				"list": {"arrayValue": {"values": [{"stringValue": "b"}, {"integerValue": "2"}]}},
				"emptyList": {"arrayValue": {}},
				"emptyMap": {"mapValue": {}}
			}}
			""".formatted(DOC));

		JSONCollection fields = Firestore.fields(document);

		assertEquals("a", fields.getString("text"));
		assertEquals(3123000L, fields.getObject("count").longValue());
		assertEquals(1.5, fields.getObject("ratio").doubleValue());
		assertTrue(fields.getBoolean("flag", false));
		assertEquals("2026-09-18T09:21:19.766Z", fields.getString("created"));
		assertEquals("organizations/o/tags/t", fields.getString("ref"));
		assertEquals("u", fields.getString("map.@1.background"));
		assertEquals("b", fields.getCollection("list").getString(0));
		assertEquals(2L, fields.getCollection("list").getObject("1").longValue());
		assertTrue(fields.getCollection("emptyList").isEmpty());
		assertTrue(fields.getCollection("emptyMap").isEmpty());
	}

	@Test
	void documentWithoutFieldsHasNone() {
		assertTrue(Firestore.fields(JSON.read("{\"name\": \"x\"}")).isEmpty());
	}

	@Test
	void localizedPrefersSlovakThenCzechThenEnglishThenAny() {
		assertEquals("sk", Firestore.localized(JSON.read("{\"cs\": \"cs\", \"en\": \"en\", \"sk\": \"sk\"}")));
		assertEquals("cs", Firestore.localized(JSON.read("{\"cs\": \"cs\", \"en\": \"en\", \"sk\": \"\"}")));
		assertEquals("en", Firestore.localized(JSON.read("{\"de\": \"de\", \"en\": \"en\"}")));
		assertEquals("de", Firestore.localized(JSON.read("{\"de\": \"de\", \"fr\": \"\"}")));
		assertNull(Firestore.localized(JSON.read("{\"sk\": \"\", \"cs\": \" \"}")));
		assertNull(Firestore.localized(JSON.read("{}")));
		assertNull(Firestore.localized(null));
	}

	@Test
	void idIsTheLastSegment() {
		assertEquals("abc", Firestore.id("projects/p/databases/(default)/documents/contents/abc"));
		assertEquals("abc", Firestore.id("abc"));
	}

	@Test
	void queryHasTheOrderTheSelectionAndTheCursor() {
		JSONCollection where = Firestore.filter("type", "EQUAL", Firestore.stringValue("SERIES"));
		JSONCollection first = Firestore.query("contents", where, 300, null, "name");
		JSONCollection next = Firestore.query("contents", where, 300, DOC + "/contents/last", "name");

		assertEquals("contents", first.getCollection("from").getCollection("0").getString("collectionId"));
		assertEquals(300, first.getObject("limit").intValue());
		assertEquals("__name__", first.getCollection("orderBy").getCollection("0").getString("field.fieldPath"));
		assertEquals("__name__", first.getCollection("select.fields").getCollection("0").getString("fieldPath"));
		assertEquals("name", first.getCollection("select.fields").getCollection("1").getString("fieldPath"));
		assertEquals("SERIES", first.getString("where.fieldFilter.value.stringValue"));
		assertNull(first.getCollection("startAt"));
		assertEquals(DOC + "/contents/last", next.getCollection("startAt.values").getString("0.referenceValue"));
		assertEquals(false, next.getBoolean("startAt.before", true));
	}

	@Test
	void andJoinsTheFilters() {
		JSONCollection and = Firestore.and(
			Firestore.filter("a", "EQUAL", Firestore.stringValue("1")),
			Firestore.filter("b", "EQUAL", Firestore.referenceValue("r"))
		);

		assertEquals("AND", and.getString("compositeFilter.op"));
		assertEquals(2, and.getCollection("compositeFilter.filters").length());
	}

	@Test
	void resultDocumentsSkipTheResultsWithoutOne() {
		JSONCollection response = JSON.read("""
			[{"document": {"name": "a"}, "readTime": "t"}, {"readTime": "t"}, {"document": {"name": "b"}}]
			""");

		assertEquals(
			List.of("a", "b"),
			Firestore.resultDocuments(response).stream().map((d) -> d.getString("name")).toList()
		);
	}
}
