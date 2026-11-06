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
}
