package sune.app.mediadown.index.tracking;

import static sune.app.mediadown.index.db.Tables.CLASS_STATS;
import static sune.app.mediadown.index.db.Tables.SOURCE_STATS;
import static sune.app.mediadown.index.db.Tables.TRACKED_ENTRY;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.jooq.Cursor;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Param;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.springframework.stereotype.Repository;

import sune.app.mediadown.index.db.enums.TrackedStatus;
import sune.app.mediadown.index.db.tables.records.ClassStatsRecord;
import sune.app.mediadown.index.db.tables.records.SourceStatsRecord;
import sune.app.mediadown.index.db.tables.records.TrackedEntryRecord;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.RevisitPolicy.Stats;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * Database access of the revisit queue.
 * <p>
 * Claiming leases an entry by moving its {@code scheduled_at} ahead; the new value is the lease's
 * token, which guards the worker's writes. Other writers of {@code scheduled_at} must skip leased
 * entries, see {@link #idle(String)}. Status writers need no guard: completion requires an active
 * entry.
 */
@Repository
public class TrackedEntryRepository {

	public static final String KIND_MAINTENANCE = "maintenance";

	/** How long a claimed entry is leased. */
	public static final Duration LEASE = Duration.ofMinutes(10);

	/** A class needs this many samples for its priors to be used. */
	public static final int MIN_SAMPLES = 30;

	private static final String RETURNING = """
		RETURNING t.id, t.source_id, t.kind, t.uri, t.ref_id, t.parent_id, t.class, t.status,
			t.scheduled_at, t.last_fetched_at, t.last_observed_at, t.first_seen_at, t.attempts, t.fail_count,
			t.observations, t.changes, t.exposure, t.hint_trials, t.hint_hits, t.hint_pending,
			t.last_fetch_hinted, t.last_version, t.expected_change_at, t.payload, t.state
		""";

	private final DSLContext ctx;

	public TrackedEntryRepository(DSLContext ctx) {
		this.ctx = ctx;
	}

	private static double seconds(Duration duration) {
		return duration.toNanos() / 1e9;
	}

	/**
	 * The condition of every non-worker writer of {@code scheduled_at}: the entry is neither leased
	 * nor due within a lease. A leased entry looks like one due soon.
	 */
	static String idle(String column) {
		return "(" + column + " > now() + make_interval(secs => " + seconds(LEASE) + "))";
	}

	/** Plain SQL would bind it as a string. */
	private static Param<OffsetDateTime> token(OffsetDateTime token) {
		return DSL.val(token, SQLDataType.TIMESTAMPWITHTIMEZONE);
	}
	
	private static TrackedEntry entry(TrackedEntryRecord r, String source) {
		return new TrackedEntry(
			r.getId(), r.getSourceId(), source, r.getKind(), r.getUri(), r.getRefId(), r.getParentId(),
			r.getClass_(), r.getScheduledAt(), r.getLastFetchedAt(), r.getLastObservedAt(), r.getFirstSeenAt(),
			r.getAttempts(), r.getFailCount(),
			new Stats(r.getObservations(), r.getChanges(), r.getExposure(), r.getHintTrials(), r.getHintHits()),
			r.getHintPending(), r.getExpectedChangeAt(), payload(r.getPayload()), state(r.getState())
		);
	}

	private static JSONCollection state(JSONB stored) {
		return stored == null ? null : JSON.read(stored.data());
	}

	private static Payload payload(JSONB stored) {
		return stored == null ? Payload.EMPTY : Payload.fromJSON(JSON.read(stored.data()));
	}

	private List<TrackedEntry> entries(org.jooq.Result<Record> result, Map<Short, String> sources) {
		List<TrackedEntry> entries = new ArrayList<>(result.size());

		for(Record record : result) {
			TrackedEntryRecord r = record.into(TRACKED_ENTRY);
			String source = sources.get(r.getSourceId());

			if(source != null) {
				entries.add(entry(r, source));
			}
		}

		return entries;
	}

	// ----- Setup

	/** Creates the source's stats, maintenance and seed entries if missing. */
	public void ensureSource(short sourceId, Map<String, List<URI>> seeds) {
		ctx.insertInto(SOURCE_STATS, SOURCE_STATS.SOURCE_ID).values(sourceId)
			.onConflictDoNothing()
			.execute();

		ctx.execute("""
			INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at)
			VALUES (?, ?, NULL, ?, now())
			ON CONFLICT ON CONSTRAINT tracked_entry_identity DO NOTHING
			""", sourceId, KIND_MAINTENANCE, KIND_MAINTENANCE);

		for(Map.Entry<String, List<URI>> seed : seeds.entrySet()) {
			for(URI uri : seed.getValue()) {
				ctx.execute("""
					INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at)
					VALUES (?, ?, ?, ?, now())
					ON CONFLICT ON CONSTRAINT tracked_entry_identity DO NOTHING
					""", sourceId, seed.getKey(), uri.toString(), seed.getKey());
			}
		}
	}

	// ----- Claiming

	/**
	 * Claims up to {@code limit} due entries of the source, except maintenance, interleaving fetched
	 * and never fetched ones so neither starves.
	 */
	public List<TrackedEntry> claim(short sourceId, String source, int limit) {
		org.jooq.Result<Record> result = ctx.fetch("""
			WITH due AS (
				SELECT id, scheduled_at FROM tracked_entry
				WHERE source_id = ? AND status = 'active' AND last_fetched_at IS NOT NULL
					AND scheduled_at <= now() AND kind <> ?
				ORDER BY scheduled_at
				LIMIT ?
				FOR UPDATE SKIP LOCKED
			), fresh AS (
				SELECT id, scheduled_at FROM tracked_entry
				WHERE source_id = ? AND status = 'active' AND last_fetched_at IS NULL
					AND scheduled_at <= now() AND kind <> ?
				ORDER BY scheduled_at
				LIMIT ?
				FOR UPDATE SKIP LOCKED
			), picked AS (
				SELECT id FROM (
					SELECT id, row_number() OVER (ORDER BY scheduled_at) AS rn FROM due
					UNION ALL
					SELECT id, row_number() OVER (ORDER BY scheduled_at) AS rn FROM fresh
				) x
				ORDER BY rn
				LIMIT ?
			)
			UPDATE tracked_entry t
			SET scheduled_at = now() + make_interval(secs => ?), attempts = t.attempts + 1
			WHERE t.id IN (SELECT id FROM picked)
			""" + RETURNING,
			sourceId, KIND_MAINTENANCE, limit,
			sourceId, KIND_MAINTENANCE, limit,
			limit, seconds(LEASE)
		);

		return entries(result, Map.of(sourceId, source));
	}

	/** Claims the due maintenance entries of the given sources. */
	public List<TrackedEntry> claimMaintenance(Map<Short, String> sources) {
		if(sources.isEmpty()) {
			return List.of();
		}

		org.jooq.Result<Record> result = ctx.fetch("""
			UPDATE tracked_entry t
			SET scheduled_at = now() + make_interval(secs => ?), attempts = t.attempts + 1
			WHERE t.id IN (
				SELECT id FROM tracked_entry
				WHERE kind = ? AND status = 'active' AND scheduled_at <= now()
					AND source_id = ANY(?::smallint[])
				FOR UPDATE SKIP LOCKED
			)
			""" + RETURNING,
			seconds(LEASE), KIND_MAINTENANCE, sources.keySet().toArray(Short[]::new)
		);

		return entries(result, sources);
	}

	// ----- Completion (guarded by the token)

	/**
	 * Completes a successful fetch.
	 *
	 * @return {@code false} if the lease was lost or the entry deactivated, the caller must then
	 *         roll back
	 */
	public boolean complete(
		TrackedEntry entry,
		Duration interval,
		String entryClass,
		Long refId,
		Stats stats,
		boolean hinted,
		OffsetDateTime expectedChangeAt,
		Outcome.StateChange state
	) {
		return ctx.execute("""
			UPDATE tracked_entry SET
				scheduled_at = now() + make_interval(secs => ?),
				last_fetched_at = now(),
				last_observed_at = now(),
				expected_change_at = ?::timestamptz,
				attempts = 0,
				fail_count = 0,
				class = ?,
				ref_id = COALESCE(?, ref_id),
				observations = ?,
				changes = ?,
				exposure = ?,
				hint_trials = ?,
				hint_hits = ?,
				hint_pending = false,
				last_fetch_hinted = ?,
				state = CASE WHEN ? THEN ?::jsonb ELSE state END
			WHERE id = ? AND scheduled_at = ?::timestamptz AND status = 'active'
			""",
			seconds(interval), DSL.val(expectedChangeAt, SQLDataType.TIMESTAMPWITHTIMEZONE), entryClass, refId,
			stats.observations(), stats.changes(), stats.exposure(), stats.hintTrials(), stats.hintHits(),
			hinted, state != null, json(state), entry.id(), token(entry.token())
		) > 0;
	}

	/**
	 * Completes a fetch without counting it: only the schedule moves.
	 *
	 * @return see {@link #complete}
	 */
	public boolean defer(TrackedEntry entry, Duration gap, Outcome.StateChange state) {
		return ctx.execute("""
			UPDATE tracked_entry SET
				scheduled_at = now() + make_interval(secs => ?),
				last_fetched_at = now(),
				attempts = 0,
				fail_count = 0,
				state = CASE WHEN ? THEN ?::jsonb ELSE state END
			WHERE id = ? AND scheduled_at = ?::timestamptz AND status = 'active'
			""",
			seconds(gap), state != null, json(state), entry.id(), token(entry.token())
		) > 0;
	}

	/**
	 * Completes a claim of an entry that goes on at once: only the state and the schedule move, the
	 * fetch is neither counted nor remembered.
	 *
	 * @return see {@link #complete}
	 */
	public boolean continueLater(TrackedEntry entry, Outcome.StateChange state) {
		return ctx.execute("""
			UPDATE tracked_entry SET
				scheduled_at = now(),
				attempts = 0,
				fail_count = 0,
				state = CASE WHEN ? THEN ?::jsonb ELSE state END
			WHERE id = ? AND scheduled_at = ?::timestamptz AND status = 'active'
			""",
			state != null, json(state), entry.id(), token(entry.token())
		) > 0;
	}

	private static String json(Outcome.StateChange state) {
		return state != null && state.value() != null ? state.value().toString(true) : null;
	}

	/**
	 * Completes a failed fetch, retried after the backoff.
	 *
	 * @return see {@link #complete}
	 */
	public boolean fail(TrackedEntry entry, Duration backoff) {
		return ctx.execute("""
			UPDATE tracked_entry SET
				scheduled_at = now() + make_interval(secs => ?),
				attempts = 0,
				fail_count = fail_count + 1
			WHERE id = ? AND scheduled_at = ?::timestamptz AND status = 'active'
			""",
			seconds(backoff), entry.id(), token(entry.token())
		) > 0;
	}

	/** Makes the claimed entries due right away. */
	public int release(List<TrackedEntry> entries) {
		int released = 0;

		for(TrackedEntry entry : entries) {
			released += ctx.execute("""
				UPDATE tracked_entry SET scheduled_at = now(), attempts = GREATEST(attempts - 1, 0)
				WHERE id = ? AND scheduled_at = ?::timestamptz
				""",
				entry.id(), token(entry.token())
			);
		}

		return released;
	}

	// ----- Discovery

	private static String[] uris(List<Listed> children) {
		return children.stream().map((c) -> c.uri().toString()).toArray(String[]::new);
	}

	private static String[] versions(List<Listed> children) {
		return children.stream().map(Listed::version).toArray(String[]::new);
	}
	
	/** Canonical JSON, {@code null} for an empty payload. */
	private static String[] payloads(List<Listed> children) {
		return children.stream()
			.map((c) -> c.payload().isEmpty() ? null : c.payload().toJSON().toString(true))
			.toArray(String[]::new);
	}

	/** Plain SQL would bind them as strings. */
	private static Param<OffsetDateTime[]> changedAts(List<Listed> children) {
		OffsetDateTime[] changedAts = children.stream().map(Listed::changedAt).toArray(OffsetDateTime[]::new);
		return DSL.val(changedAts, SQLDataType.TIMESTAMPWITHTIMEZONE.array());
	}

	private static TrackedEntryEvent.Change change(Record r, String source) {
		String uri = r.get("uri", String.class);
		return new TrackedEntryEvent.Change(
			source, r.get("kind", String.class), uri == null ? null : URI.create(uri), r.get("ref_id", Long.class)
		);
	}

	/**
	 * Records the children's changed versions. A change is a hint if a previous version was known,
	 * the child was fetched before and the change, if its time is known, is after that fetch. A
	 * hinted idle child becomes due when the scheduler says, never later. Due times are computed by
	 * the database, the scheduler returns only durations.
	 *
	 * @return the number of hints
	 */
	private int applyHints(
		TrackedEntry parent,
		String childKind,
		String[] uris,
		String[] versions,
		Param<OffsetDateTime[]> changedAts,
		HintScheduler hints
	) {
		org.jooq.Result<Record> changed = ctx.fetch("""
			SELECT DISTINCT ON (t.id) t.*, i.version AS new_version, i.changed_at AS new_changed_at,
				(t.last_version IS NOT NULL AND t.last_observed_at IS NOT NULL
					AND (i.changed_at IS NULL OR i.changed_at > t.last_observed_at)) AS is_hint
			FROM tracked_entry t
			JOIN unnest(?::text[], ?::text[], ?::timestamptz[]) AS i(uri, version, changed_at) ON i.uri = t.uri
			WHERE t.source_id = ? AND t.kind = ? AND t.status = 'active'
				AND i.version IS NOT NULL AND t.last_version IS DISTINCT FROM i.version
			ORDER BY t.id, i.changed_at DESC NULLS LAST
			""", uris, versions, changedAts, parent.sourceId(), childKind
		);

		if(changed.isEmpty()) {
			return 0;
		}

		int size = changed.size();
		Long[] ids = new Long[size];
		String[] newVersions = new String[size];
		OffsetDateTime[] newChangedAts = new OffsetDateTime[size];
		Boolean[] hinted = new Boolean[size];
		Boolean[] atChange = new Boolean[size];
		Double[] delays = new Double[size];
		Double[] maxDelays = new Double[size];
		int count = 0;

		for(int i = 0; i < size; ++i) {
			Record record = changed.get(i);
			TrackedEntryRecord r = record.into(TRACKED_ENTRY);
			boolean hint = Boolean.TRUE.equals(record.get("is_hint", Boolean.class));
			ids[i] = r.getId();
			newVersions[i] = record.get("new_version", String.class);
			newChangedAts[i] = record.get("new_changed_at", OffsetDateTime.class);
			hinted[i] = hint;
			atChange[i] = false;

			if(hint) {
				RevisitPolicy.HintDue due = hints.due(entry(r, parent.source()));
				atChange[i] = due.atChange();
				delays[i] = due.atChange() ? null : seconds(due.afterLastFetch());
				maxDelays[i] = due.maxDelay() == null ? null : seconds(due.maxDelay());
				++count;
			}
		}

		ctx.execute("""
			UPDATE tracked_entry t SET
				last_version = u.version,
				hint_pending = t.hint_pending OR u.hinted,
				scheduled_at = CASE
					WHEN u.hinted AND %s THEN LEAST(t.scheduled_at, CASE
						WHEN u.at_change THEN COALESCE(u.changed_at, now())
						-- LEAST ignores the NULL of no limit
						ELSE LEAST(
							t.last_observed_at + make_interval(secs => u.delay),
							COALESCE(u.changed_at, now()) + make_interval(secs => u.max_delay)
						)
					END)
					ELSE t.scheduled_at
				END
			FROM unnest(
				?::bigint[], ?::text[], ?::timestamptz[], ?::boolean[], ?::boolean[], ?::double precision[],
				?::double precision[]
			) AS u(id, version, changed_at, hinted, at_change, delay, max_delay)
			WHERE t.id = u.id
			""".formatted(idle("t.scheduled_at")),
			ids, newVersions, DSL.val(newChangedAts, SQLDataType.TIMESTAMPWITHTIMEZONE.array()),
			hinted, atChange, delays, maxDelays
		);

		return count;
	}

	/**
	 * Stores the changed payloads, an empty one clears. An idle child becomes due now, it is not a
	 * hint.
	 *
	 * @return the number of children changed
	 */
	private int applyPayloads(short sourceId, String childKind, String[] uris, String[] payloads) {
		return ctx.execute("""
			UPDATE tracked_entry t SET
				payload = i.payload::jsonb,
				scheduled_at = CASE WHEN %s THEN now() ELSE t.scheduled_at END
			FROM (
				SELECT DISTINCT ON (u.uri) u.uri, u.payload
				FROM unnest(?::text[], ?::text[]) WITH ORDINALITY AS u(uri, payload, n)
				ORDER BY u.uri, u.n
			) AS i
			WHERE t.source_id = ? AND t.kind = ? AND t.uri = i.uri AND t.status = 'active'
				AND t.payload IS DISTINCT FROM i.payload::jsonb
			""".formatted(idle("t.scheduled_at")), uris, payloads, sourceId, childKind
		);
	}

	/** @see EntryContext.Discovery#sync(String, List) */
	public EntryContext.Result syncChildren(
		TrackedEntry parent,
		String childKind,
		List<Listed> children,
		HintScheduler hints,
		Consumer<TrackedEntryEvent.Change> reactivated,
		Consumer<TrackedEntryEvent.Change> deactivated
	) {
		if(children.isEmpty()) {
			int active = ctx.fetchCount(
				TRACKED_ENTRY,
				TRACKED_ENTRY.PARENT_ID.eq(parent.id()).and(TRACKED_ENTRY.STATUS.eq(TrackedStatus.active))
			);

			if(active > 0) {
				throw new IllegalStateException(
					"Empty listing of " + parent + " would deactivate " + active + " entries"
				);
			}
		}

		String[] uris = uris(children);
		String[] versions = versions(children);
		String[] payloads = payloads(children);
		Param<OffsetDateTime[]> changedAts = changedAts(children);
		short sourceId = parent.sourceId();

		// Removed entries that reappeared
		List<TrackedEntryEvent.Change> reactivations = ctx.fetch("""
			UPDATE tracked_entry t SET status = 'active', scheduled_at = now(), parent_id = ?, payload = i.payload::jsonb
			FROM (
				SELECT DISTINCT ON (u.uri) u.uri, u.payload
				FROM unnest(?::text[], ?::text[]) WITH ORDINALITY AS u(uri, payload, n)
				ORDER BY u.uri, u.n
			) AS i
			WHERE t.source_id = ? AND t.kind = ? AND t.uri = i.uri AND t.status = 'inactive'
			RETURNING t.id, t.kind, t.uri, t.ref_id
			""", parent.id(), uris, payloads, sourceId, childKind
		).map((r) -> change(r, parent.source()));

		int updated = applyPayloads(sourceId, childKind, uris, payloads);
		int hinted = applyHints(parent, childKind, uris, versions, changedAts, hints);

		int inserted = ctx.execute("""
			INSERT INTO tracked_entry (source_id, kind, uri, parent_id, class, scheduled_at, last_version, payload)
			SELECT DISTINCT ON (i.uri) ?, ?, i.uri, ?, ?, now(), i.version, i.payload::jsonb
			FROM unnest(?::text[], ?::text[], ?::text[]) WITH ORDINALITY AS i(uri, version, payload, n)
			ORDER BY i.uri, i.n
			ON CONFLICT ON CONSTRAINT tracked_entry_identity DO NOTHING
			""", sourceId, childKind, parent.id(), childKind, uris, versions, payloads
		);

		List<TrackedEntryEvent.Change> deactivations = ctx.fetch("""
			UPDATE tracked_entry t SET status = 'inactive'
			WHERE t.parent_id = ? AND t.status = 'active'
				AND NOT EXISTS (SELECT 1 FROM unnest(?::text[]) AS i(uri) WHERE i.uri = t.uri)
			RETURNING t.id, t.kind, t.uri, t.ref_id
			""", parent.id(), uris
		).map((r) -> change(r, parent.source()));

		reactivations.forEach(reactivated);
		deactivations.forEach(deactivated);

		return new EntryContext.Result(inserted, reactivations.size(), hinted, deactivations.size(), updated);
	}

	/**
	 * Creates the child entry if missing, due now.
	 *
	 * @return whether it was created
	 */
	public boolean ensureChild(TrackedEntry parent, String childKind, URI uri, String entryClass, Long refId) {
		return ctx.execute("""
			INSERT INTO tracked_entry (source_id, kind, uri, ref_id, parent_id, class, scheduled_at)
			VALUES (?, ?, ?, ?, ?, ?, now())
			ON CONFLICT ON CONSTRAINT tracked_entry_identity DO NOTHING
			""", parent.sourceId(), childKind, uri.toString(), refId, parent.id(), entryClass
		) > 0;
	}

	/**
	 * Sets the status of the entry of the kind and URI, a deactivated one loses its state, a
	 * reactivated one is due now.
	 *
	 * @return whether the entry exists
	 */
	public boolean setStatus(String source, String kind, URI uri, boolean active) {
		return ctx.execute(active
			? """
				UPDATE tracked_entry SET status = 'active', state = NULL, scheduled_at = now()
				WHERE source_id = (SELECT id FROM source WHERE name = ?) AND kind = ? AND uri = ? AND status = 'inactive'
				"""
			: """
				UPDATE tracked_entry SET status = 'inactive', state = NULL
				WHERE source_id = (SELECT id FROM source WHERE name = ?) AND kind = ? AND uri = ? AND status = 'active'
				""",
			source, kind, uri.toString()
		) > 0;
	}

	/** Resets the state too. A leased or soon due entry is left as it is. */
	public boolean makeDueIfActive(String source, String kind, URI uri) {
		return ctx.execute("""
			UPDATE tracked_entry t SET scheduled_at = now(), state = NULL
			WHERE t.source_id = (SELECT id FROM source WHERE name = ?) AND t.kind = ? AND t.uri = ?
				AND t.status = 'active' AND %s
			""".formatted(idle("t.scheduled_at")), source, kind, uri.toString()
		) > 0;
	}

	// ----- Run modes

	/** Makes all idle active entries of the sources due now, except maintenance. */
	public int makeAllDue(Short[] sourceIds) {
		return ctx.execute("""
			UPDATE tracked_entry t SET scheduled_at = now()
			WHERE t.status = 'active' AND t.kind <> ? AND t.source_id = ANY(?::smallint[]) AND %s
			""".formatted(idle("t.scheduled_at")),
			KIND_MAINTENANCE, sourceIds
		);
	}

	/** @return the active entries of the source and kind, after the given ID, ordered by ID */
	public List<TrackedEntry> activeEntries(short sourceId, String source, String kind, long afterId, int limit) {
		org.jooq.Result<TrackedEntryRecord> result = ctx.selectFrom(TRACKED_ENTRY)
			.where(
				TRACKED_ENTRY.SOURCE_ID.eq(sourceId),
				TRACKED_ENTRY.KIND.eq(kind),
				TRACKED_ENTRY.STATUS.eq(TrackedStatus.active),
				TRACKED_ENTRY.ID.gt(afterId)
			)
			.orderBy(TRACKED_ENTRY.ID)
			.limit(limit)
			.fetch();

		List<TrackedEntry> entries = new ArrayList<>(result.size());

		for(TrackedEntryRecord r : result) {
			// Not claimed, the token is informative only
			entries.add(entry(r, source));
		}

		return entries;
	}

	// ----- Statistics

	public SourceStatsRecord sourceStats(short sourceId) {
		return ctx.selectFrom(SOURCE_STATS).where(SOURCE_STATS.SOURCE_ID.eq(sourceId)).fetchSingle();
	}

	public Map<String, ClassStatsRecord> classStats(short sourceId) {
		Map<String, ClassStatsRecord> stats = new LinkedHashMap<>();

		for(ClassStatsRecord record : ctx.selectFrom(CLASS_STATS).where(CLASS_STATS.SOURCE_ID.eq(sourceId)).fetch()) {
			stats.put(record.getClass_(), record);
		}

		return stats;
	}

	/** Streams the source's active fetched entries, except maintenance. */
	public void forEachLearned(short sourceId, Consumer<TrackedEntryRecord> action) {
		try(Cursor<TrackedEntryRecord> cursor = ctx.selectFrom(TRACKED_ENTRY)
				.where(
					TRACKED_ENTRY.SOURCE_ID.eq(sourceId),
					TRACKED_ENTRY.STATUS.eq(TrackedStatus.active),
					TRACKED_ENTRY.LAST_FETCHED_AT.isNotNull(),
					TRACKED_ENTRY.KIND.ne(KIND_MAINTENANCE)
				)
				.fetchSize(1000)
				.fetchLazy()) {
			for(TrackedEntryRecord record : cursor) {
				action.accept(record);
			}
		}
	}

	/** Replaces the source's learned priors, keeping the hand-set columns. */
	public void saveClassStats(short sourceId, Map<String, ClassPriors> priors, OffsetDateTime now) {
		for(Map.Entry<String, ClassPriors> entry : priors.entrySet()) {
			ClassPriors p = entry.getValue();
			ctx.insertInto(CLASS_STATS)
				.set(CLASS_STATS.SOURCE_ID, sourceId)
				.set(CLASS_STATS.CLASS, entry.getKey())
				.set(CLASS_STATS.LAMBDA_PRIOR, p.lambda())
				.set(CLASS_STATS.TRUST_PRIOR, p.trust())
				.set(CLASS_STATS.SAMPLE_COUNT, p.samples())
				.set(CLASS_STATS.UPDATED_AT, now)
				.onConflict(CLASS_STATS.SOURCE_ID, CLASS_STATS.CLASS)
				.doUpdate()
				.set(CLASS_STATS.LAMBDA_PRIOR, p.lambda())
				.set(CLASS_STATS.TRUST_PRIOR, p.trust())
				.set(CLASS_STATS.SAMPLE_COUNT, p.samples())
				.set(CLASS_STATS.UPDATED_AT, now)
				.execute();
		}

		// Classes without learned entries
		ctx.update(CLASS_STATS)
			.set(CLASS_STATS.SAMPLE_COUNT, 0)
			.set(CLASS_STATS.UPDATED_AT, now)
			.where(CLASS_STATS.SOURCE_ID.eq(sourceId), CLASS_STATS.CLASS.notIn(priors.keySet()))
			.execute();
	}

	public void saveSourceStats(short sourceId, double n, double s, Duration lag, OffsetDateTime now) {
		ctx.update(SOURCE_STATS)
			.set(SOURCE_STATS.N, n)
			.set(SOURCE_STATS.S, s)
			.set(SOURCE_STATS.LAG, lag)
			.set(SOURCE_STATS.UPDATED_AT, now)
			.where(SOURCE_STATS.SOURCE_ID.eq(sourceId))
			.execute();
	}

	/** @return how long the source's oldest due entry is overdue, except maintenance */
	public Duration lag(short sourceId) {
		Double seconds = ctx.fetchOne("""
			SELECT EXTRACT(EPOCH FROM now() - min(scheduled_at))::double precision FROM tracked_entry
			WHERE source_id = ? AND status = 'active' AND last_fetched_at IS NOT NULL
				AND scheduled_at <= now() AND kind <> ?
			""", sourceId, KIND_MAINTENANCE).get(0, Double.class);
		return seconds == null ? Duration.ZERO : Duration.ofMillis((long) (seconds * 1000.0));
	}

	/** @return the time until the source's next entry is due, except maintenance, {@code null} if none */
	public Duration untilDue(short sourceId) {
		// One lookup per claiming index
		Double seconds = ctx.fetchOne("""
			SELECT EXTRACT(EPOCH FROM LEAST(
				(SELECT scheduled_at FROM tracked_entry
				WHERE source_id = ? AND status = 'active' AND last_fetched_at IS NOT NULL AND kind <> ?
				ORDER BY scheduled_at LIMIT 1),
				(SELECT scheduled_at FROM tracked_entry
				WHERE source_id = ? AND status = 'active' AND last_fetched_at IS NULL AND kind <> ?
				ORDER BY scheduled_at LIMIT 1)
			) - now())::double precision
			""", sourceId, KIND_MAINTENANCE, sourceId, KIND_MAINTENANCE).get(0, Double.class);
		return seconds == null ? null : Duration.ofMillis((long) (seconds * 1000.0));
	}

	/**
	 * Pulls in the class' entries scheduled later than {@code max} after their last observation, e.g. after
	 * the maximum interval shrank. Leaves leased entries alone.
	 */
	public int pullIn(short sourceId, String entryClass, Duration max) {
		return ctx.execute("""
			UPDATE tracked_entry t SET scheduled_at = t.last_observed_at + make_interval(secs => ?)
			WHERE t.source_id = ? AND t.class = ? AND t.status = 'active' AND t.last_observed_at IS NOT NULL
				AND t.scheduled_at > t.last_observed_at + make_interval(secs => ?) AND %s
			""".formatted(idle("t.scheduled_at")),
			seconds(max), sourceId, entryClass, seconds(max) * (1.0 + RevisitPolicy.JITTER)
		);
	}

	/** When a hinted child is due, see {@link RevisitPolicy#hintDue(double, double, double)}. */
	@FunctionalInterface
	public static interface HintScheduler {

		RevisitPolicy.HintDue due(TrackedEntry child);
	}

	/**
	 * @param lambda  the pooled change rate, {@code null} if nothing was observed
	 * @param trust   the pooled hint trust, {@code null} if no hint was tried
	 * @param samples the number of entries
	 */
	public static final record ClassPriors(Double lambda, Double trust, int samples) {
	}
}
