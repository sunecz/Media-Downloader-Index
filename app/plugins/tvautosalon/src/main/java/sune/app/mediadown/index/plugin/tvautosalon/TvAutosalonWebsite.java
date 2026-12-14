package sune.app.mediadown.index.plugin.tvautosalon;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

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

/** Autosalon.tv, programs of the first menu of its home page, each with a link titled "Epizody". */
public final class TvAutosalonWebsite implements Website {

	static final String KIND_PROGRAMS = "programs";

	static final URI URI_HOME = Net.uri("https://autosalon.tv/");

	// A program's header in the menu, followed by its links up to a divider
	static final String SELECTOR_PROGRAMS
		= "#ms-navbar > .navbar-nav > .nav-item:first-child > .dropdown-menu > li.dropdown-header";
	static final String CLASS_DIVIDER = "dropdown-divider";
	static final String LINK_EPISODES = "epizody";

	// Not a program
	private static final Set<String> IGNORED = Set.of("/experti");

	private final TvAutosalonHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public TvAutosalonWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new TvAutosalonHydrator(normalizer);
		this.programs = programs;
		this.episodes = episodes;
	}

	static List<URI> programs(Document page) {
		List<URI> uris = new ArrayList<>();

		for(Element header : page.select(SELECTOR_PROGRAMS)) {
			for(Element item = header.nextElementSibling();
					item != null && !item.hasClass(CLASS_DIVIDER);
					item = item.nextElementSibling()) {
				Element link = item.selectFirst("a");

				if(link == null || IGNORED.contains(link.attr("href"))
						|| !item.text().equalsIgnoreCase(LINK_EPISODES)) {
					continue;
				}

				URI uri = HtmlListing.href(link);

				if(uri != null) {
					uris.add(uri);
				}
			}
		}

		return uris;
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
				new TvAutosalonEpisodeLister(), programs, episodes
			)
		);
		registrar.handler(
			KIND_PROGRAMS,
			new ListingEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new HtmlListing(Requests::of, TvAutosalonWebsite::programs)
			)
		);
		registrar.seed(KIND_PROGRAMS, URI_HOME);
	}

	@Override
	public String name() {
		return "tvautosalon";
	}

	@Override
	public String title() {
		return "Autosalon.tv";
	}
}
