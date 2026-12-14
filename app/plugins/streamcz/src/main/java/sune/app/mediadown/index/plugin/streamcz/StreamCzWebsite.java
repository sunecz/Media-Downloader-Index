package sune.app.mediadown.index.plugin.streamcz;

import java.net.URI;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.Common;

/** Stream.cz, the shows of all its categories, listed through its API. */
public final class StreamCzWebsite implements Website {

	static final String KIND_SHOWS = "shows";

	static final URI URI_SHOWS = Net.uri("https://www.stream.cz/videa/filmy");

	private final StreamCzHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public StreamCzWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new StreamCzHydrator(normalizer);
		this.programs = programs;
		this.episodes = episodes;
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
				new StreamCzEpisodeLister(Requests::of), programs, episodes
			)
		);
		registrar.handler(
			KIND_SHOWS,
			new ListingEntryHandler(ProgramEntryHandler.KIND_TV_SERIES, new StreamCzLister(Requests::of))
		);
		registrar.seed(KIND_SHOWS, URI_SHOWS);
	}

	@Override
	public String name() {
		return "streamcz";
	}

	@Override
	public String title() {
		return "Stream.cz";
	}
}
