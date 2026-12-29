package sune.app.mediadown.index.program;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Objects;

import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.program.EpisodeLister.Mode;
import sune.app.mediadown.index.tracking.TrackedEntry;
import sune.app.mediadown.index.tracking.TrackedEntryRepository;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * A pass over the pages of the episodes, resumed over the claims of an entry. The state of the entry
 * holds the pass in flight, {@code {fullAt, fullPages, pass: {id, mode, slice, pages, seen, changed,
 * truncated, seasons, position}}}, and the last complete pass.
 */
public final class EpisodePass {
	
	/** Pages one claim reads at most. */
	public static final int PAGES_PER_CLAIM = 10;
	/** Pages a pass reads at most, then it is abandoned. */
	public static final int MAX_PAGES = 2000;
	/** The age of the last full pass, after which the next one is full again. */
	public static final Duration FULL_EVERY = Duration.ofDays(7);
	/** Pages over which a full pass is large and, being costly, made less often. */
	public static final int LARGE_PAGES = 100;
	public static final Duration FULL_EVERY_LARGE = Duration.ofDays(30);
	
	private static final String FULL_AT = "fullAt";
	private static final String FULL_PAGES = "fullPages";
	private static final String PASS = "pass";
	
	private final OffsetDateTime startedAt;
	private final Mode mode;
	private final OffsetDateTime fullAt;
	private final int fullPages;
	private int slice;
	private int pages;
	private int seen;
	private boolean changed;
	private boolean truncated;
	private boolean seasons;
	private JSONCollection position;
	
	private EpisodePass(OffsetDateTime startedAt, Mode mode, OffsetDateTime fullAt, int fullPages) {
		this.startedAt = Objects.requireNonNull(startedAt);
		this.mode = Objects.requireNonNull(mode);
		this.fullAt = fullAt;
		this.fullPages = fullPages;
	}
	
	private static OffsetDateTime parse(String value) {
		try {
			return value != null ? OffsetDateTime.ofInstant(Instant.parse(value), ZoneOffset.UTC) : null;
		} catch(DateTimeParseException ex) {
			return null;
		}
	}
	
	/** The pass is identified by the claim that starts it. */
	private static OffsetDateTime claimedAt(TrackedEntry entry) {
		return entry.token().minus(TrackedEntryRepository.LEASE).withOffsetSameInstant(ZoneOffset.UTC);
	}
	
	/**
	 * @param newestFirst whether the pages go from the newest episode, so that a pass may be incremental
	 * @return the pass in flight, or a new one: full if there is no complete one, or it is old
	 */
	public static EpisodePass of(TrackedEntry entry, boolean newestFirst) {
		JSONCollection state = entry.state();
		OffsetDateTime fullAt = state != null ? parse(state.getString(FULL_AT)) : null;
		int fullPages = state != null ? state.getInt(FULL_PAGES, 0) : 0;
		JSONCollection saved = state != null ? state.getCollection(PASS) : null;
		
		if(saved != null && parse(saved.getString("id")) != null) {
			Mode mode = "INCREMENTAL".equals(saved.getString("mode")) ? Mode.INCREMENTAL : Mode.FULL;
			EpisodePass pass = new EpisodePass(parse(saved.getString("id")), mode, fullAt, fullPages);
			pass.slice = saved.getInt("slice");
			pass.pages = saved.getInt("pages");
			pass.seen = saved.getInt("seen");
			pass.changed = saved.getBoolean("changed");
			pass.truncated = saved.getBoolean("truncated");
			pass.seasons = saved.getBoolean("seasons");
			pass.position = saved.getCollection("position");
			return pass;
		}
		
		OffsetDateTime startedAt = claimedAt(entry);
		Duration fullEvery = fullPages > LARGE_PAGES ? FULL_EVERY_LARGE : FULL_EVERY;
		boolean full = !newestFirst || fullAt == null || !fullAt.plus(fullEvery).isAfter(startedAt);
		return new EpisodePass(startedAt, full ? Mode.FULL : Mode.INCREMENTAL, fullAt, fullPages);
	}
	
	/** @return where the snapshot of the entry continues */
	public static Archive.Resume resume(TrackedEntry entry) {
		EpisodePass pass = of(entry, true);
		return new Archive.Resume(pass.startedAt.toInstant().toString(), pass.slice);
	}
	
	/** @return when the pass started, which is when it saw the episodes */
	public OffsetDateTime startedAt() {
		return startedAt;
	}
	
	public Mode mode() {
		return mode;
	}
	
	/** @return where the next page is, {@code null} for the first one */
	public JSONCollection position() {
		return position;
	}
	
	public int pages() {
		return pages;
	}
	
	/** Moves the pass past the pages of a claim. */
	public void advance(int pages, int episodes, boolean truncated, JSONCollection position) {
		++slice;
		this.pages += pages;
		this.seen += episodes;
		this.truncated |= truncated;
		this.position = position;
	}
	
	/** @return whether a slice of the pass has stated a season */
	public boolean seasonStated() {
		return seasons;
	}
	
	/** Remembers that a season has been stated. */
	public void seasonStated(boolean stated) {
		this.seasons |= stated;
	}
	
	/** Remembers that the claim's write changed the data. */
	public void changed(boolean changed) {
		this.changed |= changed;
	}
	
	/** @return whether any claim of the pass changed the data */
	public boolean anyChanged() {
		return changed;
	}
	
	/** @return whether the pass has read as many pages as it may */
	public boolean exhausted() {
		return pages >= MAX_PAGES;
	}
	
	/** @return whether the end of the pass removes the episodes it did not see */
	public boolean sweeps() {
		return mode == Mode.FULL && !truncated && seen > 0;
	}
	
	/** @return the state of the entry while the pass is going on */
	public JSONCollection inFlight() {
		JSONCollection pass = JSONCollection.empty();
		pass.set("id", startedAt.toInstant().toString());
		pass.set("mode", mode.name());
		pass.set("slice", slice);
		pass.set("pages", pages);
		pass.set("seen", seen);
		pass.set("changed", changed);
		pass.set("truncated", truncated);
		pass.set("seasons", seasons);
		
		if(position != null) {
			pass.set("position", position);
		}
		
		JSONCollection state = state(fullAt, fullPages);
		state.set(PASS, pass);
		return state;
	}
	
	private static JSONCollection state(OffsetDateTime fullAt, int fullPages) {
		JSONCollection state = JSONCollection.empty();
		
		if(fullAt != null) {
			state.set(FULL_AT, fullAt.toInstant().toString());
		}
		
		if(fullPages > 0) {
			state.set(FULL_PAGES, fullPages);
		}
		
		return state;
	}
	
	/**
	 * @param reached whether the pass read up to its end, it is otherwise abandoned
	 * @return the state of the entry after the pass: a full pass that reached its end and saw any
	 *         episode is the last complete one
	 */
	public JSONCollection finished(boolean reached, OffsetDateTime now) {
		boolean complete = reached && mode == Mode.FULL && seen > 0;
		return state(complete ? now : fullAt, complete ? pages : fullPages);
	}
}
