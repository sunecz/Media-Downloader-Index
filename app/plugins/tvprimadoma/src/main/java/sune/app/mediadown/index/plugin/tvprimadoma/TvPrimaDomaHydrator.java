package sune.app.mediadown.index.plugin.tvprimadoma;

import java.net.URI;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.OpenGraphHydrator;

/** Hydrates Primadoma.tv programs from the OpenGraph tags of their pages. */
final class TvPrimaDomaHydrator extends OpenGraphHydrator {

	TvPrimaDomaHydrator(Normalizer normalizer) {
		super(normalizer, Pattern.compile("\\s*\\|\\s*PrimadomaTV\\s*$"), Pattern.compile("/porad-(\\d+)-"));
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	// Some pages have no program name in their OpenGraph title, only the site's, but the heading has it
	@Override
	protected void sourceExtra(Document page, JSONCollection data) {
		Element heading = page.selectFirst("h1");

		if(heading != null && !heading.text().isBlank()) {
			data.set(KEY_TITLE, heading.text().strip());
		}
	}
}
