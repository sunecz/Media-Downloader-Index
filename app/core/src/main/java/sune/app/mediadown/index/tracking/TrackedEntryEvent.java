package sune.app.mediadown.index.tracking;

import java.net.URI;

import sune.app.mediadown.index.event.Event;
import sune.app.mediadown.index.event.EventType;

/**
 * Events of the tracked entries, called synchronously in the causing transaction, so a failing
 * listener rolls it back.
 */
public final class TrackedEntryEvent implements EventType {

	/** An active entry was removed from its listing. */
	public static final Event<TrackedEntryEvent, Change> DEACTIVATED = new Event<>();
	/** An inactive entry reappeared in its listing and is due now. */
	public static final Event<TrackedEntryEvent, Change> REACTIVATED = new Event<>();

	private TrackedEntryEvent() {
	}

	/**
	 * @param source the source's name
	 * @param refId  the entity the entry is about, {@code null} if never processed
	 */
	public static final record Change(String source, String kind, URI uri, Long refId) {
	}
}
