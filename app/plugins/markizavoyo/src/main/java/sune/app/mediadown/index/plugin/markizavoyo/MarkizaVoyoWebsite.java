package sune.app.mediadown.index.plugin.markizavoyo;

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

/** Markíza Voyo, movies and series listed flat from the show sitemaps of its index. */
public final class MarkizaVoyoWebsite implements Website {

	static final String KIND_SITEMAP_INDEX = "sitemap_index_show";

	static final URI URI_SITEMAP_INDEX = Net.uri("https://voyo.markiza.sk/api/v1/sitemap-index");

	static final String SITEMAP_TYPE = "type";
	static final String SITEMAP_TYPE_SHOW = "show";

	// The sitemaps list films, series, kids' programmes, shows and sport, e.g. /filmy/viacdielne-filmy/4267-janosik,
	// and the collections (franchise sets), e.g. /filmy/kolekcie/6169-rambo-kolekcia, which are not programs
	static final Pattern PROGRAM_PATH = Pattern.compile(
		"^/(?:filmy|serialy|pre-deti|relacie|sport)(?:/(?!kolekcie/)[^/]+)?/\\d+-[^/]+$"
	);

	private final MarkizaVoyoLinkedDataHydrator hydrator;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;

	// Allow to create an instance when registering the engine
	public MarkizaVoyoWebsite(Common common, Normalizer normalizer, ProgramRepository programs, EpisodeRepository episodes) {
		this.hydrator = new MarkizaVoyoLinkedDataHydrator(common, normalizer);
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
				new MarkizaVoyoEpisodeLister(Requests::of), programs, episodes
			)
		);
		registrar.handler(
			KIND_SITEMAP_INDEX,
			new FlatSitemapIndexEntryHandler(
				ProgramEntryHandler.KIND_PROGRAM,
				SitemapIndexEntryHandler.withQueryParameter(SITEMAP_TYPE, SITEMAP_TYPE_SHOW),
				(uri) -> PROGRAM_PATH.matcher(uri.getPath()).matches(),
				Requests::of
			)
		);
		registrar.seed(KIND_SITEMAP_INDEX, URI_SITEMAP_INDEX);
	}

	@Override
	public String name() {
		return "markizavoyo";
	}

	@Override
	public String title() {
		return "Markíza Voyo";
	}
}
