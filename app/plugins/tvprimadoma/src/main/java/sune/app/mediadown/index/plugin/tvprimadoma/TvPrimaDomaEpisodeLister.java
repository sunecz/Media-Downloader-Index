package sune.app.mediadown.index.plugin.tvprimadoma;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.listing.HtmlListing;
import sune.app.mediadown.index.listing.HtmlPages;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.util.CheckedFunction;
import sune.app.mediadown.index.util.EpisodeNumbers;

/**
 * The videos of a program, newest first, on its page and the pages {@code ?page=N} after it.
 * The first page also shows the most watched videos, which the pages list anyway.
 */
final class TvPrimaDomaEpisodeLister implements EpisodeLister {
	
	static final String SELECTOR_ROWS = ".head + section > .container > .row";
	static final String SELECTOR_EPISODES = ".col > article > a";
	static final String SELECTOR_PAGINATION = ".pagination-desktop a.page-link[href]";
	
	private static final Pattern PAGE = Pattern.compile("[?&]page=(\\d+)");
	private static final Pattern DURATION = Pattern.compile("^(?:(\\d+):)?(\\d{1,2}):(\\d{2})$");
	private static final int MAX_PAGES = 500;
	
	private final CheckedFunction<URI, Document> pages;
	
	TvPrimaDomaEpisodeLister() {
		this(new HtmlPages(Requests::of)::get);
	}
	
	TvPrimaDomaEpisodeLister(CheckedFunction<URI, Document> pages) {
		this.pages = Objects.requireNonNull(pages);
	}
	
	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		Map<URI, Episode> episodes = new LinkedHashMap<>();
		Document document = pages.apply(program.uri());
		boolean more = collect(document, episodes, mode, known);
		int last = lastPage(document);
		
		for(int page = 2; more && page <= last; ++page) {
			if(page > MAX_PAGES) {
				throw new IllegalStateException("Too many pages of " + program.uri());
			}
			
			more = collect(
				pages.apply(Net.uri(program.uri() + "?page=" + page)), episodes, mode, known
			);
		}
		
		return new Listing(List.copyOf(episodes.values()), mode == Mode.FULL);
	}
	
	static int lastPage(Document document) {
		int last = 1;
		
		for(Element link : document.select(SELECTOR_PAGINATION)) {
			Matcher matcher = PAGE.matcher(link.attr("href"));
			
			if(matcher.find()) {
				last = Math.max(last, Integer.parseInt(matcher.group(1)));
			}
		}
		
		return last;
	}
	
	// Returns whether to continue to the older ones
	private static boolean collect(Document document, Map<URI, Episode> episodes, Mode mode, Set<URI> known) {
		boolean newOnes = false, any = false;
		
		for(Element row : document.select(SELECTOR_ROWS)) {
			Element heading = row.selectFirst("h2");
			
			if(heading != null && heading.text().toLowerCase(Locale.ROOT).contains("nejsledovanější")) {
				continue;
			}
			
			for(Element link : row.select(SELECTOR_EPISODES)) {
				Episode episode = episode(link);
				
				if(episode == null) {
					continue;
				}
				
				any = true;
				newOnes |= !known.contains(episode.uri());
				episodes.putIfAbsent(episode.uri(), episode);
			}
		}
		
		return mode == Mode.FULL || newOnes || !any;
	}
	
	static Episode episode(Element link) {
		URI uri = HtmlListing.href(link);
		Element heading = link.selectFirst("h3");
		
		if(uri == null || heading == null || heading.text().isBlank()) {
			return null;
		}
		
		String title = heading.text().strip();
		Episode episode = new Episode();
		episode.uri(uri);
		episode.title(title);
		episode.season(EpisodeNumbers.season(title));
		episode.number(EpisodeNumbers.number(title));
		episode.availability(EpisodeAvailability.FREE);
		
		Element image = link.selectFirst("img.img-fluid[src]");
		
		if(image != null && !image.absUrl("src").isBlank()) {
			episode.image(Net.uri(image.absUrl("src")));
		}
		
		Element timer = link.selectFirst(".timer");
		episode.duration(timer != null ? duration(timer.text().strip()) : null);
		return episode;
	}
	
	// E.g. "03:42", "1:02:10"
	static Duration duration(String text) {
		Matcher matcher = DURATION.matcher(text);
		
		if(!matcher.matches()) {
			return null;
		}
		
		long hours = matcher.group(1) != null ? Long.parseLong(matcher.group(1)) : 0;
		return Duration.ofHours(hours)
			.plusMinutes(Long.parseLong(matcher.group(2)))
			.plusSeconds(Long.parseLong(matcher.group(3)));
	}
}
