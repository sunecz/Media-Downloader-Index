package sune.app.mediadown.index.plugin.iprima;

import java.net.URI;

import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.plugin.iprima.IPrimaWebsite.IPrima;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.sitemap.SitemapEntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;

/** Prima+, its programs are listed in sitemaps. */
final class PrimaPlus implements IPrima {

	static final String KIND_SITEMAP_MOVIES = "sitemap_movie";
	static final String KIND_SITEMAP_TVSERIES = "sitemap_tv_series";

	static final String HOST = "www.iprima.cz";

	private static final URI URI_SITEMAP_MOVIES = Net.uri("https://www.iprima.cz/sitemap-movie.xml");
	private static final URI URI_SITEMAP_TVSERIES = Net.uri("https://www.iprima.cz/sitemap-series.xml");

	PrimaPlus() {
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			KIND_SITEMAP_MOVIES,
			new SitemapEntryHandler(ProgramEntryHandler.KIND_MOVIE, Requests::of)
		);
		registrar.handler(
			KIND_SITEMAP_TVSERIES,
			new SitemapEntryHandler(ProgramEntryHandler.KIND_TV_SERIES, Requests::of)
		);
		registrar.seed(KIND_SITEMAP_MOVIES, URI_SITEMAP_MOVIES);
		registrar.seed(KIND_SITEMAP_TVSERIES, URI_SITEMAP_TVSERIES);
	}
}
