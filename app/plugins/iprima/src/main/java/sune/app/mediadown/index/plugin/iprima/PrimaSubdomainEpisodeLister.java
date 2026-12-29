package sune.app.mediadown.index.plugin.iprima;

import java.net.URI;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.util.EpisodeNumbers;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/** Lists a series from the "load more" list of its page, bonus lists excluded. */
final class PrimaSubdomainEpisodeLister implements EpisodeLister {

	static final int PAGE_SIZE = 100;

	// cnn has a carousel, the others a button
	private static final String SELECTOR_LIST = "[data-next-link^=/snippet/episode/], [data-api-url^=/snippet/episode/]";
	private static final String PLACEHOLDER = "/limit/offset/";

	private static final ZoneId ZONE = ZoneId.of("Europe/Prague");
	private static final Pattern DURATION = Pattern.compile("(?<![\\d:])(?:(\\d{1,2}):)?(\\d{1,3}):(\\d{2})(?![\\d:])");
	private static final Pattern DATE = Pattern.compile("(?<!\\d)(\\d{1,2})\\.\\s*(\\d{1,2})\\.\\s*(\\d{4})(?!\\d)");

	private final Pages pages;
	private final Predicate<TVSeries> covered;

	PrimaSubdomainEpisodeLister(Function<URI, Request.Builder> requests, Predicate<TVSeries> covered) {
		this(pages(requests), covered, null);
	}

	private PrimaSubdomainEpisodeLister(Pages pages, Predicate<TVSeries> covered, Void unused) {
		this.pages = Objects.requireNonNull(pages);
		this.covered = Objects.requireNonNull(covered);
	}

	static PrimaSubdomainEpisodeLister of(Pages pages, Predicate<TVSeries> covered) {
		return new PrimaSubdomainEpisodeLister(pages, covered, null);
	}

	@FunctionalInterface
	interface Pages {

		Document get(URI uri) throws Exception;
	}

	private static Pages pages(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (uri) -> {
			try(Response.OfStream response = Web.requestStream(requests.apply(uri).GET())) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, uri);
				}

				return HTML.from(response);
			}
		};
	}

	@Override
	public Page page(TVSeries program, JSONCollection position) throws Exception {
		String list;
		int offset = 0;

		if(position == null) {
			if(covered.test(program)) {
				return new Page(List.of(), null, true);
			}

			Element element = pages.get(program.uri()).selectFirst(SELECTOR_LIST);

			if(element == null) {
				return new Page(List.of(), null, true);
			}

			list = element.hasAttr("data-next-link") ? element.attr("data-next-link") : element.attr("data-api-url");
		} else {
			list = position.getString("list");
			offset = position.getInt("offset");
		}

		URI uri = program.uri().resolve(list.replace(PLACEHOLDER, "/" + PAGE_SIZE + "/" + offset + "/"));
		var cards = pages.get(uri).select("article");
		List<Episode> episodes = new ArrayList<>();

		for(Element card : cards) {
			Episode episode = episode(program.uri(), card);

			if(episode != null) {
				episodes.add(episode);
			}
		}

		JSONCollection next = null;

		if(cards.size() >= PAGE_SIZE) {
			next = JSONCollection.empty();
			next.set("list", list);
			next.set("offset", offset + PAGE_SIZE);
		}

		return new Page(episodes, next);
	}

	/** @return {@code null} for a card without a titled link */
	static Episode episode(URI program, Element card) {
		Element link = card.selectFirst("h3 a[href], h4 a[href]");

		if(link == null) {
			return null;
		}

		Episode episode = new Episode();
		episode.uri(program.resolve(link.attr("href")));
		String title = link.text().strip();
		episode.title(title);
		episode.number(EpisodeNumbers.number(title));

		Element image = card.selectFirst("img[src]");

		if(image != null) {
			episode.image(Net.uri(image.attr("src")));
		}

		// Below the title or over the image
		String info = card.select(".video-length-time, h3 ~ div, h4 ~ span").text();
		episode.duration(duration(info));
		episode.datePublished(date(info));
		return episode;
	}

	private static Duration duration(String text) {
		Matcher matcher = DURATION.matcher(text);

		if(!matcher.find()) {
			return null;
		}

		long hours = matcher.group(1) != null ? Long.parseLong(matcher.group(1)) : 0L;
		Duration duration = Duration.ofHours(hours)
			.plusMinutes(Long.parseLong(matcher.group(2)))
			.plusSeconds(Long.parseLong(matcher.group(3)));
		return duration.isZero() ? null : duration;
	}

	private static OffsetDateTime date(String text) {
		Matcher matcher = DATE.matcher(text);

		if(!matcher.find()) {
			return null;
		}

		try {
			return LocalDate.of(
				Integer.parseInt(matcher.group(3)), Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(1))
			).atStartOfDay(ZONE).toOffsetDateTime();
		} catch(DateTimeException ex) {
			return null;
		}
	}
}
