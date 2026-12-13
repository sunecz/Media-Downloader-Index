package sune.app.mediadown.index.plugin.markizaplus;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.util.EpisodeNumbers;

/**
 * Lists the episodes of the video pages of a program. A page shows the first articles and loads the
 * following ones by an offset, newest first. Articles of another website are skipped.
 */
final class MarkizaPlusEpisodeLister implements EpisodeLister {
	
	static final List<String> PATHS = List.of("videa/cele-epizody", "videa/cele-dily");
	
	private static final Pattern CONTENT = Pattern.compile("[?&]content=(\\d+)");
	private static final String BUTTON = ".js-article-load-more .c-button[data-href]";
	private static final String ARTICLE = "article.c-article";
	private static final int MAX_PAGES = 200;
	
	/** Returns {@code null} for a page that does not exist. */
	@FunctionalInterface
	interface Pages {
		
		Document get(URI uri) throws Exception;
	}
	
	private final Pages pages;
	private final List<String> paths;
	
	private MarkizaPlusEpisodeLister(Pages pages, List<String> paths) {
		this.pages = Objects.requireNonNull(pages);
		this.paths = List.copyOf(paths);
	}
	
	/** @param requests the request of a URI, e.g. with a proxy */
	static MarkizaPlusEpisodeLister of(Function<URI, Request.Builder> requests) {
		return new MarkizaPlusEpisodeLister(new HtmlPages(requests)::getIfExists, PATHS);
	}
	
	/** Lists from the given pages instead of the network, for tests. */
	static MarkizaPlusEpisodeLister of(Pages pages, List<String> paths) {
		return new MarkizaPlusEpisodeLister(pages, paths);
	}
	
	private static URI next(URI template, int offset) {
		Matcher matcher = CONTENT.matcher(template.getRawQuery() != null ? "?" + template.getRawQuery() : "");
		matcher.find();
		return Net.uri(
			template.getScheme() + "://" + template.getRawAuthority() + template.getRawPath()
				+ "?page=0&offset=" + offset + "&content=" + matcher.group(1)
		);
	}
	
	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		Map<URI, Episode> episodes = new LinkedHashMap<>();
		
		for(String path : paths) {
			URI page = Net.uri(Net.uriConcat(program.uri().toString(), path));
			Document document = pages.get(page);
			
			if(document == null) {
				continue;
			}
			
			boolean more = collect(document, page, episodes, mode, known);
			Element button = document.selectFirst(BUTTON);
			
			if(!more || button == null || !CONTENT.matcher(button.attr("data-href")).find()) {
				continue;
			}
			
			URI template = Net.uri(button.absUrl("data-href"));
			int offset = 0;
			
			for(int number = 2; more; ++number) {
				if(number > MAX_PAGES) {
					throw new IllegalStateException("Too many pages of " + page);
				}
				
				Document next = pages.get(next(template, offset));
				int size = next != null ? next.select(ARTICLE).size() : 0;
				
				if(size == 0) {
					break;
				}
				
				more = collect(next, page, episodes, mode, known);
				offset += size;
			}
		}
		
		return new Listing(List.copyOf(episodes.values()), mode == Mode.FULL);
	}
	
	// Returns whether to continue to the older ones
	private boolean collect(Document document, URI page, Map<URI, Episode> episodes, Mode mode, Set<URI> known) {
		boolean newOnes = false, any = false;
		
		for(Element article : document.select(ARTICLE)) {
			Episode episode = episode(article, page);
			
			if(episode == null) {
				continue;
			}
			
			any = true;
			newOnes |= !known.contains(episode.uri());
			episodes.putIfAbsent(episode.uri(), episode);
		}
		
		return mode == Mode.FULL || newOnes || !any;
	}

	static Episode episode(Element article, URI page) {
		Element link = article.selectFirst(".title a[href]");
		URI uri = HtmlListing.href(link != null ? link : article.selectFirst("a.img[href]"));
		
		// An article of another website
		if(uri == null || !Objects.equals(uri.getHost(), page.getHost())) {
			return null;
		}
		
		String title = link != null ? link.text().strip() : article.attr("data-tracking-tile-name").strip();
		Episode episode = new Episode();
		episode.uri(uri);
		episode.title(title.isEmpty() ? null : title);
		episode.number(EpisodeNumbers.number(title));
		episode.availability(EpisodeAvailability.FREE);
		
		Element image = article.selectFirst("img");
		String src = image == null ? "" : image.hasAttr("data-src") ? image.absUrl("data-src") : image.absUrl("src");
		
		if(!src.isBlank()) {
			episode.image(Net.uri(src));
		}
		
		episode.duration(duration(article.selectFirst("time.duration")));
		episode.datePublished(date(article.selectFirst("time.date")));
		String id = article.attr("data-tracking-tile-id");
		
		if(!id.isBlank()) {
			episode.extra().set("id", id);
		}
		
		return episode;
	}
	
	// E.g. "PT 01H 45M 27S"
	static Duration duration(Element time) {
		if(time == null) {
			return null;
		}
		
		try {
			return Duration.parse(time.attr("datetime").replaceAll("\\s+", ""));
		} catch(DateTimeParseException ex) {
			return null;
		}
	}
	
	// The website gives only the day
	static OffsetDateTime date(Element time) {
		if(time == null) {
			return null;
		}
		
		try {
			return LocalDate.parse(time.attr("datetime")).atStartOfDay().atOffset(ZoneOffset.UTC);
		} catch(DateTimeParseException ex) {
			return null;
		}
	}
}
