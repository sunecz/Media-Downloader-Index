package sune.app.mediadown.index.db.support;

import java.net.URI;

import org.jooq.impl.AbstractConverter;

public final class UriConverter extends AbstractConverter<String, URI> {
	
	private static final long serialVersionUID = 1L;
	
	public UriConverter() {
		super(String.class, URI.class);
	}
	
	@Override
	public URI from(String databaseObject) {
		return databaseObject == null ? null : URI.create(databaseObject);
	}
	
	@Override
	public String to(URI userObject) {
		return userObject == null ? null : userObject.toString();
	}
}
