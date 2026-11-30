package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.HtmlListing;
import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.util.Common;

/** TV Barrandov, programs of its programs page. */
public final class TvBarrandovWebsite implements Website {

	static final String KIND_PROGRAMS = "programs";

	static final URI URI_PROGRAMS = Net.uri("https://www.barrandov.tv/porady/");

	static final String SELECTOR_GRID = ".main > .section > .container > .grid > .col";
	static final String SELECTOR_PROGRAM = "a.show-box__container";

	private final TvBarrandovHydrator hydrator;
	private final ProgramRepository programs;

	// Allow to create an instance when registering the engine
	public TvBarrandovWebsite(Common common, Normalizer normalizer, ProgramRepository programs) {
		this.hydrator = new TvBarrandovHydrator(normalizer);
		this.programs = programs;
	}

	static List<URI> programs(Document page) {
		List<URI> uris = new ArrayList<>();

		for(Element item : page.select(SELECTOR_GRID)) {
			// The grid also has dividers, e.g. between the highlighted programs and the others
			if(item.selectFirst(".show-box") == null) {
				continue;
			}

			URI uri = HtmlListing.href(item.selectFirst(SELECTOR_PROGRAM));

			if(uri != null) {
				uris.add(uri);
			}
		}

		return uris;
	}

	@Override
	public void register(EntryRegistrar registrar) {
		registrar.handler(
			ProgramEntryHandler.KIND_TV_SERIES,
			new ProgramEntryHandler(hydrator, TVSeries::new, programs)
		);
		registrar.handler(
			KIND_PROGRAMS,
			new ListingEntryHandler(
				ProgramEntryHandler.KIND_TV_SERIES,
				new HtmlListing(Requests::of, TvBarrandovWebsite::programs)
			)
		);
		registrar.seed(KIND_PROGRAMS, URI_PROGRAMS);
	}

	@Override
	public String name() {
		return "tvbarrandov";
	}

	@Override
	public String title() {
		return "TV Barrandov";
	}
}
