package sune.app.mediadown.index.plugin.tvbarrandov;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.InputStream;
import java.time.Duration;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.plugin.tvbarrandov.ChannelVideos.Page;

class YouTubeChannelTest {

	static String fixture(String name) throws Exception {
		try(InputStream stream = YouTubeChannelTest.class.getResourceAsStream("youtube/" + name)) {
			assertNotNull(stream, "Missing fixture");
			return new String(stream.readAllBytes(), Shared.CHARSET);
		}
	}

	@Test
	void readsThePlaylistPage() throws Exception {
		Page page = YouTubeChannel.firstPage(fixture("playlist.html"));

		assertEquals(4, page.videos().size());
		assertEquals("VgnBcswBkgM", page.videos().get(0).id());
		assertEquals("Naše zprávy (2026/78)", page.videos().get(0).title());
		assertEquals(Duration.ofMinutes(5).plusSeconds(29), page.videos().get(0).duration());
		assertNotNull(page.next());
	}

	@Test
	void readsAContinuation() throws Exception {
		Page page = YouTubeChannel.nextPage(fixture("continuation.json"));

		assertEquals(5, page.videos().size());
		assertEquals("VIP svět (2026/95)", page.videos().get(0).title());
		assertEquals("Vím, že nic nevím (2026/6) - Bohdan Tůma a Zdeněk Mahdal", page.videos().get(4).title());
		assertNotNull(page.next());
	}

	@Test
	void lastPageHasNoToken() {
		Page page = YouTubeChannel.nextPage("""
			{"onResponseReceivedActions": [{"appendContinuationItemsAction": {"continuationItems": [
				{"lockupViewModel": {"contentId": "x", "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
					"metadata": {"lockupMetadataViewModel": {"title": {"content": "Naše zprávy (2025/1)"}}}}}
			]}}]}
			""");

		assertEquals(1, page.videos().size());
		assertNull(page.videos().get(0).duration());
		assertNull(page.next());
	}

	@Test
	void failsOnAPageWithoutTheData() {
		assertThrows(IllegalStateException.class, () -> YouTubeChannel.firstPage("<html><body>Before you continue</body></html>"));
		assertThrows(IllegalStateException.class, () -> YouTubeChannel.firstPage(
			"<script>var ytInitialData = {\"contents\": {}};</script>"
		));
	}

	@Test
	void readsDurations() {
		assertEquals(Duration.ofSeconds(329), YouTubeChannel.duration("5:29"));
		assertEquals(Duration.ofSeconds(3723), YouTubeChannel.duration("1:02:03"));
		assertNull(YouTubeChannel.duration("ŽIVĚ"));
		assertNull(YouTubeChannel.duration(null));
	}
}
