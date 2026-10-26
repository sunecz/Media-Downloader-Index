package sune.app.mediadown.index.exception;

import java.net.URI;

public class MissingLinkedDataException extends Exception {
	
	private static final long serialVersionUID = 1L;
	
	private final URI uri;
	
	public MissingLinkedDataException(URI uri, String type) {
		super("Missing linked data of type " + type + " in " + uri);
		this.uri = uri;
	}
	
	public URI uri() {
		return uri;
	}
}
