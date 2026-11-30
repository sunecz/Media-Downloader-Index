package sune.app.mediadown.index.listing;

import java.net.URI;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.tracking.EntryContext.Listed;

/**
 * Lists the links a page gives, as found by an extractor. An empty result fails the listing, as the
 * page probably changed.
 */
public final class HtmlListing implements Lister {

	private final Pages pages;
	private final Function<Document, List<URI>> extractor;

	/**
	 * @param requests  the request of a URI, e.g. with a proxy
	 * @param extractor the links to list, resolved against the page
	 */
	public HtmlListing(Function<URI, Request.Builder> requests, Function<Document, List<URI>> extractor) {
		this(page(requests), extractor);
	}

	private HtmlListing(Pages pages, Function<Document, List<URI>> extractor) {
		this.pages = Objects.requireNonNull(pages);
		this.extractor = Objects.requireNonNull(extractor);
	}

	/** Lists from the given pages instead of the network, for tests. */
	static HtmlListing of(Pages pages, Function<Document, List<URI>> extractor) {
		return new HtmlListing(pages, extractor);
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

	/** Extracts the {@code href} URLs of the selected elements. */
	public static Function<Document, List<URI>> links(String selector) {
		Objects.requireNonNull(selector);
		return (document) -> document.select(selector).stream().map(HtmlListing::href).filter(Objects::nonNull).toList();
	}

	/** The absolute {@code href}, {@code null} if none. */
	public static URI href(Element element) {
		// An empty href would resolve to the page itself
		if(element == null || element.attr("href").isBlank()) {
			return null;
		}

		String href = element.absUrl("href");
		return href.isBlank() ? null : Net.uri(href);
	}

	@Override
	public List<Listed> list(URI uri) throws Exception {
		Set<URI> uris = new LinkedHashSet<>(extractor.apply(pages.page(uri)));

		if(uris.isEmpty()) {
			throw new IllegalStateException("No links found in " + uri);
		}

		return uris.stream().map(Listed::of).toList();
	}

	@FunctionalInterface
	interface Pages {

		Document page(URI uri) throws Exception;
	}
}
