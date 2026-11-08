package sune.app.mediadown.index.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JSONTest {
	
	private static String read(String jsonValue) {
		return JSON.read("{\"v\":" + jsonValue + "}").getString("v");
	}
	
	private static String write(String value) {
		JSON.JSONCollection collection = JSON.JSONCollection.empty();
		collection.set("v", value);
		return collection.toString(true);
	}
	
	@Test
	void writesNonAsciiAsIs() {
		assertEquals("{\"v\":\"Táta 😀\"}", write("Táta 😀"));
	}
	
	@Test
	void escapesOnlyRequiredCharacters() {
		assertEquals("{\"v\":\"say \\\"hi\\\" \\\\ a\\nb\\tc\\u0001\\u001F/\"}", write("say \"hi\" \\ a\nb\tc\u0001\u001F/"));
	}
	
	@Test
	void readsUnicodeEscapes() {
		assertEquals("Táta", read("\"T\\u00e1ta\""));
		assertEquals("😀", read("\"\\ud83d\\ude00\""));
		assertEquals("😀", read("\"😀\""));
	}
	
	@Test
	void readsSimpleEscapes() {
		assertEquals("a\nb\t\"c\" \\ /", read("\"a\\nb\\t\\\"c\\\" \\\\ \\/\""));
	}
	
	@Test
	void doesNotDecodeAnEscapedBackslashTwice() {
		assertEquals("C:\\u00e1", read("\"C:\\\\u00e1\""));
		assertEquals("C:\\new", read("\"C:\\\\new\""));
	}
	
	@Test
	void keepsInvalidEscapesAsIs() {
		assertEquals("\\x \\u12 \\uZZZZ", read("\"\\x \\u12 \\uZZZZ\""));
		assertEquals("end\\u00", read("\"end\\u00\""));
	}
	
	@Test
	void setAndAddStoreRawValues() {
		JSON.JSONCollection object = JSON.JSONCollection.empty();
		object.set("p", "C:\\new\\table");
		assertEquals("C:\\new\\table", object.getString("p"));
		
		JSON.JSONCollection array = JSON.JSONCollection.emptyArray();
		array.add("literal \\u00e1");
		assertEquals("literal \\u00e1", ((JSON.JSONObject) array.get(0)).stringValue());
		assertEquals("[\"literal \\\\u00e1\"]", array.toString(true));
	}
	
	@Test
	void unescapesKeys() {
		JSON.JSONCollection object = JSON.read("{\"a\\u00e1\\\"b\": 1}");
		assertNotNull(object.get("aá\"b"));
		assertEquals("{\"aá\\\"b\":1}", object.toString(true));
	}
	
	@ParameterizedTest
	@ValueSource(strings = {
		"Táta", "😀", "a\nb", "\u0001", "say \"hi\"", "C:\\new\\table", "C:\\u00e1", "\\", ""
	})
	void roundTrips(String value) {
		assertEquals(value, JSON.read(write(value)).getString("v"));
	}
}
