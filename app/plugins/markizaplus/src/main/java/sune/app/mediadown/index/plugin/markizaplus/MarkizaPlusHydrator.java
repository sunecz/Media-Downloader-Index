package sune.app.mediadown.index.plugin.markizaplus;

import java.net.URI;
import java.util.regex.Pattern;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.OpenGraphHydrator;

/** Hydrates TV Markíza programs from the OpenGraph tags of their pages. */
final class MarkizaPlusHydrator extends OpenGraphHydrator {

	MarkizaPlusHydrator(Normalizer normalizer) {
		super(normalizer, Pattern.compile("\\s*\\|\\s*TV Markíza\\s*$"), null);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	@Override
	protected boolean isBoilerplate(String description) {
		return description.startsWith("Sledujte najnovšie epizódy");
	}
}
