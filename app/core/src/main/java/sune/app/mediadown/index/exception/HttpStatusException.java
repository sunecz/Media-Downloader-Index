package sune.app.mediadown.index.exception;

import java.net.URI;

public class HttpStatusException extends Exception {
	
	private static final long serialVersionUID = 1L;
	
	private final int statusCode;
	private final URI uri;
	
	public HttpStatusException(int statusCode, URI uri) {
		super("Unexpected HTTP status code " + statusCode + " for " + uri);
		this.statusCode = statusCode;
		this.uri = uri;
	}
	
	public int statusCode() {
		return statusCode;
	}
	
	public URI uri() {
		return uri;
	}
	
	// The page itself is gone, as opposed to the server being down or limiting requests
	public boolean isPageFailure() {
		return statusCode >= 400 && statusCode < 500
					&& statusCode != 408 && statusCode != 429;
	}
}
