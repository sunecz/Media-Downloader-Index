package sune.app.mediadown.index.plugin.jojplay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.listing.ListingEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.EntryRegistrar;
import sune.app.mediadown.index.tracking.TrackedEntryEvent;
import sune.app.mediadown.index.tracking.TrackedEntryEvents;

class JojPlayWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheTwoListings() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		TrackedEntryEvents events = new TrackedEntryEvents();
		JojPlayWebsite website = new JojPlayWebsite(
			TestSupport.common(), TestSupport.normalizer(), new ProgramRepository(null, null, null, null),
			new EpisodeRepository(null), null, events
		);

		website.register(new EntryRegistrar() {

			@Override
			public void handler(String kind, EntryHandler handler) {
				handlers.put(kind, handler);
			}

			@Override
			public void seed(String kind, URI uri) {
				seeds.put(kind, uri);
			}
		});

		assertEquals("jojplay", website.name());
		assertEquals(1, events.listenersOfEvent(TrackedEntryEvent.DEACTIVATED).size());
		assertEquals(
			List.of(
				ProgramEntryHandler.KIND_TV_SERIES, ProgramEntryHandler.KIND_EPISODES, ProgramEntryHandler.KIND_MOVIE,
				JojPlayWebsite.KIND_SERIES, JojPlayWebsite.KIND_MOVIES
			),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_MOVIE));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(JojPlayWebsite.KIND_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(JojPlayWebsite.KIND_MOVIES));
		assertEquals(
			Map.of(
				JojPlayWebsite.KIND_SERIES, URI.create("https://play.joj.sk/series"),
				JojPlayWebsite.KIND_MOVIES, URI.create("https://play.joj.sk/videos")
			),
			seeds
		);
	}
}
