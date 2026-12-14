package sune.app.mediadown.index.plugin.markizaplus;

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

/** TV Markíza (the archive of its programs), programs of its programs page. */
public final class MarkizaPlusWebsite implements Website {

	static final String KIND_PROGRAMS = "programs";

	static final URI URI_PROGRAMS = Net.uri("https://www.markiza.sk/relacie");
	static final String SELECTOR_PROGRAMS = ":not(.tab-content) > .c-show-wrapper > .c-show";

	private final MarkizaPlusHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public MarkizaPlusWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new MarkizaPlusHydrator(normalizer);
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
				MarkizaPlusEpisodeLister.of(Requests::of), programs, episodes
			)
		);
		registrar.handler(
			KIND_PROGRAMS,
			new ListingEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new HtmlListing(Requests::of, MarkizaPlusWebsite::programs)
			)
		);
		registrar.seed(KIND_PROGRAMS, URI_PROGRAMS);
	}

	@Override
	public String name() {
		return "markizaplus";
	}

	@Override
	public String title() {
		return "TV Markíza";
	}
}
