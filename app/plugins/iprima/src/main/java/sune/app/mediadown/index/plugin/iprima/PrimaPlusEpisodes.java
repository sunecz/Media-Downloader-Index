package sune.app.mediadown.index.plugin.iprima;

import java.net.URI;
import java.util.Objects;

import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/** Picks the lister by the series' host. */
final class PrimaPlusEpisodes implements EpisodeLister {

	static final String HOST = "www.iprima.cz";

	private final EpisodeLister main;
	private final EpisodeLister subdomain;

	PrimaPlusEpisodes(EpisodeLister main, EpisodeLister subdomain) {
		this.main = Objects.requireNonNull(main);
		this.subdomain = Objects.requireNonNull(subdomain);
	}

	/** @return where the main site would have the series */
	static URI mainUri(URI program) {
		String path = program.getPath().replaceAll("/+$", "");
		return URI.create("https://" + HOST + "/serialy" + path.substring(path.lastIndexOf('/')));
	}

	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		return (HOST.equals(program.uri().getHost()) ? main : subdomain).page(program, position);
	}
}
