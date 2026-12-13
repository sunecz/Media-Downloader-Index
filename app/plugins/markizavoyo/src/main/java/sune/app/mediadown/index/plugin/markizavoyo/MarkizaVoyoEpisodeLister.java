package sune.app.mediadown.index.plugin.markizavoyo;

import java.net.URI;
import java.net.URLEncoder;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.listing.HtmlPages;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.util.CheckedFunction;
import sune.app.mediadown.index.util.EpisodeNumbers;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * Lists the episodes of a Voyo series season by season, as the website does: the detail of the program,
 * possibly after a redirect to its page of all episodes, names the seasons and each season's episodes
 * load from the API in pages of {@value #PAGE_SIZE}, oldest first (the API orders only so).
 * <p>
 * Voyo plays only for a signed-in user. The listing does not tell whether it needs a subscription,
 * so the episodes are marked as needing an account.
 */
final class MarkizaVoyoEpisodeLister implements EpisodeLister {

	static final String URL_API = "https://voyo.markiza.sk/api/v1/";
	static final String REFERER = "https://voyo.markiza.sk/";

	static final int PAGE_SIZE = 64;
	static final int MAX_PAGES = 100;

	static final String SELECTOR_SEASONS = "#episodesDropdown + .dropdown-menu .dropdown-item[data-season-id]";
	static final String SELECTOR_EPISODES = "article";
	static final String SELECTOR_LOAD_MORE = ".load-more";

	private final CheckedFunction<URI, String> api;
	private final CheckedFunction<URI, Document> pages;

	MarkizaVoyoEpisodeLister(Function<URI, Request.Builder> requests) {
		this(api(requests), new HtmlPages(requests)::get);
	}

	MarkizaVoyoEpisodeLister(CheckedFunction<URI, String> api, CheckedFunction<URI, Document> pages) {
		this.api = Objects.requireNonNull(api);
		this.pages = Objects.requireNonNull(pages);
	}

	private static CheckedFunction<URI, String> api(Function<URI, Request.Builder> requests) {
		Objects.requireNonNull(requests);

		return (uri) -> {
			Request request = requests.apply(uri)
				.header("Referer", REFERER)
				.header("X-Requested-With", "XMLHttpRequest")
				.GET();

			try(Response.OfStream response = Web.requestStream(request)) {
				int code = response.statusCode();

				if(code < 200 || code >= 300) {
					throw new HttpStatusException(code, uri);
				}

				return new String(response.stream().readAllBytes(), Shared.CHARSET);
			}
		};
	}

	static URI detailUri(URI program) {
		return Net.uri(URL_API + "page/detail-url?layout_parts%5B%5D=40-10&url=" + encode(program.toString()));
	}

	static URI contentUri(String showId, String seasonId, URI program, int offset) {
		return Net.uri(
			URL_API + "show/content?showId=" + encode(showId) + "&type=episodes&season=" + encode(seasonId)
				+ "&orderDirection=asc&offset=" + offset + "&count=" + PAGE_SIZE
				+ "&url=" + encode(program.getRawPath())
		);
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, Shared.CHARSET);
	}

	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		String showId = program.extra() != null ? program.extra().getString("ids.id") : null;

		if(showId == null) {
			return new Listing(List.of(), false);
		}

		Document detail = detail(program.uri());
		Map<URI, Episode> episodes = new LinkedHashMap<>();

		for(Element season : detail.select(SELECTOR_SEASONS)) {
			String seasonId = season.attr("data-season-id");
			Integer number = EpisodeNumbers.season(season.text());
			int offset = 0;

			for(int page = 0;; ++page, offset += PAGE_SIZE) {
				if(page >= MAX_PAGES) {
					throw new IllegalStateException("Too many pages of " + program.uri());
				}

				String content = api.apply(contentUri(showId, seasonId, program.uri(), offset));

				if(content.isBlank()) {
					break;
				}

				Document document = HTML.parse(content, Net.uri(URL_API));

				for(Element article : document.select(SELECTOR_EPISODES)) {
					Episode episode = episode(article, number);

					if(episode != null) {
						episodes.putIfAbsent(episode.uri(), episode);
					}
				}

				if(document.selectFirst(SELECTOR_LOAD_MORE) == null) {
					break;
				}
			}
		}

		return new Listing(List.copyOf(episodes.values()), true);
	}

	private Document detail(URI program) throws Exception {
		JSONCollection json = JSON.read(api.apply(detailUri(program)));
		String redirect = json.getString("data.redirect.url");

		if(redirect != null) {
			return pages.apply(Net.uri(redirect));
		}

		String content = json.getString("data.content.40-10");

		if(content == null) {
			throw new IllegalStateException("No detail of " + program);
		}

		return HTML.parse(content, program);
	}

	static Episode episode(Element article, Integer season) {
		Element link = article.selectFirst(".title > a[href]");

		if(link == null || link.text().isBlank() || link.absUrl("href").isBlank()) {
			return null;
		}

		String title = link.text().strip();
		Episode episode = new Episode();
		episode.uri(Net.uri(link.absUrl("href")));
		episode.title(title);
		episode.season(season);
		episode.number(EpisodeNumbers.number(title));

		String duration = article.attr("data-duration");

		if(duration.matches("\\d{1,6}") && Long.parseLong(duration) > 0) {
			episode.duration(Duration.ofSeconds(Long.parseLong(duration)));
		}

		Element image = article.selectFirst("img[data-src]");

		if(image != null && !image.absUrl("data-src").isBlank()) {
			episode.image(Net.uri(image.absUrl("data-src")));
		}

		episode.availability(EpisodeAvailability.ACCOUNT);

		String resource = article.attr("data-resource");

		if(resource.startsWith("episode.")) {
			episode.extra().set("ids", JSONCollection.ofObject("id", resource.substring("episode.".length())));
		}

		return episode;
	}
}
