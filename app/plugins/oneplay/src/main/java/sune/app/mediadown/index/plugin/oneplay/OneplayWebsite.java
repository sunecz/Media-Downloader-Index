package sune.app.mediadown.index.plugin.oneplay;

import java.net.URI;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.sitemap.FlatSitemapIndexEntryHandler;
import sune.app.mediadown.index.sitemap.SitemapIndexEntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.LinkedDataHydrator;

/** Oneplay, programs listed flat from the movie and show sitemaps of its index, seeded once per kind. */
public final class OneplayWebsite implements Website {

	static final String KIND_SITEMAP_INDEX_MOVIES = "sitemap_index_movie";
	static final String KIND_SITEMAP_INDEX_TVSERIES = "sitemap_index_tv_series";

	static final URI URI_SITEMAP_INDEX = Net.uri("https://www.oneplay.cz/api/v1/sitemap-index");

	// Query parameter of the index's sitemaps
	static final String SITEMAP_TYPE = "type";
	static final String SITEMAP_TYPE_MOVIES = "movie";
	static final String SITEMAP_TYPE_TVSERIES = "show";

	private final LinkedDataHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public OneplayWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new OneplayLinkedDataHydrator(common, normalizer);
		this.programs = programs;
		this.episodes = episodes;
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			ProgramEntryHandler.KIND_MOVIE,
			new ProgramEntryHandler(hydrator, Movie::new, programs)
		);
		registrar.handler(
			ProgramEntryHandler.KIND_TV_SERIES,
			new ProgramEntryHandler(
				hydrator, TVSeries::new, programs, ProgramEntryHandler.KIND_EPISODES
			)
		);
		registrar.handler(
			ProgramEntryHandler.KIND_EPISODES,
			new EpisodesEntryHandler(
				new OneplayEpisodeLister(Requests::of), programs, episodes
			)
		);

		registrar.handler(
			KIND_SITEMAP_INDEX_MOVIES,
			new FlatSitemapIndexEntryHandler(
				ProgramEntryHandler.KIND_MOVIE,
				SitemapIndexEntryHandler.withQueryParameter(SITEMAP_TYPE, SITEMAP_TYPE_MOVIES),
				Requests::of
			)
		);
		registrar.handler(
			KIND_SITEMAP_INDEX_TVSERIES,
			new FlatSitemapIndexEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				SitemapIndexEntryHandler.withQueryParameter(SITEMAP_TYPE, SITEMAP_TYPE_TVSERIES),
				Requests::of
			)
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
