package sune.app.mediadown.index.plugin.novaplus;

import java.net.URI;
import java.util.regex.Pattern;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.OpenGraphHydrator;

/** Hydrates TV Nova programs from the OpenGraph tags of their pages. */
final class NovaPlusHydrator extends OpenGraphHydrator {

	NovaPlusHydrator(Normalizer normalizer) {
		super(normalizer, Pattern.compile("\\s*\\|\\s*TV Nova\\s*$"), null);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	@Override
	protected boolean isBoilerplate(String description) {
		return description.startsWith("Sledujte nejnovější epizody");
	}
}
