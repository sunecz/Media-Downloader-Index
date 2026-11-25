package sune.app.mediadown.index.tracking;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.util.Transactions;

/** The entry handlers per source and kind, registered by the websites. */
@Component
public class EntryHandlers {

	private static final Logger logger = LoggerFactory.getLogger(EntryHandlers.class);

	private final Map<String, Map<String, EntryHandler>> handlers = new ConcurrentHashMap<>();
	private final Map<Short, String> sources = new ConcurrentHashMap<>();
	private final TrackedEntryRepository entries;
	private final Transactions transactions;

	public EntryHandlers(TrackedEntryRepository entries, Transactions transactions) {
		this.entries = entries;
		this.transactions = transactions;
	}

	/** Registers the website's handlers and creates its seed and maintenance entries. */
	public void register(Website website, short sourceId) throws Exception {
		String source = website.name();
		Map<String, EntryHandler> kinds = new LinkedHashMap<>();
		Map<String, List<URI>> seeds = new LinkedHashMap<>();

		website.register(new EntryRegistrar() {

			@Override
			public void handler(String kind, EntryHandler handler) {
				Objects.requireNonNull(kind);
				Objects.requireNonNull(handler);

				if(TrackedEntryRepository.KIND_MAINTENANCE.equals(kind)) {
					throw new IllegalArgumentException("Reserved kind: " + kind);
				}

				if(kinds.putIfAbsent(kind, handler) != null) {
					throw new IllegalArgumentException("Duplicate handler of " + source + "/" + kind);
				}
			}

			@Override
			public void seed(String kind, URI uri) {
				seeds.computeIfAbsent(Objects.requireNonNull(kind), (_) -> new ArrayList<>())
					.add(Objects.requireNonNull(uri));
			}
		});

		for(String kind : seeds.keySet()) {
			if(!kinds.containsKey(kind)) {
				throw new IllegalArgumentException("Seed without a handler: " + source + "/" + kind);
			}
		}

		transactions.doTransaction(() -> entries.ensureSource(sourceId, seeds));
		handlers.put(source, Map.copyOf(kinds));
		sources.put(sourceId, source);
		logger.info("Tracking {}: kinds={}, seeds={}", source, kinds.keySet(), seeds);
	}

	/** @return the handler, {@code null} if none */
	public EntryHandler handler(String source, String kind) {
		Map<String, EntryHandler> kinds = handlers.get(source);
		return kinds == null ? null : kinds.get(kind);
	}

	public Map<String, EntryHandler> handlers(String source) {
		return handlers.getOrDefault(source, Map.of());
	}

	/** @return the registered sources by ID */
	public Map<Short, String> sources() {
		return Map.copyOf(sources);
	}
}
