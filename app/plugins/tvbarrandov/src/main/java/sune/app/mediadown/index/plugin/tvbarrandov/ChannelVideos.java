package sune.app.mediadown.index.plugin.tvbarrandov;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * The videos of the channel, newest first, shared by all the shows so the channel is paged once. Pages
 * are loaded on demand, paced and kept for a while. A failure pauses all requests for a while.
 */
final class ChannelVideos {

	static final Duration TTL = Duration.ofHours(12);
	static final Duration BLOCK = Duration.ofHours(1);
	static final Duration PAUSE_MIN = Duration.ofSeconds(3);
	static final Duration PAUSE_MAX = Duration.ofSeconds(5);
	static final int MAX_PAGES = 500;

	/** A source of pages in order, {@link #next} follows the last {@link #first}. */
	interface Source {

		Page first() throws Exception;

		Page next(String token) throws Exception;
	}

	record Video(String id, String title, Duration duration) {
	}

	/** @param next the token of the next page, {@code null} for the last one */
	record Page(List<Video> videos, String next) {

		Page {
			videos = List.copyOf(videos);
		}
	}

	private final Source source;
	private final Duration pauseMin;
	private final Duration pauseMax;
	private final Clock clock;

	private final List<Page> pages = new ArrayList<>();
	private Instant loadedAt;
	private Exception failure;
	private Instant failedAt;

	ChannelVideos(Source source, Duration pauseMin, Duration pauseMax, Clock clock) {
		this.source = Objects.requireNonNull(source);
		this.pauseMin = Objects.requireNonNull(pauseMin);
		this.pauseMax = Objects.requireNonNull(pauseMax);
		this.clock = Objects.requireNonNull(clock);
	}

	static ChannelVideos of(Source source) {
		return new ChannelVideos(source, PAUSE_MIN, PAUSE_MAX, Clock.systemUTC());
	}

	private void reset() {
		pages.clear();
		loadedAt = null;
	}

	private void pause() throws InterruptedException {
		long min = pauseMin.toMillis();
		long max = pauseMax.toMillis();

		if(max > 0) {
			Thread.sleep(max > min ? ThreadLocalRandom.current().nextLong(min, max + 1) : max);
		}
	}

	/** @return the page at the index, {@code null} if there is none */
	private Page page(int index) throws Exception {
		if(index < pages.size()) {
			return pages.get(index);
		}

		if(index > 0 && pages.get(index - 1).next() == null) {
			return null;
		}

		if(index >= MAX_PAGES) {
			throw new IllegalStateException("Too many pages of the channel");
		}

		Page page;

		if(pages.isEmpty()) {
			page = source.first();
			loadedAt = clock.instant();
		} else {
			pause();
			page = source.next(pages.get(index - 1).next());
		}

		pages.add(page);
		return page;
	}

	/**
	 * @param full whether to load every page, otherwise only up to the first page for which {@code more}
	 *             is false
	 * @return the videos of the pages, each once
	 */
	synchronized List<Video> videos(boolean full, Predicate<List<Video>> more) throws Exception {
		Instant now = clock.instant();

		if(failure != null) {
			if(failedAt.plus(BLOCK).isAfter(now)) {
				throw new IllegalStateException("The channel is paused after: " + failure, failure);
			}

			failure = null;
		}

		if(loadedAt != null && !loadedAt.plus(TTL).isAfter(now)) {
			reset();
		}

		Map<String, Video> videos = new LinkedHashMap<>();

		try {
			for(int index = 0;; ++index) {
				Page page = page(index);

				if(page == null) {
					break;
				}

				page.videos().forEach((video) -> videos.putIfAbsent(video.id(), video));

				if(!full && !more.test(page.videos())) {
					break;
				}
			}
		} catch(InterruptedException ex) {
			throw ex;
		} catch(Exception ex) {
			reset();
			failure = ex;
			failedAt = now;
			throw ex;
		}

		return List.copyOf(videos.values());
	}
}
