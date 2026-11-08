package sune.app.mediadown.index.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;

import org.junit.jupiter.api.Test;

class DefaultLinkedDataCleanerTest {
	
	private static String clean(String json) {
		return DefaultLinkedDataCleaner.INSTANCE.clean(JSON.read(json));
	}
	
	@Test
	void minifiesAndKeepsOrder() {
		assertEquals(
			"{\"b\":1,\"a\":[\"x\",\"y\"],\"c\":{\"d\":true}}",
			clean("{ \"b\": 1,\n \"a\": [ \"x\", \"y\" ], \"c\": { \"d\": true } }")
		);
	}
	
	@Test
	void removesEmptyValuesAndStripsStrings() {
		assertEquals(
			"{\"name\":\"A\",\"list\":[\"x\"]}",
			clean("{\"name\": \"  A \", \"blank\": \" \", \"none\": null, \"empty\": [],"
				+ " \"nested\": {\"x\": null}, \"list\": [\"x\", \"\", null]}")
		);
	}
	
	@Test
	void escapesStrings() {
		assertEquals("{\"q\":\"a \\\"b\\\" \\\\ c\"}", clean("{\"q\": \"a \\\"b\\\" \\\\ c\"}"));
	}
	
	@Test
	void keepsNonAsciiAsUtf8() {
		assertEquals("{\"t\":\"Táta 😀\"}", clean("{\"t\": \"T\\u00e1ta \\ud83d\\ude00\"}"));
	}
	
	@Test
	void removesNullCharacters() {
		assertEquals("{\"t\":\"ab\"}", clean("{\"t\": \"a\\u0000b\", \"n\": \"\\u0000\"}"));
	}
	
	@Test
	void removesVolatileKeys() {
		DefaultLinkedDataCleaner cleaner = new DefaultLinkedDataCleaner(Set.of("ts"));
		assertEquals("{\"a\":{\"b\":1}}", cleaner.clean(JSON.read("{\"ts\": 5, \"a\": {\"ts\": 6, \"b\": 1}}")));
	}
	
	@Test
	void keepsAnEmptyObject() {
		assertEquals("{}", clean("{\"x\": null}"));
	}
}
