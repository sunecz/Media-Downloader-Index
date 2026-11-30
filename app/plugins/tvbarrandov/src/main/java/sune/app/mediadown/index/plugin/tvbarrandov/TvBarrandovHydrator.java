package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;
import java.util.regex.Pattern;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.OpenGraphHydrator;

/** Hydrates TV Barrandov programs from the OpenGraph tags of their pages. */
final class TvBarrandovHydrator extends OpenGraphHydrator {

	TvBarrandovHydrator(Normalizer normalizer) {
		super(normalizer, Pattern.compile("\\s*\\|\\s*Barrandov\\.tv\\s*$"), null);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}
}
