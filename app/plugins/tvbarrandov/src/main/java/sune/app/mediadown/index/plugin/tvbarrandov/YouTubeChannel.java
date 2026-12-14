package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.plugin.tvbarrandov.ChannelVideos.Page;
import sune.app.mediadown.index.plugin.tvbarrandov.ChannelVideos.Video;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * The uploads of the Barrandov channel from the pages YouTube serves to anyone: the playlist page, then
 * its continuations. The layout is not documented, a page that does not look as expected fails.
 */
final class YouTubeChannel implements ChannelVideos.Source {

	static final URI URI_PLAYLIST = Net.uri("https://www.youtube.com/playlist?list=UUaNjtxSh2zHqFhKjOMOXzUQ");
	static final String URI_BROWSE = "https://www.youtube.com/youtubei/v1/browse?key=";

	private static final String MARKER_DATA = "var ytInitialData = ";
	private static final String END_DATA = ";</script>";
	private static final Pattern KEY = Pattern.compile("\"INNERTUBE_API_KEY\":\"([^\"]+)\"");
	private static final Pattern VERSION = Pattern.compile("\"INNERTUBE_CLIENT_VERSION\":\"([^\"]+)\"");

	private static final String PATH_FIRST = "contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content"
		+ ".sectionListRenderer.contents.0.itemSectionRenderer.contents";
	private static final String PATH_NEXT = "onResponseReceivedActions.0.appendContinuationItemsAction.continuationItems";
	private static final String PATH_DURATION = "contentImage.thumbnailViewModel.overlays.0"
		+ ".thumbnailBottomOverlayViewModel.badges.0.thumbnailBadgeViewModel.text";
	private static final String PATH_TOKEN = "continuationItemViewModel.continuationCommand.innertubeCommand"
		+ ".continuationCommand.token";
	private static final String TYPE_VIDEO = "LOCKUP_CONTENT_TYPE_VIDEO";

	private static final Pattern CLOCK = Pattern.compile("^(?:(\\d{1,3}):)?(\\d{1,2}):(\\d{2})$");

	private final Function<URI, Request.Builder> requests;
	private String key;
	private String version;

	YouTubeChannel(Function<URI, Request.Builder> requests) {
		this.requests = Objects.requireNonNull(requests);
	}

	private static String group(Pattern pattern, String text, String what) {
		Matcher matcher = pattern.matcher(text);

		if(!matcher.find()) {
			throw new IllegalStateException("Missing " + what + " in the playlist page");
		}

		return matcher.group(1);
	}

	/** @return the duration of e.g. {@code 5:29} or {@code 1:02:03}, {@code null} if not a duration */
	static Duration duration(String text) {
		if(text == null) {
			return null;
		}

		Matcher matcher = CLOCK.matcher(text.strip());

		if(!matcher.matches()) {
			return null;
		}

		long hours = matcher.group(1) == null ? 0L : Long.parseLong(matcher.group(1));
		return Duration.ofSeconds(hours * 3600L + Long.parseLong(matcher.group(2)) * 60L + Long.parseLong(matcher.group(3)));
	}

	/** @return the videos and the token of the next page, {@code null} if there is none */
	static Page page(JSONCollection items) {
		List<Video> videos = new ArrayList<>();
		String next = null;

		if(items != null) {
			for(JSONCollection item : items.collectionsIterable()) {
				JSONCollection lockup = item.getCollection("lockupViewModel");

				if(lockup != null) {
					String id = lockup.getString("contentId");
					String title = lockup.getString("metadata.lockupMetadataViewModel.title.content");

					if(id != null && title != null && TYPE_VIDEO.equals(lockup.getString("contentType"))) {
						videos.add(new Video(id, title, duration(lockup.getString(PATH_DURATION))));
					}
				}

				String token = item.getString(PATH_TOKEN);

				if(token != null && !token.isBlank()) {
					next = token;
				}
			}
		}

		return new Page(videos, next);
	}

	static JSONCollection data(String html) {
		int start = html.indexOf(MARKER_DATA);
		int end = start < 0 ? -1 : html.indexOf(END_DATA, start);

		if(end < 0) {
			throw new IllegalStateException("Missing the data of the playlist page");
		}

		return JSON.read(html.substring(start + MARKER_DATA.length(), end));
	}

	private static String body(String version, String token) {
		return JSONCollection.ofObject(
			"context", JSONCollection.ofObject(
				"client", JSONCollection.ofObject("clientName", "WEB", "clientVersion", version, "hl", "cs", "gl", "CZ")
			),
			"continuation", token
		).toString(true);
	}

	// A consent or a CAPTCHA page, or a limit is not a page of the channel
	private static void check(Response response, URI uri) throws Exception {
		String host = response.uri().getHost();
		String path = response.uri().getPath();

		if(host != null && host.startsWith("consent.") || path != null && path.startsWith("/sorry")) {
			throw new IllegalStateException("YouTube asks for a consent or a CAPTCHA: " + response.uri());
		}

		int code = response.statusCode();

		if(code < 200 || code >= 300) {
			throw new HttpStatusException(code, uri);
		}
	}

	private String text(Request request) throws Exception {
		try(Response.OfString response = Web.request(request)) {
			check(response, request.uri());
			return response.body();
		}
	}

	/** @return the first page of the playlist page, fails if there are no videos */
	static Page firstPage(String html) {
		Page page = page(data(html).getCollection(PATH_FIRST));

		if(page.videos().isEmpty()) {
			throw new IllegalStateException("No videos in the playlist page");
		}

		return page;
	}

	static Page nextPage(String json) {
		return page(JSON.read(json).getCollection(PATH_NEXT));
	}

	@Override
	public Page first() throws Exception {
		String html = text(requests.apply(URI_PLAYLIST).GET());
		Page page = firstPage(html);
		key = group(KEY, html, "the API key");
		version = group(VERSION, html, "the client version");
		return page;
	}

	@Override
	public Page next(String token) throws Exception {
		if(key == null) {
			throw new IllegalStateException("The first page is not loaded");
		}

		URI uri = Net.uri(URI_BROWSE + key);
		return nextPage(text(requests.apply(uri).POST(body(version, token), "application/json")));
	}
}
