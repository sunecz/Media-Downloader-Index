package sune.app.mediadown.index.plugin.ceskatelevize;

import java.net.URI;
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

/** Česká televize, programs of all the programme sitemaps of its index, movies and series mixed. */
public final class CeskaTelevizeWebsite implements Website {

	static final String KIND_SITEMAP_INDEX = "sitemap_index_programme";

	static final URI URI_SITEMAP_INDEX = Net.uri("https://www.ceskatelevize.cz/ivysilani/sitemap/sitemap.xml");
	static final Pattern SITEMAP_FILE_NAME = Pattern.compile("^sitemap_programme_\\d+\\.xml$");
	static final Pattern PROGRAM_URL = Pattern.compile("^https://www\\.ceskatelevize\\.cz/porady/[^/]+/$");

	private final CeskaTelevizeLinkedDataHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public CeskaTelevizeWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new CeskaTelevizeLinkedDataHydrator(common, normalizer);
		this.programs = programs;
		this.episodes = episodes;
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			ProgramEntryHandler.KIND_PROGRAM,
			new ProgramEntryHandler(
				hydrator, programs, ProgramEntryHandler.Lifecycle.DEFAULT, ProgramEntryHandler.KIND_EPISODES
			)
		);
		registrar.handler(
			ProgramEntryHandler.KIND_EPISODES,
			new EpisodesEntryHandler(
				new CeskaTelevizeEpisodeLister(Requests::of), programs, episodes
			)
		);
		registrar.handler(
			KIND_SITEMAP_INDEX,
			new FlatSitemapIndexEntryHandler(
				ProgramEntryHandler.KIND_PROGRAM,
				SitemapIndexEntryHandler.withFileName(SITEMAP_FILE_NAME),
				(uri) -> PROGRAM_URL.matcher(uri.toString()).matches(),
				Requests::of
			)
		);
		registrar.seed(KIND_SITEMAP_INDEX, URI_SITEMAP_INDEX);
	}

	@Override
	public String name() {
		return "ceskatelevize";
	}

	@Override
	public String title() {
		return "Česká televize";
	}
}
