package sune.app.mediadown.index.plugin.tvbarrandov;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.plugin.tvbarrandov.ChannelVideos.Page;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.program.EpisodeLister.Mode;

class TvBarrandovEpisodeListerTest {

	private final List<String> requests = new ArrayList<>();

	private TvBarrandovEpisodeLister lister() throws Exception {
		Page first = YouTubeChannel.firstPage(YouTubeChannelTest.fixture("playlist.html"));
		Page next = YouTubeChannel.nextPage(YouTubeChannelTest.fixture("continuation.json"));
		ChannelVideos channel = new ChannelVideos(new ChannelVideos.Source() {

			@Override
			public Page first() {
				requests.add("first");
				return first;
			}

			@Override
			public Page next(String token) {
				requests.add("next");
				return new Page(next.videos(), null);
			}
		}, Duration.ZERO, Duration.ZERO, java.time.Clock.systemUTC());
		return new TvBarrandovEpisodeLister(channel);
	}

	private static TVSeries series(String title) {
		TVSeries series = new TVSeries();
		series.uri(URI.create("https://barrandov.tv/porad/x/"));
		series.title(TestSupport.nfkd(title));
		return series;
	}

	@Test
	void listsTheEpisodesOfTheShow() throws Exception {
		EpisodeLister.Listing listing = lister().list(series("Vím, že nic nevím"), null, Mode.FULL, Set.of());

		assertTrue(listing.full());
		assertEquals(2, listing.episodes().size());

		Episode episode = listing.episodes().get(0);
		assertEquals(URI.create("https://www.youtube.com/watch?v=" + episode.extra().getString("ids.id")), episode.uri());
		assertEquals("Hanka Kynychová a Marek Dědík", episode.title());
		assertEquals(2026, episode.season());
		assertEquals(7, episode.number());
		assertEquals(EpisodeAvailability.FREE, episode.availability());
		assertEquals(URI.create("https://i.ytimg.com/vi/" + episode.extra().getString("ids.id") + "/hqdefault.jpg"), episode.image());
		assertEquals(6, listing.episodes().get(1).number());
	}

	@Test
	void keepsTheWholeTitleWithoutADetail() throws Exception {
		Episode episode = lister().list(series("Naše zprávy"), null, Mode.FULL, Set.of()).episodes().get(0);

		assertEquals("Naše zprávy (2026/78)", episode.title());
		assertEquals(Duration.ofSeconds(329), episode.duration());
		assertEquals(78, episode.number());
	}

	@Test
	void incrementalListingStopsWhenThePageHasNothingNew() throws Exception {
		TvBarrandovEpisodeLister lister = lister();
		Set<URI> known = YouTubeChannel.firstPage(YouTubeChannelTest.fixture("playlist.html")).videos().stream()
			.map((video) -> URI.create(TvBarrandovEpisodeLister.URL_VIDEO + video.id()))
			.collect(java.util.stream.Collectors.toSet());
		EpisodeLister.Listing listing = lister.list(series("Naše zprávy"), null, Mode.INCREMENTAL, known);

		assertFalse(listing.full());
		assertEquals(4, listing.episodes().size());
		assertEquals(List.of("first"), requests);
	}

	@Test
	void incrementalListingContinuesWhileThereIsSomethingNew() throws Exception {
		TvBarrandovEpisodeLister lister = lister();
		EpisodeLister.Listing listing = lister.list(series("Naše zprávy"), null, Mode.INCREMENTAL, Set.of());

		assertEquals(List.of("first", "next"), requests);
		assertTrue(listing.episodes().size() > 1);
	}

	@Test
	void showWithoutVideosHasNoEpisodes() throws Exception {
		assertTrue(lister().list(series("Policie Delta"), null, Mode.FULL, Set.of()).episodes().isEmpty());
		assertEquals(1, lister().list(series("VIP svět"), null, Mode.FULL, Set.of()).episodes().size());
		assertTrue(lister().list(new TVSeries(), null, Mode.FULL, Set.of()).episodes().isEmpty());
	}
}
