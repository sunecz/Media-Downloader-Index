package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.OpenGraphHydrator;

/** Hydrates TV Barrandov programs from their pages, which have no OpenGraph tags. */
final class TvBarrandovHydrator extends OpenGraphHydrator {

	TvBarrandovHydrator(Normalizer normalizer) {
		super(normalizer, null, null);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	private static String text(Element element) {
		return element == null ? "" : element.text().strip();
	}

	@Override
	protected void sourceExtra(Document page, JSONCollection data) {
		String title = text(page.selectFirst("h1"));

		if(!title.isEmpty()) {
			data.set(KEY_TITLE, title);
		}

		JSONCollection og = data.getCollection(KEY_OG);
		String description = text(page.selectFirst(".show-detail__desc"));

		if(!description.isEmpty()) {
			og.set("description", description);
		}

		Element image = page.selectFirst(".show-detail__img");
		String src = image == null ? "" : image.absUrl("src");

		if(!src.isBlank()) {
			og.set("image", src);
		}
	}
}
