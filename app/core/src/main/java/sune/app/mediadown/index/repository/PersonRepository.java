package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.PERSON;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import sune.app.mediadown.index.db.support.Uid;
import sune.app.mediadown.index.db.support.Upserts;
import sune.app.mediadown.index.entity.Person;

@Repository
public class PersonRepository {
	
	private final DSLContext ctx;
	
	public PersonRepository(DSLContext ctx) {
		this.ctx = ctx;
	}
	
	/** Returns the ID of the source's person with the same key, creating it if it does not exist. */
	public int idOf(short sourceId, String sourceName, Person person) {
		return Upserts.selectOrInsert(
			ctx,
			ctx.insertInto(PERSON, PERSON.UID, PERSON.SOURCE_ID, PERSON.KEY, PERSON.NAME)
				.values(
					Uid.of(Uid.KIND_PERSON, sourceName, person.key()),
					sourceId,
					person.key(),
					person.name()
				)
				.onConflict(PERSON.SOURCE_ID, PERSON.KEY)
				.doNothing(),
			PERSON.ID,
			PERSON.SOURCE_ID.eq(sourceId).and(PERSON.KEY.eq(person.key()))
		);
	}
}
