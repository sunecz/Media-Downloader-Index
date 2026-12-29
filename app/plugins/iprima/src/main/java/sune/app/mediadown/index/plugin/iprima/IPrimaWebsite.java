package sune.app.mediadown.index.plugin.iprima;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.LinkedDataHydrator;

public final class IPrimaWebsite implements Website {

	private final LinkedDataHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;
	private final IPrima[] webs;

	// Allow to create an instance when registering the engine
	public IPrimaWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new IPrimaLinkedDataHydrator(common, normalizer);
		this.programs = programs;
		this.episodes = episodes;
		this.webs = new IPrima[] {
			new PrimaPlus(),
			new PrimaSubdomains(),
		};
	}

	@Override
	public void register(EntryRegistrar registrar) {
		// The programs of all the webs share the handlers, each web registers its listings
		registrar.handler(ProgramEntryHandler.KIND_MOVIE, new ProgramEntryHandler(hydrator, Movie::new, programs));
		registrar.handler(
			ProgramEntryHandler.KIND_TV_SERIES,
			new ProgramEntryHandler(
				hydrator, TVSeries::new, programs, ProgramEntryHandler.KIND_EPISODES
			)
		);
		registrar.handler(
			ProgramEntryHandler.KIND_EPISODES,
			new EpisodesEntryHandler(
				new PrimaPlusEpisodes(
					new PrimaPlusEpisodeLister(Requests::of),
					new PrimaSubdomainEpisodeLister(Requests::of, this::covered)
				),
				programs, episodes
			)
		);

		for(IPrima web : webs) {
			web.register(registrar);
		}
	}

	/** Whether the main site lists the series' episodes. */
	private boolean covered(TVSeries series) {
		return programs.hasSeriesWithEpisodes(
			name(), "https://" + PrimaPlusEpisodes.HOST + "/", PrimaPlusEpisodes.mainUri(series.uri()), series.title()
		);
	}

	@Override
	public String name() {
		return "iprima";
	}

	@Override
	public String title() {
		return "iPrima";
	}

	static interface IPrima {

		/** Registers the web's listings (e.g. sitemaps) and their handlers. */
		void register(EntryRegistrar registrar);
	}
}
