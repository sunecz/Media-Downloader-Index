package sune.app.mediadown.index.plugin.novaplus;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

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

/** TV Nova, programs of its programs page, the channels and events it lists included. */
public final class NovaPlusWebsite implements Website {

	static final String KIND_PROGRAMS = "programs";

	static final URI URI_PROGRAMS = Net.uri("https://tv.nova.cz/porady");
	static final String SELECTOR_PROGRAMS = ":not(.tab-content) > .c-show-wrapper > .c-show";

	private final NovaPlusHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public NovaPlusWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new NovaPlusHydrator(normalizer);
		this.programs = programs;
		this.episodes = episodes;
	}

	// The page also lists the sister channels and campaigns, e.g. /action, which are not programs
	static final Pattern PROGRAM_PATH = Pattern.compile("^/porad/[^/]+$");

	static List<URI> programs(Document page) {
		return HtmlListing.links(SELECTOR_PROGRAMS).apply(page).stream()
			.filter((uri) -> uri.getPath() != null && PROGRAM_PATH.matcher(uri.getPath()).matches())
			.toList();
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
				NovaPlusEpisodeLister.of(Requests::of), programs, episodes
			)
		);
		registrar.handler(
			KIND_PROGRAMS,
			new ListingEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new HtmlListing(Requests::of, NovaPlusWebsite::programs)
			)
		);
		registrar.seed(KIND_PROGRAMS, URI_PROGRAMS);
	}

	@Override
	public String name() {
		return "novaplus";
	}

	@Override
	public String title() {
		return "TV Nova";
	}
}
