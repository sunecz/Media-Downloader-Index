package sune.app.mediadown.index.plugin.tvbarrandov;

import java.time.Duration;
import java.util.List;

/** The videos of the channel in pages, newest first. */
final class Channel {

	private Channel() {
	}

	/** A source of pages in order, {@link #next} follows a {@link #first} or {@link #next} page. */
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
}
