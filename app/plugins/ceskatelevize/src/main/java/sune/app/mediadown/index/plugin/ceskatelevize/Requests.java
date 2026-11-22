package sune.app.mediadown.index.plugin.ceskatelevize;

import java.net.URI;

import sune.app.mediadown.index.net.Proxies;
import sune.app.mediadown.index.net.Web;

/**
 * Requests through the website's proxy, with {@link sune.app.mediadown.index.archive.Archive archived} responses.
 * The website rejects requests without a browser's headers, the default user agent is one.
 */
public final class Requests {
	
	private static final Web.Proxy PROXY = Proxies.CZ;
	
	private Requests() {
	}
	
	public static Web.Request.Builder of(URI uri) {
		return Web.Request.of(uri).proxy(PROXY).archive(true).header("Accept-Language", "cs");
	}
}
