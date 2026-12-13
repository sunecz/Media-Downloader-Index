package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.EPISODE;
import static sune.app.mediadown.index.db.Tables.PROGRAM;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import sune.app.mediadown.index.db.support.Uid;
import sune.app.mediadown.index.db.support.Upserts;
import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;

@Repository
public class EpisodeRepository {

	public static final Duration DEFAULT_FULL_REFRESH = Duration.ofDays(7);

	private static final int DEACTIVATE_BATCH = 10_000;

	// A change of any of these is a content change
	private static final List<Field<?>> CONTENT = List.of(
		EPISODE.PROGRAM_ID,
		EPISODE.TITLE,
		EPISODE.DESCRIPTION,
		EPISODE.IMAGE,
		EPISODE.SEASON,
		EPISODE.NUMBER,
		EPISODE.DATE_PUBLISHED,
		EPISODE.DURATION,
		EPISODE.AVAILABILITY,
		EPISODE.EXTRA,
		EPISODE.ACTIVE
	);

	private final DSLContext ctx;
	private final Duration fullRefresh;

	public EpisodeRepository(DSLContext ctx) {
		this(ctx, DEFAULT_FULL_REFRESH);
	}

	@Autowired
	public EpisodeRepository(
		DSLContext ctx,
		@Value("${app.episodes.full-refresh:P7D}") Duration fullRefresh
	) {
		if(fullRefresh.isNegative()) {
			throw new IllegalArgumentException("Negative full refresh interval: " + fullRefresh);
		}

		this.ctx = ctx;
		this.fullRefresh = fullRefresh;
	}

	static sune.app.mediadown.index.db.enums.EpisodeAvailability dbAvailability(EpisodeAvailability availability) {
		if(availability == null) {
			return null;
		}

		return switch(availability) {
			case FREE -> sune.app.mediadown.index.db.enums.EpisodeAvailability.free;
			case ACCOUNT -> sune.app.mediadown.index.db.enums.EpisodeAvailability.account;
			case PAID -> sune.app.mediadown.index.db.enums.EpisodeAvailability.paid;
			case UNAVAILABLE -> sune.app.mediadown.index.db.enums.EpisodeAvailability.unavailable;
		};
	}

	private static Map<Field<?>, Object> contentValues(Episode episode, long programId) {
		Map<Field<?>, Object> values = new LinkedHashMap<>();
		values.put(EPISODE.PROGRAM_ID, programId);
		values.put(EPISODE.TITLE, episode.title());
		values.put(EPISODE.DESCRIPTION, episode.description());
		values.put(EPISODE.IMAGE, episode.image());
		values.put(EPISODE.SEASON, episode.season());
		values.put(EPISODE.NUMBER, episode.number());
		values.put(EPISODE.DATE_PUBLISHED, episode.datePublished());
		values.put(EPISODE.DURATION, episode.duration());
		values.put(EPISODE.AVAILABILITY, dbAvailability(episode.availability()));
		values.put(EPISODE.EXTRA, JSONB.valueOf(episode.extra().toString(true)));
		values.put(EPISODE.ACTIVE, episode.active());
		return values;
	}

	/** @return how often a series is listed in full */
	public Duration fullRefresh() {
		return fullRefresh;
	}

	/**
	 * The state of the series' episodes.
	 *
	 * @param fullSyncedAt when all the episodes were last listed, {@code null} if never
	 * @param known        URIs of the stored active episodes
	 */
	public record State(OffsetDateTime fullSyncedAt, Set<URI> known) {

		public State {
			known = Set.copyOf(known);
		}

		/** @return whether the series is due to be listed in full */
		public boolean fullDue(OffsetDateTime now, Duration refresh) {
			return fullSyncedAt == null || !fullSyncedAt.plus(refresh).isAfter(now);
		}
	}

	/** @return the state of the series' episodes, an empty one if the series is not stored */
	public State state(URI programUri) {
		var program = ctx.select(PROGRAM.ID, PROGRAM.EPISODES_FULL_SYNCED_AT)
			.from(PROGRAM)
			.where(PROGRAM.URI.eq(programUri))
			.fetchOne();

		if(program == null) {
			return new State(null, Set.of());
		}

		Set<URI> known = ctx.select(EPISODE.URI)
			.from(EPISODE)
			.where(EPISODE.PROGRAM_ID.eq(program.value1()), EPISODE.ACTIVE.isTrue())
			.fetchSet(EPISODE.URI);
		return new State(program.value2(), known);
	}

	/**
	 * Inserts or updates the series' episodes. Must be run in a transaction.
	 *
	 * @param source        the series' source
	 * @param full          whether the episodes are the whole series, the stored ones missing
	 *                      from them are then deactivated
	 * @param keepSyncState whether to keep the series' episode sync timestamps
	 * @return {@code true} if the dataset changed, the series' {@code modified_at} is then bumped
	 */
	public boolean sync(
		long programId,
		String source,
		List<Episode> episodes,
		boolean full,
		OffsetDateTime now,
		boolean keepSyncState
	) {
		boolean changed = false;
		Set<URI> listed = new HashSet<>();

		for(Episode episode : episodes) {
			Map<Field<?>, Object> values = new LinkedHashMap<>();
			values.put(EPISODE.UID, Uid.of(Uid.KIND_EPISODE, source, episode.uri().toString()));
			values.put(EPISODE.URI, episode.uri());
			values.putAll(contentValues(episode, programId));
			values.put(EPISODE.MODIFIED_AT, now);

			// The UID is set on insert only, it is never updated
			changed |= Upserts.upsertIfChanged(
				ctx, EPISODE, values, List.of(EPISODE.URI), CONTENT, EPISODE.ID
			).isPresent();
			listed.add(episode.uri());
		}

		if(full) {
			changed |= deactivateMissing(programId, listed, now);
		}

		Map<Field<?>, Object> program = new LinkedHashMap<>();

		if(!keepSyncState) {
			program.put(PROGRAM.EPISODES_SYNCED_AT, now);

			if(full) {
				program.put(PROGRAM.EPISODES_FULL_SYNCED_AT, now);
			}
		}

		if(changed) {
			program.put(PROGRAM.MODIFIED_AT, now);
		}

		if(!program.isEmpty()) {
			ctx.update(PROGRAM).set(program).where(PROGRAM.ID.eq(programId)).execute();
		}

		return changed;
	}

	private boolean deactivateMissing(long programId, Set<URI> listed, OffsetDateTime now) {
		List<Long> missing = new ArrayList<>();

		for(var episode : ctx.select(EPISODE.ID, EPISODE.URI)
				.from(EPISODE)
				.where(EPISODE.PROGRAM_ID.eq(programId), EPISODE.ACTIVE.isTrue())
				.fetch()) {
			if(!listed.contains(episode.value2())) {
				missing.add(episode.value1());
			}
		}

		for(int from = 0; from < missing.size(); from += DEACTIVATE_BATCH) {
			List<Long> batch = missing.subList(from, Math.min(from + DEACTIVATE_BATCH, missing.size()));
			ctx.update(EPISODE)
				.set(EPISODE.ACTIVE, false)
				.set(EPISODE.MODIFIED_AT, now)
				.where(EPISODE.ID.in(batch))
				.execute();
		}

		return !missing.isEmpty();
	}
}
