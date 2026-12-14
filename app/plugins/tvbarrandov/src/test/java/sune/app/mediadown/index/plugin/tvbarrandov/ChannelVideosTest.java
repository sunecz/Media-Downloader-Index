package sune.app.mediadown.index.plugin.tvbarrandov;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.plugin.tvbarrandov.ChannelVideos.Page;
import sune.app.mediadown.index.plugin.tvbarrandov.ChannelVideos.Video;

class ChannelVideosTest {

	private static final class Time extends Clock {

		Instant now = Instant.parse("2026-12-14T10:00:00Z");

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}

	// Three pages of two videos, the middle one repeats the last video of the first
	private static final class Fake implements ChannelVideos.Source {

		final List<String> requests = new ArrayList<>();
		boolean fail;

		private static Video video(String id) {
			return new Video(id, "Show (2026/1) " + id, null);
		}

		@Override
		public Page first() {
			requests.add("first");

			if(fail) {
				throw new IllegalStateException("blocked");
			}

			return new Page(List.of(video("a"), video("b")), "t1");
		}

		@Override
		public Page next(String token) {
			requests.add(token);

			if(fail) {
				throw new IllegalStateException("blocked");
			}

			return "t1".equals(token)
				? new Page(List.of(video("b"), video("c")), "t2")
				: new Page(List.of(video("d")), null);
		}
	}

	private static List<String> ids(List<Video> videos) {
		return videos.stream().map(Video::id).toList();
	}

	private static ChannelVideos channel(Fake source, Time time) {
		return new ChannelVideos(source, Duration.ZERO, Duration.ZERO, time);
	}

	@Test
	void pagesEverythingOnceAndRemovesTheDuplicates() throws Exception {
		Fake source = new Fake();
		ChannelVideos channel = channel(source, new Time());

		assertEquals(List.of("a", "b", "c", "d"), ids(channel.videos(true, (_) -> true)));
		assertEquals(List.of("first", "t1", "t2"), source.requests);
	}

	@Test
	void stopsAtTheFirstPageWithoutAnythingToMoreFor() throws Exception {
		Fake source = new Fake();
		ChannelVideos channel = channel(source, new Time());

		assertEquals(List.of("a", "b"), ids(channel.videos(false, (_) -> false)));
		assertEquals(List.of("first"), source.requests);
		assertEquals(List.of("a", "b", "c"), ids(channel.videos(false, (page) -> page.get(0).id().equals("a"))));
		assertEquals(List.of("first", "t1"), source.requests);
	}

	@Test
	void sharesThePagesUntilTheyExpire() throws Exception {
		Fake source = new Fake();
		Time time = new Time();
		ChannelVideos channel = channel(source, time);

		channel.videos(true, (_) -> true);
		channel.videos(true, (_) -> true);
		assertEquals(3, source.requests.size());

		time.now = time.now.plus(ChannelVideos.TTL);
		channel.videos(true, (_) -> true);
		assertEquals(6, source.requests.size());
	}

	@Test
	void pausesAfterAFailureWithoutAskingTheSource() throws Exception {
		Fake source = new Fake();
		Time time = new Time();
		ChannelVideos channel = channel(source, time);
		source.fail = true;

		assertThrows(IllegalStateException.class, () -> channel.videos(true, (_) -> true));
		assertEquals(1, source.requests.size());

		time.now = time.now.plus(ChannelVideos.BLOCK).minusSeconds(1);
		assertThrows(IllegalStateException.class, () -> channel.videos(true, (_) -> true));
		assertEquals(1, source.requests.size());

		time.now = time.now.plusSeconds(1);
		source.fail = false;
		assertEquals(List.of("a", "b", "c", "d"), ids(channel.videos(true, (_) -> true)));
	}
}
