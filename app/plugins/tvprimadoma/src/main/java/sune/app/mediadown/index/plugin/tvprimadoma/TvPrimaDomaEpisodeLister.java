package sune.app.mediadown.index.plugin.tvprimadoma;

import java.net.URI;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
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
import sune.app.mediadown.index.util.CheckedFunction;
import sune.app.mediadown.index.util.EpisodeNumbers;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * The videos of a program, newest first, on its page and the pages {@code ?page=N} after it.
 * The first page also shows the most watched videos, which the pages list anyway.
 *
 * <p>Some videos are on the pages of two programs, mostly of a show and of Receptář, which gathers
 * the videos of others. An episode belongs to one program only, so a show takes it from Receptář and
 * otherwise the program that has it keeps it.</p>
 */
final class TvPrimaDomaEpisodeLister implements EpisodeLister {
	
	static final String SELECTOR_ROWS = ".head + section > .container > .row";
	static final String SELECTOR_EPISODES = ".col > article > a";
	static final String SELECTOR_PAGINATION = ".pagination-desktop a.page-link[href]";
	
	private static final Pattern VIDEO_ID = Pattern.compile("/video-(\\d+)-");
	private static final Pattern PAGE = Pattern.compile("[?&]page=(\\d+)");
	private static final Pattern DURATION = Pattern.compile("^(?:(\\d+):)?(\\d{1,2}):(\\d{2})$");
	// Both of its programs
	private static final Pattern GATHERING = Pattern.compile("-receptar-prima-napadu/?$");
	
	private final CheckedFunction<URI, Document> pages;
	private final Function<Collection<URI>, Map<URI, URI>> owners;
	
	/** @param owners the programs of the stored episodes */
	TvPrimaDomaEpisodeLister(Function<Collection<URI>, Map<URI, URI>> owners) {
		this(new HtmlPages(Requests::of)::get, owners);
	}
	
	TvPrimaDomaEpisodeLister(CheckedFunction<URI, Document> pages, Function<Collection<URI>, Map<URI, URI>> owners) {
		this.pages = Objects.requireNonNull(pages);
		this.owners = Objects.requireNonNull(owners);
	}
	
	@Override
	public boolean newestFirst() {
		return true;
	}
	
	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		int number = position != null ? position.getInt("page", 1) : 1;
		Document document = pages.apply(number == 1 ? program.uri() : Net.uri(program.uri() + "?page=" + number));
		int last = position != null ? position.getInt("last", 1) : lastPage(document);
		JSONCollection next = null;
		
		if(number < last) {
			next = JSONCollection.empty();
			next.set("page", number + 1);
			next.set("last", last);
		}
		
		return new Page(own(program.uri(), episodes(document)), next);
	}
	
	private List<Episode> own(URI program, List<Episode> episodes) {
		Map<URI, URI> current = owners.apply(episodes.stream().map(Episode::uri).toList());
		return episodes.stream().filter((episode) -> takes(program, current.get(episode.uri()))).toList();
	}
	
	private static boolean takes(URI program, URI owner) {
		return owner == null || owner.equals(program) || (gathers(owner) && !gathers(program));
	}
	
	private static boolean gathers(URI program) {
		return GATHERING.matcher(program.getPath()).find();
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
	
	private static List<Episode> episodes(Document document) {
		Map<URI, Episode> episodes = new LinkedHashMap<>();
		
		for(Element row : document.select(SELECTOR_ROWS)) {
			Element heading = row.selectFirst("h2");
			
			if(heading != null && heading.text().toLowerCase(Locale.ROOT).contains("nejsledovanější")) {
				continue;
			}
			
			for(Element link : row.select(SELECTOR_EPISODES)) {
				Episode episode = episode(link);
				
				if(episode != null) {
					episodes.putIfAbsent(episode.uri(), episode);
				}
			}
		}
		
		return List.copyOf(episodes.values());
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

		Matcher id = VIDEO_ID.matcher(uri.getPath());

		if(id.find()) {
			episode.extra().set("ids", JSONCollection.ofObject("id", id.group(1)));
		}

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
