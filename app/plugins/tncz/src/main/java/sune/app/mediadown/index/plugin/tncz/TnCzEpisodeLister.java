package sune.app.mediadown.index.plugin.tncz;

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
import java.util.function.Function;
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
import sune.app.mediadown.index.util.EpisodeNumbers;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * Lists the episodes of a program. Its page shows the first articles and loads the following ones by a
 * page number, newest first, until a page has no button to load more.
 */
final class TnCzEpisodeLister implements EpisodeLister {
	
	private static final Pattern PAGE_ARG = Pattern.compile("([?&]page=)\\d+");
	private static final String BUTTON = ".load-more > button[data-href]";
	private static final String ARTICLE = ".c-article-wrapper article.c-article";
	
	/** Returns {@code null} for a page that does not exist. */
	@FunctionalInterface
	interface Pages {
		
		Document get(URI uri) throws Exception;
	}
	
	private final Pages pages;
	
	private TnCzEpisodeLister(Pages pages) {
		this.pages = Objects.requireNonNull(pages);
	}
	
	/** @param requests the request of a URI, e.g. with a proxy */
	static TnCzEpisodeLister of(Function<URI, Request.Builder> requests) {
		return new TnCzEpisodeLister(new HtmlPages(requests)::getIfExists);
	}
	
	/** Lists from the given pages instead of the network, for tests. */
	static TnCzEpisodeLister ofPages(Pages pages) {
		return new TnCzEpisodeLister(pages);
	}
	
	@Override
	public boolean newestFirst() {
		return true;
	}
	
	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		boolean first = position == null;
		String template = first ? null : position.getString("template");
		int number = first ? 1 : position.getInt("page");
		Document document = pages.get(first
			? program.uri()
			: Net.uri(PAGE_ARG.matcher(template).replaceFirst("$1" + number)));
		
		if(document == null || (!first && document.select(ARTICLE).isEmpty())) {
			return new Page(List.of(), null);
		}
		
		Element button = document.selectFirst(BUTTON);
		
		// The button's link is the template, only its page number changes
		if(first && button != null && PAGE_ARG.matcher(button.attr("data-href")).find()) {
			template = Net.uri(button.absUrl("data-href")).toString();
		}
		
		JSONCollection next = null;
		
		// The last page has no button to load more
		if(button != null && template != null) {
			next = JSONCollection.empty();
			next.set("template", template);
			next.set("page", number + 1);
		}
		
		return new Page(episodes(document, program.uri()), next);
	}
	
	private static List<Episode> episodes(Document document, URI page) {
		Map<URI, Episode> episodes = new LinkedHashMap<>();
		
		for(Element article : document.select(ARTICLE)) {
			Episode episode = episode(article, page);
			
			if(episode != null) {
				episodes.putIfAbsent(episode.uri(), episode);
			}
		}
		
		return List.copyOf(episodes.values());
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
			episode.extra().set("ids", JSONCollection.ofObject("id", id));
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
