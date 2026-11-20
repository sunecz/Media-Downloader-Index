package sune.app.mediadown.index.plugin.iprima;

import java.net.URI;
import java.util.List;

import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.plugin.iprima.IPrimaWebsite.IPrima;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;

/** Subdomains whose sitemaps lack the programs, read from their program lists. All are TV series. */
final class PrimaSubdomains implements IPrima {

	static final String KIND_PROGRAMS_PAGE = "programs_page";
	static final String KIND_PROGRAMS_SNIPPET = "programs_snippet";

	private static final List<URI> URIS_PAGE = List.of(
		Net.uri("https://cnn.iprima.cz/porady"),
		Net.uri("https://fresh.iprima.cz/porady"),
		Net.uri("https://zeny.iprima.cz/porady")
	);

	private static final List<URI> URIS_SNIPPET = List.of(
		Net.uri("https://zoom.iprima.cz/porady"),
		Net.uri("https://cool.iprima.cz/porady")
	);

	PrimaSubdomains() {
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			KIND_PROGRAMS_PAGE,
			new ProgramListEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new ProgramListEntryHandler.StaticPage()
			)
		);
		registrar.handler(
			KIND_PROGRAMS_SNIPPET,
			new ProgramListEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new ProgramListEntryHandler.Snippet()
			)
		);

		for(URI uri : URIS_PAGE) registrar.seed(KIND_PROGRAMS_PAGE, uri);
		for(URI uri : URIS_SNIPPET) registrar.seed(KIND_PROGRAMS_SNIPPET, uri);
	}
}
