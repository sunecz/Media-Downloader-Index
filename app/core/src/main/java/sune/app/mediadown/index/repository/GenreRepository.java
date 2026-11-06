package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.GENRE;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import sune.app.mediadown.index.db.support.Upserts;

import sune.app.mediadown.index.entity.Genre;

@Repository
public class GenreRepository {
	
	private final DSLContext ctx;
	
	public GenreRepository(DSLContext ctx) {
		this.ctx = ctx;
	}
	
	/** Returns the ID of the genre with the same slug, creating it if it does not exist. */
	public int idOf(Genre genre) {
		return Upserts.selectOrInsert(
			ctx,
			ctx.insertInto(GENRE, GENRE.SLUG, GENRE.TITLE)
				.values(genre.slug(), genre.title())
				.onConflict(GENRE.SLUG)
				.doNothing(),
			GENRE.ID,
			GENRE.SLUG.eq(genre.slug())
		);
	}
}
