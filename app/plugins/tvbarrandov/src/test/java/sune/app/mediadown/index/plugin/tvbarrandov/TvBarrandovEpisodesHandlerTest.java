package sune.app.mediadown.index.plugin.tvbarrandov;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.plugin.tvbarrandov.Channel.Page;
import sune.app.mediadown.index.plugin.tvbarrandov.TvBarrandovEpisodesHandler.Placed;
import sune.app.mediadown.index.plugin.tvbarrandov.TvBarrandovEpisodesHandler.Read;
import sune.app.mediadown.index.program.EpisodeLister.Mode;
import sune.app.mediadown.index.repository.ProgramRepository.SeriesTitle;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class TvBarrandovEpisodesHandlerTest {

	private static final long KNOWING = 1, NEWS = 2;

	private final List<String> requests = new ArrayList<>();

	private static Map<String, Long> shows() {
		return Map.of(
			ShowTitles.key(TestSupport.nfkd("Vím, že nic nevím")), KNOWING,
			ShowTitles.key(TestSupport.nfkd("Naše zprávy")), NEWS
		);
	}

	// The playlist page, then the continuation, which is the end
	private TvBarrandovEpisodesHandler handler() throws Exception {
		Page first = YouTubeChannel.firstPage(YouTubeChannelTest.fixture("playlist.html"));
		Page next = YouTubeChannel.nextPage(YouTubeChannelTest.fixture("continuation.json"));
		Channel.Source source = new Channel.Source() {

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
		};
		return new TvBarrandovEpisodesHandler(source, null, null, Duration.ZERO, Duration.ZERO);
	}

	private static List<Episode> of(Read read, long program) {
		return read.listed().stream().filter((p) -> p.programId() == program).map(Placed::episode).toList();
	}

	@Test
	void episodesGoToTheProgramsOfTheirShows() throws Exception {
		Read read = handler().read(null, 0, Mode.FULL, Set.of(), shows());

		List<Episode> knowing = of(read, KNOWING);
		assertEquals(2, knowing.size());
		Episode episode = knowing.get(0);
		assertEquals(URI.create("https://www.youtube.com/watch?v=" + episode.extra().getString("ids.id")), episode.uri());
		assertEquals("Hanka Kynychová a Marek Dědík", episode.title());
		assertEquals(2026, episode.season());
		assertEquals(7, episode.number());
		assertEquals(EpisodeAvailability.FREE, episode.availability());
		assertEquals(
			URI.create("https://i.ytimg.com/vi/" + episode.extra().getString("ids.id") + "/hqdefault.jpg"),
			episode.image()
		);
		assertEquals(6, knowing.get(1).number());
	}

	@Test
	void aTitleWithoutADetailIsKeptWhole() throws Exception {
		Episode episode = of(handler().read(null, 0, Mode.FULL, Set.of(), shows()), NEWS).get(0);

		assertEquals("Naše zprávy (2026/78)", episode.title());
		assertEquals(Duration.ofSeconds(329), episode.duration());
		assertEquals(78, episode.number());
	}

	private static SeriesTitle series(long id, String title, String uri, boolean active) {
		return new SeriesTitle(id, title, URI.create(uri), active);
	}

	@Test
	void aRenamedShowIsAlsoKnownByTheNameOfItsPage() {
		Map<String, Long> shows = TvBarrandovEpisodesHandler.shows(List.of(
			series(2, "Exkluziv!", "https://barrandov.tv/porad/exkluziv-kateriny-brozove/", true),
			series(1, "Exkluziv Kateřiny Brožové", "https://www.barrandov.tv/exkluziv-kateriny-brozove", false)
		));

		assertEquals(2L, shows.get(ShowTitles.key("Exkluziv Kateřiny Brožové")));
		assertEquals(2L, shows.get(ShowTitles.key("Exkluziv!")));
	}

	@Test
	void theTitleOfAShowBeatsThePageNameOfAnother() {
		Map<String, Long> shows = TvBarrandovEpisodesHandler.shows(List.of(
			series(1, "Zprávy speciál", "https://barrandov.tv/porad/zpravy/", true),
			series(2, "Zprávy", "https://barrandov.tv/porad/zpravy-2/", true)
		));

		assertEquals(2L, shows.get(ShowTitles.key("Zprávy")));
	}

	@Test
	void videosOfUnknownShowsAreSkipped() throws Exception {
		Read read = handler().read(null, 0, Mode.FULL, Set.of(), Map.of(ShowTitles.key("Naše zprávy"), NEWS));

		assertTrue(read.listed().stream().allMatch((p) -> p.programId() == NEWS));
	}

	@Test
	void aClaimReadsTheChannelUpToItsEnd() throws Exception {
		TvBarrandovEpisodesHandler handler = handler();

		Read read = handler.read(null, 0, Mode.FULL, Set.of(), shows());

		assertEquals(List.of("first", "next"), requests);
		assertEquals(2, read.pages());
		assertTrue(read.reached());
		assertNull(read.position());
	}

	@Test
	void theTokenIsThePositionAndAClaimStopsAfterItsPages() throws Exception {
		TvBarrandovEpisodesHandler handler = handler();
		JSONCollection position = JSONCollection.ofObject("token", "t");

		Read read = handler.read(position, 0, Mode.FULL, Set.of(), shows());

		assertEquals(List.of("next"), requests);
		assertEquals(1, read.pages());
		assertTrue(read.reached());
	}

	@Test
	void anIncrementalPassStopsAtAPageWithNothingNew() throws Exception {
		TvBarrandovEpisodesHandler handler = handler();
		Read everything = handler.read(null, 0, Mode.FULL, Set.of(), shows());
		Set<URI> known = new java.util.HashSet<>();
		everything.listed().forEach((p) -> known.add(p.episode().uri()));
		requests.clear();

		Read read = handler.read(null, 0, Mode.INCREMENTAL, known, shows());

		assertEquals(List.of("first"), requests);
		assertEquals(1, read.pages());
		assertTrue(read.reached());
		assertFalse(read.listed().isEmpty());
	}

	@Test
	void anIncrementalPassContinuesPastAPageWithSomethingNew() throws Exception {
		TvBarrandovEpisodesHandler handler = handler();

		Read read = handler.read(null, 0, Mode.INCREMENTAL, Set.of(), shows());

		assertEquals(2, read.pages());
	}
}
