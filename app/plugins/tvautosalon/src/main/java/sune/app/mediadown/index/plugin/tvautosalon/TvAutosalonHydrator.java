package sune.app.mediadown.index.plugin.tvautosalon;

import java.net.URI;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.OpenGraphHydrator;

/**
 * Hydrates Autosalon.tv programs from the title of their pages, which have no OpenGraph title. The
 * programs are on a few hosts, so the host is kept in the extra.
 */
final class TvAutosalonHydrator extends OpenGraphHydrator {

	private static final String EXTRA_HOST = "siteHost";

	// The page of a program's episodes has the generic title of the page, e.g. "Epizody | Autosalon TV"
	private static final String TITLE_EPISODES = "Epizody";
	private static final Pattern TITLE_SEPARATOR = Pattern.compile("\\s*\\|\\s*");
	private static final Pattern TITLE_VIDEOS = Pattern.compile("\\s+-\\s+Videa$");
	private static final Pattern TITLE_SITE_TV = Pattern.compile("\\s+TV$");
	private static final Pattern PATH_SECTION = Pattern.compile("/(?:videa|epizody)$");
	private static final Pattern WWW = Pattern.compile("^www\\.");

	TvAutosalonHydrator(Normalizer normalizer) {
		super(normalizer, null, null);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	/** The program's title from the page's, e.g. "Autosalon Extra - Videa | Autosalon TV". */
	static String title(String pageTitle) {
		String[] parts = TITLE_SEPARATOR.split(pageTitle.strip(), 2);
		String title = parts[0];
		String site = parts.length > 1 ? parts[1] : "";

		// The site's own program
		if(TITLE_EPISODES.equalsIgnoreCase(title) && !site.isBlank()) {
			return TITLE_SITE_TV.matcher(site).replaceFirst("");
		}

		return TITLE_VIDEOS.matcher(title).replaceFirst("");
	}

	@Override
	protected void sourceExtra(Document page, JSONCollection data) {
		String title = title(page.title());

		if(!title.isBlank()) {
			data.set(KEY_TITLE, title);
		}
	}

	// The program's path without its section, e.g. /blondyna-kutil-a-zabijak/videa; the site's own is its host
	@Override
	protected String slug(URI uri) {
		String path = PATH_SECTION.matcher(uri.getPath() == null ? "" : uri.getPath()).replaceFirst("");
		String slug = super.slug(URI.create(uri.getScheme() + "://" + uri.getHost() + path));
		return slug != null ? slug : WWW.matcher(uri.getHost()).replaceFirst("");
	}

	@Override
	public void map(Program program, JSONCollection data) {
		program.extra().remove(EXTRA_HOST);
		super.map(program, data);
		program.extra().set(EXTRA_HOST, WWW.matcher(program.uri().getHost()).replaceFirst(""));
	}
}
