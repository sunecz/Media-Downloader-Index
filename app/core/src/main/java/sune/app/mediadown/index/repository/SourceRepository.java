package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.SOURCE;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import sune.app.mediadown.index.db.support.Upserts;

@Repository
public class SourceRepository {
	
	// Sources are never removed, so their IDs can be cached
	private final Map<String, Short> ids = new ConcurrentHashMap<>();
	private final DSLContext ctx;
	
	public SourceRepository(DSLContext ctx) {
		this.ctx = ctx;
	}
	
	private short select(String name) {
		return ctx.select(SOURCE.ID).from(SOURCE).where(SOURCE.NAME.eq(name)).fetchSingle().value1();
	}
	
	/** Creates the source if it does not exist yet, or updates its title. */
	public short register(String name, String title) {
		Upserts.updateIfChanged(
			ctx.insertInto(SOURCE, SOURCE.NAME, SOURCE.TITLE).values(name, title).onConflict(SOURCE.NAME),
			List.of(SOURCE.TITLE)
		).execute();
		
		short id = select(name);
		ids.put(name, id);
		return id;
	}
	
	public short idOf(String name) {
		return ids.computeIfAbsent(name, (n) -> Upserts.selectOrInsert(
			ctx,
			ctx.insertInto(SOURCE, SOURCE.NAME).values(n).onConflict(SOURCE.NAME).doNothing(),
			SOURCE.ID,
			SOURCE.NAME.eq(n)
		));
	}
}
