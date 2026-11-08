package sune.app.mediadown.index.plugin.iprima;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.plugin.iprima.PrimaCommon.Nuxt;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;

class PrimaCommonNuxtTest {
	
	private static JSONCollection parse(String payload) {
		return Nuxt.parse(payload).root();
	}
	
	private static String fixture(String name) throws IOException {
		try(InputStream stream = PrimaCommonNuxtTest.class.getResourceAsStream(name)) {
			assertNotNull(stream, "Missing fixture " + name);
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
	
	// The page's program entry, i.e. a value of the data map with the "content" object
	private static JSONCollection content(Nuxt nuxt) {
		for(JSONNode node : nuxt.data()) {
			if(node instanceof JSONCollection entry && entry.getCollection("content") != null) {
				return entry.getCollection("content");
			}
		}
		
		throw new AssertionError("No content entry");
	}
	
	@Test
	void revivesWrappersAndSharedReferences() {
		JSONCollection root = parse(
			"[[\"Reactive\",1],{\"data\":2},{\"a\":3,\"b\":3,\"c\":4,\"d\":5,\"e\":6,\"f\":9},"
				+ "{\"v\":7},[\"ShallowReactive\",3],[\"Ref\",7],[\"EmptyRef\",8],\"x\",\"_\","
				+ "[\"EmptyShallowRef\",7]]"
		);
		
		// Shared nodes must be serialized under their own keys
		assertEquals(
			"{\"a\":{\"v\":\"x\"},\"b\":{\"v\":\"x\"},\"c\":{\"v\":\"x\"},\"d\":\"x\",\"e\":null,\"f\":\"x\"}",
			root.getCollection("data").toString(true)
		);
	}
	
	@Test
	void keepsOrderOfSetsAndMaps() {
		JSONCollection root = parse(
			"[{\"s\":1,\"m\":2,\"n\":3},[\"Set\",4,5,6],[\"Map\",5,4,6,7],[\"null\",\"z\",4,\"a\",5],"
				+ "\"c\",\"a\",\"b\",1]"
		);
		
		assertEquals(
			"{\"s\":[\"c\",\"a\",\"b\"],\"m\":{\"a\":\"c\",\"b\":1},\"n\":{\"z\":\"c\",\"a\":\"a\"}}",
			root.toString(true)
		);
	}
	
	@Test
	void fillsHolesAndKeepsDates() {
		JSONCollection root = parse(
			"[{\"arr\":1,\"date\":2},[3,-2,4,-1],[\"Date\",\"2024-01-02T03:04:05.000Z\"],\"a\",\"b\"]"
		);
		
		assertEquals(
			"{\"arr\":[\"a\",null,\"b\",null],\"date\":\"2024-01-02T03:04:05.000Z\"}",
			root.toString(true)
		);
	}
	
	@Test
	void decodesSpecialNumbers() {
		JSONCollection root = parse("[{\"nan\":-3,\"inf\":-4,\"ninf\":-5,\"nz\":-6,\"undef\":-1}]");
		
		assertTrue(Double.isNaN(((JSONObject) root.get("nan")).doubleValue()));
		assertEquals(Double.POSITIVE_INFINITY, ((JSONObject) root.get("inf")).doubleValue());
		assertEquals(Double.NEGATIVE_INFINITY, ((JSONObject) root.get("ninf")).doubleValue());
		assertEquals(Double.doubleToLongBits(-0.0), Double.doubleToLongBits(((JSONObject) root.get("nz")).doubleValue()));
		assertEquals("null", root.get("undef").toString());
	}
	
	@Test
	void rejectsInvalidPayloads() {
		assertThrows(IllegalStateException.class, () -> parse("[{\"a\":5}]"));
		assertThrows(IllegalStateException.class, () -> parse("[{\"a\":1},[\"Foo\",2],\"x\"]"));
		assertThrows(IllegalStateException.class, () -> parse("[]"));
		assertThrows(IllegalStateException.class, () -> Nuxt.extract("<html><body></body></html>"));
		assertThrows(IllegalStateException.class, () -> Nuxt.of(Jsoup.parse("<html><body></body></html>")));
	}
	
	@Test
	void extractIgnoresBracketsInStrings() {
		String html = "<script type=\"application/json\" id=\"__NUXT_DATA__\" data-ssr=\"true\">"
			+ "[{\"data\":1},{\"a\":2},\"]x[\"]</script><script>var y = [1];</script>";
		
		assertEquals("]x[", Nuxt.extract(html).data().getString("a"));
		assertEquals("]x[", Nuxt.of(Jsoup.parse(html)).data().getString("a"));
	}
	
	@Test
	void parsesRealPage() throws IOException {
		String html = fixture("laska-hory-prenasi.html");
		
		for(Nuxt nuxt : new Nuxt[] { Nuxt.extract(html), Nuxt.of(Jsoup.parse(html)) }) {
			JSONCollection content = content(nuxt);
			assertEquals("Láska hory přenáší", content.getString("title"));
			assertEquals("p1095762", content.getString("playId"));
			assertEquals("published", content.getString("publishingState"));
			assertEquals(6, content.getCollection("persons").length());
			assertEquals("SVOD", ((JSONCollection) content.getCollection("distributions").get(3)).getString("distributionType"));
			assertEquals(2022, content.getCollection("additionals").getInt("year"));
			assertNotNull(nuxt.state());
		}
	}
}
