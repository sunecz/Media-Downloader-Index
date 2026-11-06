package sune.app.mediadown.index.db.support;

import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.row;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.InsertOnConflictConditionStep;
import org.jooq.InsertOnConflictDoUpdateStep;
import org.jooq.InsertReturningStep;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.SelectConditionStep;
import org.jooq.Table;
import org.jooq.TableField;

public final class Upserts {

	private Upserts() {
	}

	/** Maps each field to its value in the row proposed for insertion. */
	public static Map<Field<?>, Field<?>> excludedValues(Collection<? extends Field<?>> fields) {
		Map<Field<?>, Field<?>> values = new LinkedHashMap<>();

		for(Field<?> field : fields) {
			values.put(field, excluded(field));
		}

		return values;
	}

	/** Condition that any of the fields differ from the row proposed for insertion. */
	public static Condition changed(Collection<? extends Field<?>> fields) {
		List<Field<?>> excludedFields = fields.stream().<Field<?>>map((f) -> excluded(f)).toList();
		return row(fields).isDistinctFrom(row(excludedFields));
	}

	/**
	 * Updates the fields of the conflicting row, but only if any of them differ.
	 * An unchanged row is not written at all.
	 */
	public static <R extends Record> InsertOnConflictConditionStep<R> updateIfChanged(
		InsertOnConflictDoUpdateStep<R> onConflict,
		Collection<? extends Field<?>> fields
	) {
		return onConflict.doUpdate()
			.set(excludedValues(fields))
			.where(changed(fields));
	}

	/**
	 * Returns the ID of the existing row, or inserts the row and returns its ID.
	 * The row is selected first, so an existing row is only read, not written.
	 *
	 * @param ctx      Context to run the queries in.
	 * @param insert   Insert that does nothing on a conflict. A row inserted concurrently
	 *                 between the select and the insert is then selected again.
	 * @param id       Field to return.
	 * @param existing Condition matching the existing row.
	 */
	public static <R extends Record, T> T selectOrInsert(
		DSLContext ctx,
		InsertReturningStep<R> insert,
		TableField<R, T> id,
		Condition existing
	) {
		SelectConditionStep<Record1<T>> select = ctx.select(id).from(id.getTable()).where(existing);
		return select.fetchOptional(id)
			.or(() -> insert.returningResult(id).fetchOptional(id))
			.orElseGet(() -> select.fetchSingle(id));
	}

	/**
	 * Inserts a row, or updates the conflicting one, but only if any of the compared fields
	 * differ. An unchanged row is not written at all.
	 *
	 * @param ctx         Context to run the query in.
	 * @param table       Table to insert into.
	 * @param values      All the values to insert.
	 * @param conflictKey Fields of the unique key that may conflict.
	 * @param compared    Fields that are compared and updated on a conflict.
	 * @param returning   Field to return.
	 * @return The returned field's value if the row was inserted or updated,
	 *         empty if the row exists and is unchanged.
	 */
	public static <R extends Record, T> Optional<T> upsertIfChanged(
		DSLContext ctx,
		Table<R> table,
		Map<? extends Field<?>, ?> values,
		Collection<? extends Field<?>> conflictKey,
		Collection<? extends Field<?>> compared,
		Field<T> returning
	) {
		return updateIfChanged(ctx.insertInto(table).set(values).onConflict(conflictKey), compared)
			.returningResult(returning)
			.fetchOptional()
			.map(Record1::value1);
	}
}
