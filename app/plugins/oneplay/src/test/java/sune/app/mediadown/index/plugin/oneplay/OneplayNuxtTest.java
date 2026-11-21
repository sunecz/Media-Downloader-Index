package sune.app.mediadown.index.plugin.oneplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.util.JSON.JSONCollection;

class OneplayNuxtTest {

	private static OneplayNuxt parse(String payload) {
		return OneplayNuxt.parse("<script>window.__NUXT__=" + payload + ";</script>");
	}

	@Test
	void decodesLiteralsAndSharedValues() {
		OneplayNuxt nuxt = parse(
			"(function(a,b,c,d){c.name=a;c.list[1]=b;c[\"quoted-key\"]=d;"
				+ "return {data:{s:a,n:b,neg:-1.5,big:12345678901234,exp:1e3,t:true,f:false,nil:null,"
				+ "undef:void 0,shared:c,\"q k\":'single',1:\"numeric key\"},arr:[a,[b],{}]}}"
				+ "(\"text\",42,{list:[0,0]},\"\\u002Fpath\"))"
		);

		assertEquals("text", nuxt.get("data", "s"));
		assertEquals(42L, nuxt.get("data", "n"));
		assertEquals(-1.5, nuxt.get("data", "neg"));
		assertEquals(12345678901234L, nuxt.get("data", "big"));
		assertEquals(1000.0, nuxt.get("data", "exp"));
		assertEquals(Boolean.TRUE, nuxt.get("data", "t"));
		assertEquals(Boolean.FALSE, nuxt.get("data", "f"));
		assertNull(nuxt.get("data", "nil"));
		assertNull(nuxt.get("data", "undef"));
		assertTrue(((Map<?, ?>) nuxt.get("data")).containsKey("undef"));
		assertEquals("single", nuxt.get("data", "q k"));
		assertEquals("numeric key", nuxt.get("data", "1"));
		// Body assignments into a shared value
		assertEquals("text", nuxt.get("data", "shared", "name"));
		assertEquals(List.of(0L, 42L), nuxt.get("data", "shared", "list"));
		assertEquals("/path", nuxt.get("data", "shared", "quoted-key"));
		assertEquals(List.of(42L), nuxt.get("arr", 1));
		assertNull(nuxt.get("arr", 5));
		assertNull(nuxt.get("data", "s", "x"));
	}

	@Test
	void decodesStringEscapes() {
		OneplayNuxt nuxt = parse(
			"(function(){return {s:\"a\\\"b\\\\c\\nd\\te\\u00e1\\x41\\u{1F600}\\/\",q:'it\\'s'}}())"
		);
		assertEquals("a\"b\\c\nd\teáA\uD83D\uDE00/", nuxt.get("s"));
		assertEquals("it's", nuxt.get("q"));
	}

	@Test
	void decodesConstructors() {
		OneplayNuxt nuxt = parse(
			"(function(a){a.x=1;return {o:a,d:new Date(1700000000000),arr:Array(3),m:new Map([[1,2]]),"
				+ "e:new Set(),n:NaN,i:Infinity,ni:-Infinity,u:undefined}}(Object.create(null)))"
		);
		assertEquals(Map.of("x", 1L), nuxt.get("o"));
		assertEquals(1700000000000L, nuxt.get("d"));
		assertEquals(Arrays.asList(null, null, null), nuxt.get("arr"));
		assertEquals(List.of(List.of(1L, 2L)), nuxt.get("m"));
		assertNull(nuxt.get("e"));
		assertNull(nuxt.get("n"));
		assertNull(nuxt.get("i"));
		assertNull(nuxt.get("ni"));
		assertNull(nuxt.get("u"));
	}

	@Test
	void skipsBracesInStringsOfTheBody() {
		OneplayNuxt nuxt = parse("(function(a){a.s=\"}{\";return {v:a}}({}))");
		assertEquals("}{", nuxt.get("v", "s"));
	}

	@Test
	void convertsToJSON() {
		OneplayNuxt nuxt = parse(
			"(function(a){return {x:a,y:[a,null],s:\"q\\\"\\n\\u0001\",d:1.5}}({k:1}))"
		);
		assertEquals(
			"{\"x\":{\"k\":1},\"y\":[{\"k\":1},null],\"s\":\"q\\\"\\n\\u0001\",\"d\":1.5}",
			OneplayNuxt.toJSON(nuxt.root())
		);

		JSONCollection collection = OneplayNuxt.toCollection(nuxt.root());
		assertEquals(1, collection.getCollection("x").getInt("k"));
		assertNull(OneplayNuxt.toCollection("text"));
	}

	@Test
	void rejectsInvalidPayloads() {
		assertThrows(IllegalArgumentException.class, () -> OneplayNuxt.parse("no data"));
		assertThrows(IllegalArgumentException.class, () -> parse("(function(a){return {v:b}}(1))"));
		assertThrows(IllegalArgumentException.class, () -> parse("(function(a){return {v:a}"));
		assertThrows(IllegalArgumentException.class, () -> parse("(function(a){a=1;return {}}(1))"));
	}

	@Test
	void decodesRealPage() throws IOException {
		Document page;

		try(InputStream stream = getClass().getResourceAsStream("smrt-v-raji.html")) {
			assertNotNull(stream);
			page = Jsoup.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
		}

		OneplayNuxt nuxt = OneplayNuxt.of(page);
		assertNotNull(nuxt);
		assertEquals("9949", nuxt.get("pinia", "content", "page", "id"));
		assertEquals("show", nuxt.get("pinia", "content", "page", "metaContentType"));
		assertEquals("ContentHeaderBlock", nuxt.get("pinia", "content", "page", "blocks", 0, "schema"));
		assertNull(OneplayNuxt.of(Jsoup.parse("<html><script>var x = 1;</script></html>")));
	}
}
