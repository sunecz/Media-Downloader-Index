package sune.app.mediadown.index.plugin.streamcz;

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

class StreamCzWebsiteTest {

	@Test
	void registersHandlersAndSeedsTheListing() throws Exception {
		Map<String, EntryHandler> handlers = new LinkedHashMap<>();
		Map<String, URI> seeds = new LinkedHashMap<>();
		StreamCzWebsite website = new StreamCzWebsite(
			TestSupport.common(), TestSupport.normalizer(), new ProgramRepository(null, null, null, null), new EpisodeRepository(null)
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

		assertEquals("streamcz", website.name());
		assertEquals(
			List.of(ProgramEntryHandler.KIND_TV_SERIES, ProgramEntryHandler.KIND_EPISODES, StreamCzWebsite.KIND_SHOWS),
			List.copyOf(handlers.keySet())
		);
		assertInstanceOf(ProgramEntryHandler.class, handlers.get(ProgramEntryHandler.KIND_TV_SERIES));
		assertInstanceOf(ListingEntryHandler.class, handlers.get(StreamCzWebsite.KIND_SHOWS));
		assertEquals(Map.of(StreamCzWebsite.KIND_SHOWS, StreamCzWebsite.URI_SHOWS), seeds);
	}
}
