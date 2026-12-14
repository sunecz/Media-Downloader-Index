package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;
import java.util.List;

import org.jsoup.nodes.Document;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.HtmlListing;
import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.Common;

/** TV Barrandov, programs of its programs page. */
public final class TvBarrandovWebsite implements Website {

	static final String KIND_PROGRAMS = "programs";

	static final URI URI_PROGRAMS = Net.uri("https://barrandov.tv/porady/");

	static final String SELECTOR_PROGRAM = ".shows-page__grid a[href]";

	private final TvBarrandovHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public TvBarrandovWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new TvBarrandovHydrator(normalizer);
		this.programs = programs;
		this.episodes = episodes;
	}

	static List<URI> programs(Document page) {
		return HtmlListing.links(SELECTOR_PROGRAM).apply(page);
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			ProgramEntryHandler.KIND_TV_SERIES,
			new ProgramEntryHandler(hydrator, TVSeries::new, programs)
		);
		registrar.handler(
			KIND_PROGRAMS,
			new ListingEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new HtmlListing(Requests::of, TvBarrandovWebsite::programs)
			)
		);
		registrar.seed(KIND_PROGRAMS, URI_PROGRAMS);
		// The episodes are one list of the channel for all the programs
		registrar.handler(
			ProgramEntryHandler.KIND_EPISODES,
			new TvBarrandovEpisodesHandler(new YouTubeChannel(Requests::youtube), programs, episodes)
		);
		registrar.seed(ProgramEntryHandler.KIND_EPISODES, URI_PROGRAMS);
	}

	@Override
	public String name() {
		return "tvbarrandov";
	}

	@Override
	public String title() {
		return "TV Barrandov";
	}
}
