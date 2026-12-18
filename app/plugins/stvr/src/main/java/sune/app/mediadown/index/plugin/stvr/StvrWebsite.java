package sune.app.mediadown.index.plugin.stvr;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import sune.app.mediadown.index.Website;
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

/**
 * STVR, the programs of its television archive. The sitemaps list the episodes,
 * {@code /televizia/archiv/<show>/<episode>}, which are listed as their shows.
 */
public final class StvrWebsite implements Website {

	static final String KIND_SITEMAP_INDEX = "sitemap_index_archive";

	static final URI URI_SITEMAP_INDEX = Net.uri("https://www.stvr.sk/sitemap_index.xml");

	// The television archive's sitemaps, the radio archive and the other pages have their own
	static final Pattern SITEMAP_FILE_NAME = Pattern.compile("^sitemap_a510a(?:_\\d+)?\\.xml$");

	private static final Pattern EPISODE_PATH = Pattern.compile("^/televizia/archiv/(\\d+)/\\d+$");

	static final String HOST = "www.stvr.sk";

	private final StvrLinkedDataHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public StvrWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new StvrLinkedDataHydrator(common, normalizer);
		this.programs = programs;
		this.episodes = episodes;
	}

	/** @return the episode's show, {@code null} if it is not an episode URL */
	static URI show(URI episode) {
		if(!HOST.equalsIgnoreCase(episode.getHost()) || episode.getPath() == null) {
			return null;
		}

		Matcher matcher = EPISODE_PATH.matcher(episode.getPath());
		return matcher.matches() ? Net.uri("https://" + HOST + "/televizia/archiv/" + matcher.group(1)) : null;
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			ProgramEntryHandler.KIND_PROGRAM,
			new ProgramEntryHandler(
				hydrator, programs, ProgramEntryHandler.Lifecycle.DEFAULT, ProgramEntryHandler.KIND_EPISODES
			).replaceEpisodes(true)
		);
		registrar.handler(
			ProgramEntryHandler.KIND_EPISODES,
			new EpisodesEntryHandler(new StvrEpisodeLister(Requests::of), programs, episodes)
		);
		registrar.handler(
			KIND_SITEMAP_INDEX,
			FlatSitemapIndexEntryHandler.mapping(
				ProgramEntryHandler.KIND_PROGRAM,
				SitemapIndexEntryHandler.withFileName(SITEMAP_FILE_NAME),
				StvrWebsite::show,
				Requests::of
			)
		);
		registrar.seed(KIND_SITEMAP_INDEX, URI_SITEMAP_INDEX);
	}

	@Override
	public String name() {
		return "stvr";
	}

	@Override
	public String title() {
		return "STVR";
	}
}
