package sune.app.mediadown.index.plugin.tvautosalon;

import java.net.URI;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * The episodes of the page of the program, listed by its seasons (the years), newest first. Each
 * season's page lists its episodes, further pages are {@code <season>/<page>}.
 */
final class TvAutosalonEpisodeLister implements EpisodeLister {
	
	static final String SELECTOR_SEASONS = "#main .cards-container-seasons .card-season:not(.more-link)";
	static final String SELECTOR_EPISODES = "#main .cards-container-episodes .card-episode-wrapper";
	static final String SELECTOR_PAGES = "#main .pagination > .page-item";
	
	// The seasons of the program are the years
	private static final Pattern SEASON = Pattern.compile("(?iu)^Sezóna\\s+(\\d{1,4})$");
	private static final Pattern TRAILING_NUMBER = Pattern.compile("^\\S.*?\\s(\\d{1,4})$");
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu");
	
	private final CheckedFunction<URI, Document> pages;
	
	TvAutosalonEpisodeLister() {
		this(new HtmlPages(Requests::of)::get);
	}
	
	TvAutosalonEpisodeLister(CheckedFunction<URI, Document> pages) {
		this.pages = Objects.requireNonNull(pages);
	}
	
	@Override
	public boolean newestFirst() {
		return true;
	}
	
	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		Document first = null;
		JSONCollection seasons;
		
		if(position == null) {
			first = pages.apply(program.uri());
			seasons = seasons(first, program.uri());
		} else {
			seasons = position.getCollection("seasons");
		}
		
		int index = position != null ? position.getInt("index") : 0;
		int number = position != null ? position.getInt("page", 1) : 1;
		JSONCollection season = seasons.getCollection(index);
		URI base = Net.uri(season.getString("uri"));
		Document document = first != null && base.equals(program.uri())
			? first
			: pages.apply(number == 1 ? base : Net.uri(base + "/" + number));
		List<Episode> episodes = episodes(document, season(season.getString("title")));
		
		if(hasNextPage(document)) {
			return new Page(episodes, position(seasons, index, number + 1));
		}
		
		return new Page(episodes, index + 1 < seasons.length() ? position(seasons, index + 1, 1) : null);
	}
	
	private static JSONCollection position(JSONCollection seasons, int index, int page) {
		JSONCollection position = JSONCollection.empty();
		position.set("seasons", seasons);
		position.set("index", index);
		position.set("page", page);
		return position;
	}
	
	private static JSONCollection seasons(Document document, URI program) {
		Map<URI, String> seasons = new LinkedHashMap<>();
		
		for(Element season : document.select(SELECTOR_SEASONS)) {
			URI uri = HtmlListing.href(season);
			Element title = season.selectFirst(".title");
			
			if(uri != null && title != null) {
				seasons.putIfAbsent(uri, title.text());
			}
		}
		
		// Without seasons, the page itself lists the episodes
		if(seasons.isEmpty()) {
			seasons.put(program, "");
		}
		
		JSONCollection array = JSONCollection.emptyArray();
		
		for(var season : seasons.entrySet()) {
			JSONCollection item = JSONCollection.empty();
			item.set("uri", season.getKey().toString());
			item.set("title", season.getValue());
			array.add(item);
		}
		
		return array;
	}
	
	// The last item, the link to the next page, is disabled on the last page
	static boolean hasNextPage(Document document) {
		List<Element> items = document.select(SELECTOR_PAGES);
		return !items.isEmpty() && !items.get(items.size() - 1).hasClass("disabled");
	}
	
	private static List<Episode> episodes(Document document, Integer season) {
		Map<URI, Episode> episodes = new LinkedHashMap<>();
		
		for(Element card : document.select(SELECTOR_EPISODES)) {
			Episode episode = episode(card, season);
			
			if(episode != null) {
				episodes.putIfAbsent(episode.uri(), episode);
			}
		}
		
		return List.copyOf(episodes.values());
	}
	
	static Episode episode(Element card, Integer season) {
		URI uri = HtmlListing.href(card);
		Element titleElement = card.selectFirst(".title");
		
		if(uri == null || titleElement == null) {
			return null;
		}
		
		Element date = titleElement.selectFirst("small");
		Element title = titleElement.clone();
		title.select("small").remove();
		String text = title.text().strip();
		
		Episode episode = new Episode();
		episode.uri(uri);
		episode.title(text.isEmpty() ? null : text);
		episode.season(season);
		episode.number(number(text));
		episode.availability(EpisodeAvailability.FREE);
		
		Element subtitle = card.selectFirst(".subtitle");
		
		if(subtitle != null && !subtitle.text().isBlank()) {
			episode.description(subtitle.text().strip());
		}
		
		Element image = card.selectFirst("img[src]");
		
		if(image != null && !image.absUrl("src").isBlank()) {
			episode.image(Net.uri(image.absUrl("src")));
		}
		
		episode.datePublished(date != null ? date(date.text().strip()) : null);
		return episode;
	}
	
	static Integer season(String title) {
		Matcher matcher = SEASON.matcher(title.strip());
		return matcher.matches() ? Integer.valueOf(matcher.group(1)) : null;
	}
	
	// "Autosalon 49", "Autosalon 49: Name" or "..., 3. díl"
	static Integer number(String title) {
		Integer number = EpisodeNumbers.number(title);
		
		if(number != null) {
			return number;
		}
		
		Matcher matcher = TRAILING_NUMBER.matcher(title);
		return matcher.matches() ? Integer.valueOf(matcher.group(1)) : null;
	}
	
	static OffsetDateTime date(String text) {
		try {
			return LocalDate.parse(text, DATE).atStartOfDay().atOffset(ZoneOffset.UTC);
		} catch(DateTimeParseException ex) {
			return null;
		}
	}
}
