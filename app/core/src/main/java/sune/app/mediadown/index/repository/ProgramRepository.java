package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.EPISODE;
import static sune.app.mediadown.index.db.Tables.PROGRAM;
import static sune.app.mediadown.index.db.Tables.PROGRAM_COUNTRY;
import static sune.app.mediadown.index.db.Tables.PROGRAM_CREDIT;
import static sune.app.mediadown.index.db.Tables.PROGRAM_GENRE;
import static sune.app.mediadown.index.db.Tables.SOURCE;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Condition;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

import sune.app.mediadown.index.db.support.Links;
import sune.app.mediadown.index.db.support.Uid;
import sune.app.mediadown.index.db.support.Upserts;
import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;

@Repository
public class ProgramRepository {

	private static final Logger logger = LoggerFactory.getLogger(ProgramRepository.class);

	// A change of any of these is a content change
	private static final List<Field<?>> CONTENT = List.of(
		PROGRAM.TYPE,
		PROGRAM.SOURCE_ID,
		PROGRAM.TITLE,
		PROGRAM.DESCRIPTION,
		PROGRAM.IMAGE,
		PROGRAM.YEAR,
		PROGRAM.AGE_RATING,
		PROGRAM.DATE_PUBLISHED,
		PROGRAM.DURATION,
		PROGRAM.START_DATE,
		PROGRAM.END_DATE,
		PROGRAM.NUMBER_OF_SEASONS,
		PROGRAM.NUMBER_OF_EPISODES,
		PROGRAM.AVAILABILITY,
		PROGRAM.EXTRA,
		PROGRAM.SOURCE_DATA,
		PROGRAM.SOURCE_DATA_FORMAT,
		PROGRAM.ACTIVE
	);

	private final DSLContext ctx;
	private final SourceRepository sources;
	private final GenreRepository genres;
	private final PersonRepository people;

	public ProgramRepository(
		DSLContext ctx,
		SourceRepository sources,
		GenreRepository genres,
		PersonRepository people
	) {
		this.ctx = ctx;
		this.sources = sources;
		this.genres = genres;
		this.people = people;
	}

	static sune.app.mediadown.index.db.enums.ProgramType dbType(ProgramType type) {
		return switch(type) {
			case MOVIE -> sune.app.mediadown.index.db.enums.ProgramType.movie;
			case TV_SERIES -> sune.app.mediadown.index.db.enums.ProgramType.tv_series;
		};
	}

	static sune.app.mediadown.index.db.enums.ProgramAvailability dbAvailability(ProgramAvailability availability) {
		if(availability == null) {
			return null;
		}

		return switch(availability) {
			case VOD -> sune.app.mediadown.index.db.enums.ProgramAvailability.vod;
			case EPG -> sune.app.mediadown.index.db.enums.ProgramAvailability.epg;
			case UNAVAILABLE -> sune.app.mediadown.index.db.enums.ProgramAvailability.unavailable;
		};
	}

	private static Short toShort(Integer value) {
		if(value == null) {
			return null;
		}

		if(value < Short.MIN_VALUE || value > Short.MAX_VALUE) {
			throw new IllegalArgumentException("Value out of the smallint range: " + value);
		}

		return value.shortValue();
	}

	private Map<Field<?>, Object> contentValues(Program program, short sourceId) {
		SourceData sourceData = program.sourceData();

		if(sourceData == null) {
			throw new IllegalArgumentException("Program has no source data: " + program.uri());
		}

		Map<Field<?>, Object> values = new LinkedHashMap<>();
		values.put(PROGRAM.TYPE, dbType(program.type()));
		values.put(PROGRAM.SOURCE_ID, sourceId);
		values.put(PROGRAM.TITLE, program.title());
		values.put(PROGRAM.DESCRIPTION, program.description());
		values.put(PROGRAM.IMAGE, program.image());
		values.put(PROGRAM.YEAR, toShort(program.year()));
		values.put(PROGRAM.AGE_RATING, toShort(program.ageRating()));
		values.put(PROGRAM.DATE_PUBLISHED, program instanceof Movie m ? m.datePublished() : null);
		values.put(PROGRAM.DURATION, program instanceof Movie m ? m.duration() : null);
		values.put(PROGRAM.START_DATE, program instanceof TVSeries s ? s.startDate() : null);
		values.put(PROGRAM.END_DATE, program instanceof TVSeries s ? s.endDate() : null);
		values.put(PROGRAM.NUMBER_OF_SEASONS, program instanceof TVSeries s ? s.numberOfSeasons() : null);
		values.put(PROGRAM.NUMBER_OF_EPISODES, program instanceof TVSeries s ? s.numberOfEpisodes() : null);
		values.put(PROGRAM.AVAILABILITY, dbAvailability(program.availability()));
		values.put(PROGRAM.EXTRA, JSONB.valueOf(program.extra().toString(true)));
		values.put(PROGRAM.SOURCE_DATA, JSONB.valueOf(sourceData.json()));
		values.put(PROGRAM.SOURCE_DATA_FORMAT, sourceData.format());
		values.put(PROGRAM.ACTIVE, program.active());
		return values;
	}

	private int syncGenres(long programId, Program program) {
		List<List<?>> rows = new ArrayList<>();

		for(Genre genre : program.genres()) {
			rows.add(List.of(genres.idOf(genre)));
		}

		return Links.sync(
			ctx, PROGRAM_GENRE, PROGRAM_GENRE.PROGRAM_ID, programId,
			List.of(PROGRAM_GENRE.GENRE_ID), List.of(), rows
		);
	}

	private int syncCountries(long programId, Program program) {
		List<List<?>> rows = new ArrayList<>();

		for(Country country : program.countries()) {
			rows.add(List.of(country.code()));
		}

		return Links.sync(
			ctx, PROGRAM_COUNTRY, PROGRAM_COUNTRY.PROGRAM_ID, programId,
			List.of(PROGRAM_COUNTRY.COUNTRY_CODE), List.of(), rows
		);
	}

	private void addCredits(
		List<List<?>> rows,
		String role,
		List<Person> credited,
		short sourceId,
		String sourceName
	) {
		short position = 0;

		for(Person person : credited) {
			rows.add(List.of(role, people.idOf(sourceId, sourceName, person), position++));
		}
	}

	private int syncCredits(long programId, Program program, short sourceId) {
		List<List<?>> rows = new ArrayList<>();
		program.credits().forEach((role, credited) -> addCredits(rows, role, credited, sourceId, program.source()));

		return Links.sync(
			ctx, PROGRAM_CREDIT, PROGRAM_CREDIT.PROGRAM_ID, programId,
			List.of(PROGRAM_CREDIT.ROLE, PROGRAM_CREDIT.PERSON_ID), List.of(PROGRAM_CREDIT.POSITION), rows
		);
	}

	/**
	 * Inserts or updates the program and its links. Must be run in a transaction.
	 *
	 * @return {@code true} if the dataset changed, i.e. the program is new, its content or links
	 *         changed, or it was inaccessible before.
	 */
	public boolean sync(Program program, OffsetDateTime now) {
		return sync(program, now, false, false);
	}

	/** As {@link #sync(Program, OffsetDateTime)}, a series with episodes may become a movie if they are replaced, else it is skipped. */
	public boolean sync(Program program, OffsetDateTime now, boolean replaceEpisodes) {
		return sync(program, now, false, replaceEpisodes);
	}

	/** As {@link #sync(Program, OffsetDateTime)}, but keeps the sync and inaccessible timestamps. */
	public boolean resync(Program program, OffsetDateTime now) {
		return sync(program, now, true, false);
	}

	/** As {@link #sync(Program, OffsetDateTime, boolean)}, but keeps the sync and inaccessible timestamps. */
	public boolean resync(Program program, OffsetDateTime now, boolean replaceEpisodes) {
		return sync(program, now, true, replaceEpisodes);
	}

	/** Removes the episodes of a series that becomes a movie, if replacing them. */
	private boolean typeChangeAllowed(Program program, boolean replaceEpisodes) {
		var existing = ctx.select(PROGRAM.ID, PROGRAM.TYPE)
			.from(PROGRAM)
			.where(PROGRAM.URI.eq(program.uri()))
			.fetchOne();

		if(existing == null || existing.value2() == dbType(program.type())) {
			return true;
		}

		long id = existing.value1();

		if(!ctx.fetchExists(EPISODE, EPISODE.PROGRAM_ID.eq(id))) {
			return true;
		}

		if(!replaceEpisodes) {
			logger.warn("Type change skipped, the program has episodes: {} ({})", program.uri(), program.type());
			return false;
		}

		int removed = ctx.deleteFrom(EPISODE).where(EPISODE.PROGRAM_ID.eq(id)).execute();
		logger.info("Removed {} episodes of {}, it is a {} now", removed, program.uri(), program.type());
		return true;
	}

	private boolean sync(Program program, OffsetDateTime now, boolean keepSyncState, boolean replaceEpisodes) {
		if(!typeChangeAllowed(program, replaceEpisodes)) {
			return false;
		}

		short sourceId = sources.idOf(program.source());

		Map<Field<?>, Object> values = new LinkedHashMap<>();
		values.put(PROGRAM.UID, Uid.of(Uid.KIND_PROGRAM, program.source(), program.uri().toString()));
		values.put(PROGRAM.URI, program.uri());
		values.putAll(contentValues(program, sourceId));
		values.put(PROGRAM.SYNCED_AT, now);
		values.put(PROGRAM.MODIFIED_AT, now);

		// The UID is set on insert only, it is never updated
		Optional<Long> changedId = Upserts.upsertIfChanged(
			ctx, PROGRAM, values, List.of(PROGRAM.URI), CONTENT, PROGRAM.ID
		);

		boolean changed = changedId.isPresent();
		boolean wasInaccessible = false;
		long id;

		if(changed) {
			id = changedId.get();
		} else {
			var existing = ctx.select(PROGRAM.ID, PROGRAM.INACCESSIBLE_SINCE)
				.from(PROGRAM)
				.where(PROGRAM.URI.eq(program.uri()))
				.fetchSingle();
			id = existing.value1();
			wasInaccessible = existing.value2() != null;
		}

		int linksChanged = syncGenres(id, program)
			+ syncCountries(id, program)
			+ syncCredits(id, program, sourceId);

		changed |= linksChanged > 0;

		if(keepSyncState) {
			if(changed) {
				ctx.update(PROGRAM).set(PROGRAM.MODIFIED_AT, now).where(PROGRAM.ID.eq(id)).execute();
			}

			return changed;
		}

		var update = ctx.update(PROGRAM)
			.set(PROGRAM.SYNCED_AT, now)
			.set(PROGRAM.INACCESSIBLE_SINCE, (OffsetDateTime) null);

		if(changed) {
			update = update.set(PROGRAM.MODIFIED_AT, now);
		}

		update.where(PROGRAM.ID.eq(id)).execute();
		return changed || wasInaccessible;
	}

	/** @return {@code true} if the program was accessible before. */
	public boolean markInaccessible(ProgramType type, URI uri, OffsetDateTime now) {
		return markInaccessible(PROGRAM.TYPE.eq(dbType(type)), uri, now);
	}

	/** As {@link #markInaccessible(ProgramType, URI, OffsetDateTime)}, of any type. */
	public boolean markInaccessible(URI uri, OffsetDateTime now) {
		return markInaccessible(DSL.noCondition(), uri, now);
	}

	private boolean markInaccessible(Condition type, URI uri, OffsetDateTime now) {
		return ctx.update(PROGRAM)
			.set(PROGRAM.INACCESSIBLE_SINCE, now)
			.where(PROGRAM.URI.eq(uri), type, PROGRAM.INACCESSIBLE_SINCE.isNull())
			.execute() > 0;
	}

	/** @return {@code true} if the program was active before. */
	public boolean deactivate(ProgramType type, URI uri, OffsetDateTime now) {
		return deactivate(PROGRAM.TYPE.eq(dbType(type)), uri, now);
	}

	/** As {@link #deactivate(ProgramType, URI, OffsetDateTime)}, of any type. */
	public boolean deactivate(URI uri, OffsetDateTime now) {
		return deactivate(DSL.noCondition(), uri, now);
	}

	private boolean deactivate(Condition type, URI uri, OffsetDateTime now) {
		return ctx.update(PROGRAM)
			.set(PROGRAM.ACTIVE, false)
			.set(PROGRAM.SYNCED_AT, now)
			.set(PROGRAM.MODIFIED_AT, now)
			.where(PROGRAM.URI.eq(uri), type, PROGRAM.ACTIVE.isTrue())
			.execute() > 0;
	}

	/**
	 * @return the stored series with what its episodes are listed by (the URI, source, title, end date
	 *         and extra), {@code null} if there is none
	 */
	public TVSeries series(long id) {
		var row = ctx.select(PROGRAM.URI, PROGRAM.TITLE, PROGRAM.END_DATE, PROGRAM.EXTRA, SOURCE.NAME)
			.from(PROGRAM)
			.join(SOURCE).on(SOURCE.ID.eq(PROGRAM.SOURCE_ID))
			.where(PROGRAM.ID.eq(id), PROGRAM.TYPE.eq(dbType(ProgramType.TV_SERIES)))
			.fetchOne();

		if(row == null) {
			return null;
		}

		TVSeries series = new TVSeries();
		series.uri(row.get(PROGRAM.URI));
		series.source(row.get(SOURCE.NAME));
		series.title(row.get(PROGRAM.TITLE));
		series.endDate(row.get(PROGRAM.END_DATE));

		if(row.get(PROGRAM.EXTRA) != null) {
			for(JSONNode node : JSON.read(row.get(PROGRAM.EXTRA).data())) {
				series.extra().set(node.name(), node);
			}
		}

		return series;
	}

	/** What a stored series can be recognized by. */
	public record SeriesTitle(long id, String title, URI uri, boolean active) {
	}

	/** @return the series of the source, the active ones first */
	public List<SeriesTitle> seriesOf(String source) {
		return ctx.select(PROGRAM.ID, PROGRAM.TITLE, PROGRAM.URI, PROGRAM.ACTIVE)
			.from(PROGRAM)
			.join(SOURCE).on(SOURCE.ID.eq(PROGRAM.SOURCE_ID))
			.where(SOURCE.NAME.eq(source), PROGRAM.TYPE.eq(dbType(ProgramType.TV_SERIES)), PROGRAM.TITLE.isNotNull())
			.orderBy(PROGRAM.ACTIVE.desc(), PROGRAM.ID)
			.fetch((r) -> new SeriesTitle(
				r.get(PROGRAM.ID), r.get(PROGRAM.TITLE), r.get(PROGRAM.URI), r.get(PROGRAM.ACTIVE)
			));
	}

	public record SeriesExtra(URI uri, Integer numberOfSeasons, JSONCollection extra) {
	}

	/** @param path dotted path in the extra, e.g. {@code ids.id} */
	public List<SeriesExtra> activeSeriesByExtra(String source, String path, Collection<String> values) {
		if(values.isEmpty()) {
			return List.of();
		}

		Field<String> value = DSL.field("{0} #>> string_to_array({1}, '.')", String.class, PROGRAM.EXTRA, DSL.val(path));
		return ctx.select(PROGRAM.URI, PROGRAM.NUMBER_OF_SEASONS, PROGRAM.EXTRA)
			.from(PROGRAM)
			.join(SOURCE).on(SOURCE.ID.eq(PROGRAM.SOURCE_ID))
			.where(
				SOURCE.NAME.eq(source), PROGRAM.TYPE.eq(dbType(ProgramType.TV_SERIES)), PROGRAM.ACTIVE.isTrue(),
				value.in(values)
			)
			.fetch((r) -> new SeriesExtra(
				r.get(PROGRAM.URI), r.get(PROGRAM.NUMBER_OF_SEASONS), JSON.read(r.get(PROGRAM.EXTRA).data())
			));
	}

	/** Looks for an active series under the URI prefix, matched by the URI or the title. */
	public boolean hasSeriesWithEpisodes(String source, String uriPrefix, URI uri, String title) {
		Condition same = PROGRAM.URI.eq(uri);

		if(title != null) {
			same = same.or(DSL.lower(PROGRAM.TITLE).eq(DSL.lower(DSL.val(title))));
		}

		return ctx.fetchExists(ctx.selectOne()
			.from(PROGRAM)
			.join(SOURCE).on(SOURCE.ID.eq(PROGRAM.SOURCE_ID))
			.where(
				SOURCE.NAME.eq(source), PROGRAM.TYPE.eq(dbType(ProgramType.TV_SERIES)), PROGRAM.ACTIVE.isTrue(),
				PROGRAM.URI.cast(String.class).startsWith(uriPrefix), same,
				DSL.exists(DSL.selectOne().from(EPISODE).where(EPISODE.PROGRAM_ID.eq(PROGRAM.ID), EPISODE.ACTIVE.isTrue()))
			));
	}

	/** @return the program's stored type, {@code null} if it does not exist */
	public ProgramType typeOf(URI uri) {
		var type = ctx.select(PROGRAM.TYPE).from(PROGRAM).where(PROGRAM.URI.eq(uri)).fetchOne(PROGRAM.TYPE);

		return type == null ? null : switch(type) {
			case movie -> ProgramType.MOVIE;
			case tv_series -> ProgramType.TV_SERIES;
		};
	}

	/** @return the program's ID, {@code null} if it does not exist */
	public Long idOf(URI uri) {
		return ctx.select(PROGRAM.ID).from(PROGRAM).where(PROGRAM.URI.eq(uri)).fetchOne(PROGRAM.ID);
	}
}
