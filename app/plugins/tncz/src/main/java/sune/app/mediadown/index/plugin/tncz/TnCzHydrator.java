package sune.app.mediadown.index.plugin.tncz;

import java.net.URI;
import java.util.regex.Pattern;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.OpenGraphHydrator;

/** Hydrates TN.cz programs from the OpenGraph tags of their pages. */
final class TnCzHydrator extends OpenGraphHydrator {

	TnCzHydrator(Normalizer normalizer) {
		super(normalizer, Pattern.compile("\\s*\\|\\s*Videa\\s*\\|\\s*TN\\.cz\\s*$"), Pattern.compile("/video/(\\d+)-"));
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}
}
