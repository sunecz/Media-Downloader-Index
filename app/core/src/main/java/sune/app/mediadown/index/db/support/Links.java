package sune.app.mediadown.index.db.support;

import static org.jooq.impl.DSL.row;

import java.util.ArrayList;
import java.util.List;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.RowN;
import org.jooq.Table;
import org.jooq.TableField;

/** Synchronization of the link (many-to-many) rows of a single owner. */
public final class Links {
	
	private Links() {
	}
	
	/**
	 * Makes the owner's links equal to the given rows. Links that are gone are deleted, new ones
	 * are inserted, and existing ones are updated only if any of the compared fields differ.
	 *
	 * @param ctx      Context to run the queries in.
	 * @param table    Link table.
	 * @param owner    Field referencing the owner.
	 * @param ownerId  The owner's ID.
	 * @param keys     Fields that, together with the owner field, form the primary key.
	 * @param compared Non-key fields to compare and update, may be empty.
	 * @param rows     Values of the {@code keys} followed by the {@code compared} fields.
	 * @return Number of affected rows, i.e. zero if nothing changed.
	 */
	public static <R extends Record, O> int sync(
		DSLContext ctx,
		Table<R> table,
		TableField<R, O> owner,
		O ownerId,
		List<? extends Field<?>> keys,
		List<? extends Field<?>> compared,
		List<List<?>> rows
	) {
		if(rows.isEmpty()) {
			return ctx.deleteFrom(table).where(owner.eq(ownerId)).execute();
		}
		
		List<RowN> keyRows = rows.stream().map((r) -> row(r.subList(0, keys.size()))).toList();
		int affected = ctx.deleteFrom(table)
			.where(owner.eq(ownerId))
			.and(row(keys).notIn(keyRows))
			.execute();
		
		List<Field<?>> fields = new ArrayList<>(1 + keys.size() + compared.size());
		fields.add(owner);
		fields.addAll(keys);
		fields.addAll(compared);
		
		List<RowN> valueRows = rows.stream().map((r) -> {
			List<Object> values = new ArrayList<>(1 + r.size());
			values.add(ownerId);
			values.addAll(r);
			return row(values);
		}).toList();
		
		List<Field<?>> conflictKey = new ArrayList<>(1 + keys.size());
		conflictKey.add(owner);
		conflictKey.addAll(keys);
		
		var insert = ctx.insertInto(table, fields)
			.valuesOfRows(valueRows)
			.onConflict(conflictKey);
		
		if(compared.isEmpty()) {
			affected += insert.doNothing().execute();
		} else {
			affected += Upserts.updateIfChanged(insert, compared).execute();
		}
		
		return affected;
	}
}
