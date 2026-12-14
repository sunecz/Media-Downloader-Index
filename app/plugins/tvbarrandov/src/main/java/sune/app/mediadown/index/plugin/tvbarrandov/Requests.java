package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;

import sune.app.mediadown.index.net.Proxies;
import sune.app.mediadown.index.net.Web;

/** Requests through the website's proxy, with {@link sune.app.mediadown.index.archive.Archive archived} responses. */
public final class Requests {
	
	private static final Web.Proxy PROXY = Proxies.CZ;
	
	private Requests() {
	}
	
	public static Web.Request.Builder of(URI uri) {
		return Web.Request.of(uri).proxy(PROXY).archive(true).header("Accept-Language", "cs");
	}
	
	/** Not archived, the channel is shared by all the shows. */
	public static Web.Request.Builder youtube(URI uri) {
		return Web.Request.of(uri).proxy(PROXY).archive(false).header("Accept-Language", "cs").header("Cookie", "CONSENT=YES+1; SOCS=CAI");
	}
}
