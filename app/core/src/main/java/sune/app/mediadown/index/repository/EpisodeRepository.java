package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.EPISODE;
import static sune.app.mediadown.index.db.Tables.PROGRAM;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import sune.app.mediadown.index.db.support.Uid;
import sune.app.mediadown.index.db.support.Upserts;
import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

@Repository
public class EpisodeRepository {

	private static final int BATCH = 10_000;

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

	@Autowired
	public EpisodeRepository(DSLContext ctx) {
		this.ctx = ctx;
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

	/** @return URIs of the stored active episodes of the series */
	public Set<URI> known(long programId) {
		return knownOf(List.of(programId));
	}
	
	/** @return URIs of the stored active episodes of the series */
	public Set<URI> knownOf(Collection<Long> programIds) {
		return ctx.select(EPISODE.URI)
			.from(EPISODE)
			.where(EPISODE.PROGRAM_ID.in(programIds), EPISODE.ACTIVE.isTrue())
			.fetchSet(EPISODE.URI);
	}

	/** @return the URI of the active program of each of the episodes, the ones not stored are absent */
	public Map<URI, URI> programsOf(Collection<URI> episodes) {
		if(episodes.isEmpty()) {
			return Map.of();
		}

		return ctx.select(EPISODE.URI, PROGRAM.URI)
			.from(EPISODE)
			.join(PROGRAM).on(PROGRAM.ID.eq(EPISODE.PROGRAM_ID))
			.where(EPISODE.URI.in(episodes), EPISODE.ACTIVE.isTrue(), PROGRAM.ACTIVE.isTrue())
			.fetchMap(EPISODE.URI, PROGRAM.URI);
	}

	public List<JSONCollection> extras(long programId) {
		return ctx.select(EPISODE.EXTRA)
			.from(EPISODE)
			.where(EPISODE.PROGRAM_ID.eq(programId), EPISODE.EXTRA.isNotNull())
			.fetch((r) -> JSON.read(r.get(EPISODE.EXTRA).data()));
	}

	/**
	 * Inserts or updates the listed episodes of the series, and marks all of them as seen by the
	 * pass. Must be run in a transaction.
	 *
	 * @param source the series' source
	 * @param seenAt the start of the pass that saw the episodes
	 * @return {@code true} if the dataset changed, the series' {@code modified_at} is then bumped
	 */
	public boolean syncSlice(
		long programId,
		String source,
		List<Episode> episodes,
		OffsetDateTime seenAt,
		OffsetDateTime now
	) {
		boolean changed = false;
		List<Long> changedIds = new ArrayList<>();
		List<URI> listed = new ArrayList<>();

		for(Episode episode : episodes) {
			Map<Field<?>, Object> values = new LinkedHashMap<>();
			values.put(EPISODE.UID, Uid.of(Uid.KIND_EPISODE, source, episode.uri().toString()));
			values.put(EPISODE.URI, episode.uri());
			values.putAll(contentValues(episode, programId));
			values.put(EPISODE.MODIFIED_AT, now);
			values.put(EPISODE.SYNCED_AT, seenAt);

			// The UID is set on insert only, it is never updated
			Optional<Long> id = Upserts.upsertIfChanged(
				ctx, EPISODE, values, List.of(EPISODE.URI), CONTENT, EPISODE.ID
			);
			id.ifPresent(changedIds::add);
			changed |= id.isPresent();
			listed.add(episode.uri());
		}

		for(int from = 0; from < changedIds.size(); from += BATCH) {
			ctx.update(EPISODE)
				.set(EPISODE.MODIFIED_AT, now)
				.where(EPISODE.ID.in(changedIds.subList(from, Math.min(from + BATCH, changedIds.size()))))
				.execute();
		}

		for(int from = 0; from < listed.size(); from += BATCH) {
			ctx.update(EPISODE)
				.set(EPISODE.SYNCED_AT, seenAt)
				.where(
					EPISODE.PROGRAM_ID.eq(programId),
					EPISODE.URI.in(listed.subList(from, Math.min(from + BATCH, listed.size()))),
					EPISODE.SYNCED_AT.lt(seenAt)
				)
				.execute();
		}

		if(changed) {
			ctx.update(PROGRAM).set(PROGRAM.MODIFIED_AT, now).where(PROGRAM.ID.eq(programId)).execute();
		}

		return changed;
	}

	/**
	 * Deactivates the active episodes of the series that the pass starting at {@code seenAt} did not
	 * see. Must be run in a transaction.
	 *
	 * @return {@code true} if any was deactivated, the series' {@code modified_at} is then bumped
	 */
	public boolean deactivateUnseen(Collection<Long> programIds, OffsetDateTime seenAt, OffsetDateTime now) {
		if(programIds.isEmpty()) {
			return false;
		}

		List<Long> affected = ctx.update(EPISODE)
			.set(EPISODE.ACTIVE, false)
			.set(EPISODE.MODIFIED_AT, now)
			.where(EPISODE.PROGRAM_ID.in(programIds), EPISODE.ACTIVE.isTrue(), EPISODE.SYNCED_AT.lt(seenAt))
			.returningResult(EPISODE.PROGRAM_ID)
			.fetch(EPISODE.PROGRAM_ID)
			.stream().distinct().toList();

		if(!affected.isEmpty()) {
			ctx.update(PROGRAM).set(PROGRAM.MODIFIED_AT, now).where(PROGRAM.ID.in(affected)).execute();
		}

		return !affected.isEmpty();
	}
}
