package sune.app.mediadown.index.plugin.jojplay;

import java.net.URI;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.plugin.jojplay.JojPlayLister.Kind;
import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.tracking.TrackedEntryEvent;
import sune.app.mediadown.index.tracking.TrackedEntryEvents;
import sune.app.mediadown.index.tracking.TrackedEntryRepository;
import sune.app.mediadown.index.util.Common;

/** JOJ Play, the published series and the movies listed from its Firestore database. */
public final class JojPlayWebsite implements Website {

	static final String NAME = "jojplay";

	static final String KIND_SERIES = "listing_series";
	static final String KIND_MOVIES = "listing_movies";

	// Only the identities of the listings, the database is read, not the pages
	static final URI URI_SERIES = Net.uri("https://play.joj.sk/series");
	static final URI URI_MOVIES = Net.uri("https://play.joj.sk/videos");

	private final JojPlayHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;
	private final TrackedEntryRepository entries;
	private final TrackedEntryEvents events;

	// Allow to create an instance when registering the engine
	public JojPlayWebsite(
		Common common,
		Normalizer normalizer,
		ProgramRepository programs,
		EpisodeRepository episodes,
		TrackedEntryRepository entries,
		TrackedEntryEvents events
	) {
		// Cached for all programs, so not part of a program's snapshot
		JojPlayTags tags = new JojPlayTags(Firestore.api((uri) -> Requests.of(uri).archive(false)));
		this.hydrator = new JojPlayHydrator(common, normalizer, Firestore.documents(Requests::of), tags);
		this.programs = programs;
		this.episodes = episodes;
		this.entries = entries;
		this.events = events;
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
				new JojPlayEpisodeLister(Requests::of, (tags) -> programs.activeSeriesByExtra(NAME, "ids.tagId", tags)),
				programs, episodes
			)
		);
		registrar.handler(ProgramEntryHandler.KIND_MOVIE, new ProgramEntryHandler(hydrator, Movie::new, programs));
		registrar.handler(
			KIND_SERIES,
			new ListingEntryHandler(ProgramEntryHandler.KIND_TV_SERIES, new JojPlayLister(Kind.SERIES, Requests::of))
		);
		registrar.handler(
			KIND_MOVIES,
			new ListingEntryHandler(ProgramEntryHandler.KIND_MOVIE, new JojPlayLister(Kind.MOVIES, Requests::of))
		);
		events.add(TrackedEntryEvent.DEACTIVATED, new JojPlayHandover(programs, episodes, entries)::deactivated);
		registrar.seed(KIND_SERIES, URI_SERIES);
		registrar.seed(KIND_MOVIES, URI_MOVIES);
	}

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public String title() {
		return "JOJ Play";
	}
}
