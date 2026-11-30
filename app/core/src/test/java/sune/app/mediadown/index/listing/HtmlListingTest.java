package sune.app.mediadown.index.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.tracking.EntryContext.Listed;

class HtmlListingTest {

	private static final URI PAGE = URI.create("https://a/programs/");

	private static HtmlListing listing(String html, String selector) {
		return HtmlListing.of((uri) -> HTML.parse(html, uri), HtmlListing.links(selector));
	}

	@Test
	void listsResolvedLinksOnceInOrder() throws Exception {
		List<Listed> listed = listing("""
			<div class="show"><a href="/p/1">One</a></div>
			<div class="show"><a href="https://a/p/2">Two</a></div>
			<div class="show"><a href="/p/1">One again</a></div>
			<div class="other"><a href="/x">Skipped</a></div>
			""", ".show > a").list(PAGE);

		assertEquals(
			List.of(URI.create("https://a/p/1"), URI.create("https://a/p/2")),
			listed.stream().map(Listed::uri).toList()
		);
	}

	@Test
	void skipsElementsWithoutHref() throws Exception {
		List<Listed> listed = listing("""
			<a class="show">No link</a><a class="show" href="">Empty</a><a class="show" href="/p/1">One</a>
			""", "a.show").list(PAGE);

		assertEquals(List.of(URI.create("https://a/p/1")), listed.stream().map(Listed::uri).toList());
	}

	@Test
	void noLinksFailsTheListing() {
		assertThrows(IllegalStateException.class, () -> listing("<p>Moved</p>", ".show > a").list(PAGE));
	}
}
