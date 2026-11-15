package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.DATASET_META;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

@Repository
public class DatasetMetaRepository {
	
	private final DSLContext ctx;
	
	public DatasetMetaRepository(DSLContext ctx) {
		this.ctx = ctx;
	}
	
	public int version() {
		return ctx.select(DATASET_META.VERSION).from(DATASET_META).fetchSingle().value1();
	}
	
	/** Increments the dataset version and returns the new one. */
	public int bump() {
		return ctx.update(DATASET_META)
			.set(DATASET_META.VERSION, DATASET_META.VERSION.plus(1))
			.returningResult(DATASET_META.VERSION)
			.fetchSingle()
			.value1();
	}

	/**
	 * Increments the dataset version if a program was modified after the last bump.
	 *
	 * @return the new version, {@code null} if not bumped
	 */
	public Integer bumpIfChanged() {
		return ctx.fetchOptional("""
			UPDATE dataset_meta d SET version = d.version + 1, bumped_at = m.newest
			FROM (SELECT max(modified_at) AS newest FROM program) m
			WHERE m.newest IS NOT NULL AND (d.bumped_at IS NULL OR m.newest > d.bumped_at)
			RETURNING d.version
			""")
			.map((r) -> r.get(0, Integer.class))
			.orElse(null);
	}
}
