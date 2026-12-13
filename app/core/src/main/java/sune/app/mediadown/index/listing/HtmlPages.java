package sune.app.mediadown.index.listing;

import java.net.URI;
import java.util.Objects;
import java.util.function.Function;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;

/** Fetches the HTML pages of a website, with its requests. */
public final class HtmlPages {
	
	private final Function<URI, Request.Builder> requests;
	
	/** @param requests the request of a URI, e.g. with a proxy */
	public HtmlPages(Function<URI, Request.Builder> requests) {
		this.requests = Objects.requireNonNull(requests);
	}
	
	/** @throws HttpStatusException if the status is not 2xx */
	public Document get(URI uri) throws Exception {
		try(Response.OfStream response = Web.requestStream(requests.apply(uri).GET())) {
			int code = response.statusCode();
			
			if(code < 200 || code >= 300) {
				throw new HttpStatusException(code, uri);
			}
			
			return HTML.from(response);
		}
	}
	
	/** @return the page, {@code null} if it does not exist (404 or 410) */
	public Document getIfExists(URI uri) throws Exception {
		try {
			return get(uri);
		} catch(HttpStatusException ex) {
			if(ex.statusCode() == 404 || ex.statusCode() == 410) {
				return null;
			}
			
			throw ex;
		}
	}
}
