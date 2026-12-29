package sune.app.mediadown.index.plugin.tvprimadoma;

import java.net.URI;
import java.util.List;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.HtmlListing;
import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.Common;

/** Primadoma.tv, programs of its programs page. */
public final class TvPrimaDomaWebsite implements Website {

	static final String KIND_PROGRAMS = "programs";

	static final URI URI_PROGRAMS = Net.uri("https://primadoma.tv/porady");
	static final String SELECTOR_PROGRAMS = ".container .row .col > article > a";

	private final TvPrimaDomaHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public TvPrimaDomaWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new TvPrimaDomaHydrator(normalizer);
		this.programs = programs;
		this.episodes = episodes;
	}

	static List<URI> programs(Document page) {
		return HtmlListing.links(SELECTOR_PROGRAMS).apply(page);
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			ProgramEntryHandler.KIND_TV_SERIES,
			new ProgramEntryHandler(
				hydrator, TVSeries::new, programs, ProgramEntryHandler.KIND_EPISODES
			)
		);
		registrar.handler(
			ProgramEntryHandler.KIND_EPISODES,
			new EpisodesEntryHandler(
				new TvPrimaDomaEpisodeLister(episodes::programsOf), programs, episodes
			)
		);
		registrar.handler(
			KIND_PROGRAMS,
			new ListingEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new HtmlListing(Requests::of, TvPrimaDomaWebsite::programs)
			)
		);
		registrar.seed(KIND_PROGRAMS, URI_PROGRAMS);
	}

	@Override
	public String name() {
		return "tvprimadoma";
	}

	@Override
	public String title() {
		return "Primadoma.tv";
	}
}
