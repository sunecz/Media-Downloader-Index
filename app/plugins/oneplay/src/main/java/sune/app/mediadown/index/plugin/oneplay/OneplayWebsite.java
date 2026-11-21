package sune.app.mediadown.index.plugin.oneplay;

import java.net.URI;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.sitemap.SitemapEntryHandler;
import sune.app.mediadown.index.sitemap.SitemapIndexEntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.LinkedDataHydrator;

/** Oneplay, programs from the movie and show sitemaps of its index, seeded once per kind. */
public final class OneplayWebsite implements Website {

	static final String KIND_SITEMAP_INDEX_MOVIES = "sitemap_index_movie";
	static final String KIND_SITEMAP_INDEX_TVSERIES = "sitemap_index_tv_series";
	static final String KIND_SITEMAP_MOVIES = "sitemap_movie";
	static final String KIND_SITEMAP_TVSERIES = "sitemap_tv_series";

	static final URI URI_SITEMAP_INDEX = Net.uri("https://www.oneplay.cz/api/v1/sitemap-index");

	// Query parameter of the index's sitemaps
	static final String SITEMAP_TYPE = "type";
	static final String SITEMAP_TYPE_MOVIES = "movie";
	static final String SITEMAP_TYPE_TVSERIES = "show";

	private final LinkedDataHydrator hydrator;
	private final ProgramRepository programs;

	// Allow to create an instance when registering the engine
	public OneplayWebsite(Common common, Normalizer normalizer, ProgramRepository programs) {
		this.hydrator = new OneplayLinkedDataHydrator(common, normalizer);
		this.programs = programs;
	}

	@Override
	public void register(EntryRegistrar registrar) {
		OneplayLifecycle lifecycle = new OneplayLifecycle();
		registrar.handler(
			ProgramEntryHandler.KIND_MOVIE,
			new ProgramEntryHandler(hydrator, Movie::new, programs, lifecycle)
		);
		registrar.handler(
			ProgramEntryHandler.KIND_TV_SERIES,
			new ProgramEntryHandler(hydrator, TVSeries::new, programs, lifecycle)
		);

		registrar.handler(
			KIND_SITEMAP_INDEX_MOVIES,
			new SitemapIndexEntryHandler(
				KIND_SITEMAP_MOVIES,
				SitemapIndexEntryHandler.withQueryParameter(SITEMAP_TYPE, SITEMAP_TYPE_MOVIES),
				Requests::of
			)
		);
		registrar.handler(
			KIND_SITEMAP_INDEX_TVSERIES,
			new SitemapIndexEntryHandler(
				KIND_SITEMAP_TVSERIES,
				SitemapIndexEntryHandler.withQueryParameter(SITEMAP_TYPE, SITEMAP_TYPE_TVSERIES),
				Requests::of
			)
		);
		registrar.handler(
			KIND_SITEMAP_MOVIES,
			new SitemapEntryHandler(ProgramEntryHandler.KIND_MOVIE, Requests::of)
		);
		registrar.handler(
			KIND_SITEMAP_TVSERIES,
			new SitemapEntryHandler(ProgramEntryHandler.KIND_TV_SERIES, Requests::of)
		);

		registrar.seed(KIND_SITEMAP_INDEX_MOVIES, URI_SITEMAP_INDEX);
		registrar.seed(KIND_SITEMAP_INDEX_TVSERIES, URI_SITEMAP_INDEX);
	}

	@Override
	public String name() {
		return "oneplay";
	}

	@Override
	public String title() {
		return "Oneplay";
	}
}
