package sune.app.mediadown.index.plugin.iprima;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class PrimaPlusEpisodeListerTest {

	private static final String PROGRAM_ID = "b4c4a6d8-e7b1-4df9-957b-dcfc934d59f2";
	private static final URI PROGRAM = URI.create("https://www.iprima.cz/serialy/ano-sefe");

	// Season id -> the fixture with its episodes
	private static final Map<String, String> SEASONS = Map.of(
		"74c979ab-1230-420d-bf8d-3d538540a603", "season-1.json",
		"b7be1e5b-170a-43b0-9269-eb9c1beffc15", "season-2.json",
		"db89f8d7", "season-6.json"
	);

	private final List<JSONCollection> requests = new ArrayList<>();

	private static String resource(String name) throws IOException {
		try(var stream = PrimaPlusEpisodeListerTest.class.getResourceAsStream("episodes/" + name)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private PrimaPlusEpisodeLister lister() {
		return PrimaPlusEpisodeLister.of((body) -> {
			JSONCollection request = JSON.read(body);
			requests.add(request);
			String method = request.getString("method");
			String id = request.getString("params.id");

			if(method.equals(PrimaPlusEpisodeLister.METHOD_SEASONS)) {
				assertEquals(PROGRAM_ID, id);
				return JSON.read(resource("seasons.json"));
			}

			String file = SEASONS.entrySet().stream()
				.filter((e) -> id.startsWith(e.getKey()))
				.map(Map.Entry::getValue).findFirst().orElse(null);

			if(file == null) {
				return JSON.read("{\"result\":{\"data\":{\"seasonNumber\":0,\"episodes\":[]}}}");
			}

			return JSON.read(resource(file));
		});
	}

	private static TVSeries series(String id) {
		TVSeries series = new TVSeries();
		series.uri(PROGRAM);

		if(id != null) {
			series.extra().set("ids", JSONCollection.ofObject("id", id));
		}

		return series;
	}

	private List<Episode> episodes() throws Exception {
		return lister().list(series(PROGRAM_ID), null, EpisodeLister.Mode.INCREMENTAL, Set.of()).episodes();
	}

	@Test
	void listsEverySeasonAnonymouslyAndFully() throws Exception {
		EpisodeLister.Listing listing = lister().list(series(PROGRAM_ID), null, EpisodeLister.Mode.INCREMENTAL, Set.of());

		assertTrue(listing.full());
		assertEquals(9, listing.episodes().size());
		// One season list and one request per season
		assertEquals(10, requests.size());
		assertTrue(requests.stream().noneMatch((r) -> r.getString("params._accessToken") != null));
		assertEquals("web-1", requests.get(0).getString("id"));
		assertTrue(requests.stream().allMatch((r) -> "entitlements".equals(r.getString("params._capabilities.0"))));
	}

	@Test
	void anEpisodeKeepsItsEntitlements() {
		String item = "{\"title\": \"a\", \"slug\": \"ano-sefe/1\", \"entitlements\": %s}";

		assertEquals("PRIMA_HBO", PrimaPlusEpisodeLister.episode(
			series(PROGRAM_ID), JSON.read(item.formatted("[\"PRIMA_HBO\"]")), 1
		).extra().getString("entitlements.0"));
		assertNull(PrimaPlusEpisodeLister.episode(
			series(PROGRAM_ID), JSON.read(item.formatted("[]")), 1
		).extra().getCollection("entitlements"));
	}

	@Test
	void anEpisodeHasItsFields() throws Exception {
		Episode first = episodes().stream().filter((e) -> e.season() == 1).findFirst().orElseThrow();

		assertTrue(first.uri().toString().startsWith("https://www.iprima.cz/serialy/ano-sefe/ano-sefe-i/"));
		assertEquals(1, first.season());
		assertTrue(first.number() != null && first.number() > 0);
		assertTrue(first.duration().compareTo(Duration.ofMinutes(10)) > 0);
		assertTrue(first.datePublished() != null);
		assertTrue(first.image() != null);
		assertTrue(first.extra().getString("ids.playId").startsWith("p"));
		assertNotNull(first.extra().getString("ids.serialNumber"));
		assertNotNull(first.extra().getString("ids.seasonSerialNumber"));
		assertNotNull(first.extra().getString("group"));
		assertTrue(first.extra().getInt("ageRating") > 0);
		assertNotNull(first.extra().getString("geoLock"));
	}

	@Test
	void availabilityIsTheLowestLevelThatPlaysTheVideo() throws Exception {
		List<Episode> episodes = episodes();

		// Season 1: the video only with a subscription, season 2: mostly with a free account
		assertTrue(episodes.stream().filter((e) -> e.season() == 1).allMatch((e) -> e.availability() == EpisodeAvailability.PAID));
		assertEquals(
			List.of(EpisodeAvailability.ACCOUNT, EpisodeAvailability.ACCOUNT, EpisodeAvailability.PAID),
			episodes.stream().filter((e) -> e.season() == 2).map(Episode::availability).toList()
		);
		// Season 6: no preview either, still the subscription plays it
		assertTrue(episodes.stream().filter((e) -> e.season() == 6).allMatch((e) -> e.availability() == EpisodeAvailability.PAID));
		assertTrue(episodes.stream().noneMatch((e) -> e.availability() == null));
	}

	@Test
	void anonymousVideoIsFreeAndNobodyPlayingItIsUnavailable() {
		assertEquals(EpisodeAvailability.FREE, PrimaPlusEpisodeLister.availability(JSON.read("""
			[{"userLevel":"unregistered","autoplay":"video","showLock":false,"error":null},
			 {"userLevel":"premium","autoplay":"video","showLock":false,"error":null}]""")));
		assertEquals(EpisodeAvailability.UNAVAILABLE, PrimaPlusEpisodeLister.availability(JSON.read("""
			[{"userLevel":"unregistered","autoplay":"none","showLock":true,"error":null},
			 {"userLevel":"premium","autoplay":"video","showLock":false,"error":{"code":"x"}}]""")));
		assertNull(PrimaPlusEpisodeLister.availability(null));
	}

	@Test
	void programsWithoutAnIdentifierHaveNoEpisodes() throws Exception {
		EpisodeLister.Listing listing = lister().list(series(null), null, EpisodeLister.Mode.FULL, Set.of());

		assertTrue(listing.episodes().isEmpty());
		assertTrue(requests.isEmpty());
	}

	@Test
	void anRpcErrorFailsTheListing() {
		PrimaPlusEpisodeLister failing = PrimaPlusEpisodeLister.of(
			(_) -> JSON.read("{\"error\":{\"message\":\"nope\"}}")
		);

		assertThrows(IllegalStateException.class,
			() -> failing.list(series(PROGRAM_ID), null, EpisodeLister.Mode.FULL, Set.of()));
	}

	@Test
	void anEmptyTitleIsKeptAndAMissingOneIsNot() {
		assertEquals("", PrimaPlusEpisodeLister.episode(
			series(PROGRAM_ID), JSON.read("{\"title\": \"\", \"slug\": \"ano-sefe/1\"}"), 1
		).title());
		assertNull(PrimaPlusEpisodeLister.episode(series(PROGRAM_ID), JSON.read("{\"slug\": \"ano-sefe/1\"}"), 1));
	}
}
