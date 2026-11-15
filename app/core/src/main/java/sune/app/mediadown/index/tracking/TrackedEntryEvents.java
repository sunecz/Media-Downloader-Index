package sune.app.mediadown.index.tracking;

import org.springframework.stereotype.Component;

import sune.app.mediadown.index.event.EventRegistry;

/** Listeners of the {@link TrackedEntryEvent}s. */
@Component
public class TrackedEntryEvents extends EventRegistry<TrackedEntryEvent> {
}
