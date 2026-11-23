package sune.app.mediadown.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static sune.app.mediadown.index.db.Tables.PROGRAM;
import static sune.app.mediadown.index.db.Tables.PROGRAM_COUNTRY;
import static sune.app.mediadown.index.db.Tables.PROGRAM_CREDIT;
import static sune.app.mediadown.index.db.Tables.PROGRAM_GENRE;

import java.lang.reflect.Constructor;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;
import org.jooq.impl.DataSourceConnectionProvider;
import org.jooq.impl.DefaultConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.testcontainers.postgresql.PostgreSQLContainer;

import sune.app.mediadown.index.db.Tables;
import sune.app.mediadown.index.db.support.Uid;
import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.repository.CountryResolver;
import sune.app.mediadown.index.repository.DatasetMetaRepository;
import sune.app.mediadown.index.repository.GenreRepository;
import sune.app.mediadown.index.repository.PersonRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.repository.SourceRepository;
import sune.app.mediadown.index.tracking.ExtractionMode;
import sune.app.mediadown.index.util.DefaultLinkedDataCleaner;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.Transactions;

class ProgramRepositoryPostgresTest {

	private static final String SOURCE = "iprima";

	private static PostgreSQLContainer database;
	private static DSLContext ctx;
	private static Writes context;
	private static CountryResolver countries;
	private static DatasetMetaRepository datasetMeta;

	private URI uri;
	private int counter;

	@BeforeAll
	static void startDatabase() throws Exception {
		database = new PostgreSQLContainer("postgres:18.7-alpine3.24");
		database.start();

		Flyway.configure()
			.dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
			.load()
			.migrate();

		PGSimpleDataSource dataSource = new PGSimpleDataSource();
		dataSource.setUrl(database.getJdbcUrl());
		dataSource.setUser(database.getUsername());
		dataSource.setPassword(database.getPassword());

		// The same setup as Spring Boot's jOOQ auto-configuration
		DataSource transactional = new TransactionAwareDataSourceProxy(dataSource);
		ctx = DSL.using(new DefaultConfiguration()
			.set(new DataSourceConnectionProvider(transactional))
			.set(SQLDialect.POSTGRES));

		SourceRepository sources = new SourceRepository(ctx);
		sources.register(SOURCE, "iPrima");

		ProgramRepository programs = new ProgramRepository(
			ctx, sources, new GenreRepository(ctx), new PersonRepository(ctx)
		);

		context = new Writes(
			programs,
			new DefaultTransactions(new DataSourceTransactionManager(dataSource))
		);
		countries = new CountryResolver(ctx, normalizer());
		datasetMeta = new DatasetMetaRepository(ctx);
	}

	@AfterAll
	static void stopDatabase() {
		database.stop();
	}

	private static Normalizer normalizer() throws Exception {
		Constructor<?> constructor = Class.forName("sune.app.mediadown.index.normalization.DefaultNormalizer")
			.getDeclaredConstructor();
		constructor.setAccessible(true);
		return (Normalizer) constructor.newInstance();
	}

	@BeforeEach
	void newProgram() {
		uri = URI.create("https://www.iprima.cz/test/movie-" + (++counter) + "-" + System.nanoTime());
		context.resetChangeCount();
	}

	private Movie movie(String title) {
		return movie(title, "{\"@type\":\"Movie\",\"name\":\"" + title + "\"}");
	}

	private Movie movie(String title, String sourceData) {
		Movie movie = new Movie();
		movie.source(SOURCE);
		movie.uri(uri);
		movie.active(true);
		movie.title(title);
		movie.sourceData(new SourceData(SourceData.FORMAT_JSONLD, sourceData));
		return movie;
	}

	private ProgramState state() {
		return context.programStates(ProgramType.MOVIE, SOURCE).get(uri);
	}

	private <T> T column(Field<T> field) {
		return ctx.select(field).from(PROGRAM).where(PROGRAM.URI.eq(uri)).fetchSingle().value1();
	}

	private long programId() {
		return column(PROGRAM.ID);
	}

	// Transaction IDs of the rows that last wrote the program's links
	private List<String> linkVersions() {
		long id = programId();
		Field<String> xmin = DSL.field("xmin::text", String.class);
		return List.of(
			ctx.select(xmin).from(PROGRAM_GENRE).where(PROGRAM_GENRE.PROGRAM_ID.eq(id)).fetch().toString(),
			ctx.select(xmin).from(PROGRAM_COUNTRY).where(PROGRAM_COUNTRY.PROGRAM_ID.eq(id)).fetch().toString(),
			ctx.select(xmin).from(PROGRAM_CREDIT).where(PROGRAM_CREDIT.PROGRAM_ID.eq(id)).fetch().toString()
		);
	}

	private Movie movieWithLinks() {
		Movie movie = movie("A");
		movie.genres(Set.of(new Genre("komedie", "Komedie")));
		movie.countries(Set.of(new Country("US", "Spojené státy")));
		movie.actors(List.of(new Person("name:a", "A"), new Person("name:b", "B")));
		movie.directors(List.of(new Person("name:c", "C")));
		return movie;
	}

	@Test
	void newProgramIsStoredAsUpdatedAndCounted() throws Exception {
		assertNull(state());

		context.doUpdate(movie("A"));

		ProgramState state = state();
		assertNotNull(state);
		assertTrue(state.active());
		assertNotNull(state.syncedAt());
		assertEquals(1, context.changeCount());
	}

	@Test
	void unchangedProgramOnlyRefreshesSyncDateWithoutCountingAChange() throws Exception {
		context.doUpdate(movie("A"));
		OffsetDateTime first = state().syncedAt();
		context.resetChangeCount();

		Thread.sleep(20);
		context.doUpdate(movie("A"));

		OffsetDateTime second = state().syncedAt();
		assertTrue(second.isAfter(first), "syncedAt not refreshed: " + first + " -> " + second);
		assertEquals(0, context.changeCount());
	}

	@Test
	void unchangedProgramKeepsModificationDateAndLinks() throws Exception {
		context.doUpdate(movieWithLinks());
		OffsetDateTime modified = column(PROGRAM.MODIFIED_AT);
		List<String> links = linkVersions();
		context.resetChangeCount();

		context.doUpdate(movieWithLinks());

		assertEquals(0, context.changeCount());
		assertEquals(modified, column(PROGRAM.MODIFIED_AT));
		assertEquals(links, linkVersions(), "Unchanged links were rewritten");
	}

	@Test
	void changedProgramIsCounted() throws Exception {
		context.doUpdate(movie("A"));
		OffsetDateTime modified = column(PROGRAM.MODIFIED_AT);
		context.resetChangeCount();

		context.doUpdate(movie("B"));

		assertEquals(1, context.changeCount());
		assertTrue(column(PROGRAM.MODIFIED_AT).isAfter(modified));
	}

	@Test
	void availabilityIsStoredAndItsChangeAloneIsCounted() throws Exception {
		Movie movie = movie("A");
		movie.availability(ProgramAvailability.UNAVAILABLE);
		context.doUpdate(movie);
		assertEquals(sune.app.mediadown.index.db.enums.ProgramAvailability.unavailable, column(PROGRAM.AVAILABILITY));
		context.resetChangeCount();

		Movie available = movie("A");
		available.availability(ProgramAvailability.VOD);
		context.doUpdate(available);

		assertEquals(1, context.changeCount());
		assertEquals(sune.app.mediadown.index.db.enums.ProgramAvailability.vod, column(PROGRAM.AVAILABILITY));

		context.doUpdate(movie("A"));
		assertNull(column(PROGRAM.AVAILABILITY));
	}

	@Test
	void linkOnlyChangesAreCounted() throws Exception {
		context.doUpdate(movieWithLinks());
		context.resetChangeCount();

		Movie genre = movieWithLinks();
		genre.genres(Set.of(new Genre("komedie", "Komedie"), new Genre("drama", "Drama")));
		context.doUpdate(genre);
		assertEquals(1, context.changeCount());

		Movie country = movieWithLinks();
		country.genres(genre.genres());
		country.countries(Set.of(new Country("GB", "Spojené království")));
		context.doUpdate(country);
		assertEquals(2, context.changeCount());

		Movie order = movieWithLinks();
		order.genres(genre.genres());
		order.countries(country.countries());
		order.actors(List.of(new Person("name:b", "B"), new Person("name:a", "A")));
		context.doUpdate(order);
		assertEquals(3, context.changeCount());
		assertEquals(
			List.of((short) 1, (short) 0),
			ctx.select(PROGRAM_CREDIT.POSITION)
				.from(PROGRAM_CREDIT)
				.where(PROGRAM_CREDIT.PROGRAM_ID.eq(programId()))
				.and(PROGRAM_CREDIT.ROLE.eq(Program.ROLE_ACTOR))
				.orderBy(PROGRAM_CREDIT.PERSON_ID)
				.fetch(PROGRAM_CREDIT.POSITION)
		);
	}

	@Test
	void sourceRolesAreStoredAsGiven() throws Exception {
		context.doUpdate(movieWithLinks());
		context.resetChangeCount();

		Movie movie = movieWithLinks();
		movie.credits("kamera", List.of(new Person("name:d", "D"), new Person("name:a", "A")));
		context.doUpdate(movie);
		assertEquals(1, context.changeCount());
		assertEquals(
			List.of("actor:0", "actor:1", "director:0", "kamera:0", "kamera:1"),
			ctx.select(PROGRAM_CREDIT.ROLE, PROGRAM_CREDIT.POSITION)
				.from(PROGRAM_CREDIT)
				.where(PROGRAM_CREDIT.PROGRAM_ID.eq(programId()))
				.orderBy(PROGRAM_CREDIT.ROLE, PROGRAM_CREDIT.POSITION)
				.fetch((r) -> r.value1() + ":" + r.value2())
		);

		context.doUpdate(movieWithLinks());
		assertEquals(2, context.changeCount());
		assertEquals(
			0,
			ctx.fetchCount(PROGRAM_CREDIT, PROGRAM_CREDIT.PROGRAM_ID.eq(programId()).and(PROGRAM_CREDIT.ROLE.eq("kamera")))
		);
	}

	@Test
	void sourceDataDifferingInKeyOrderOnlyIsUnchanged() throws Exception {
		context.doUpdate(movie("A", "{\"a\":1,\"b\":{\"c\":2,\"d\":3}}"));
		context.resetChangeCount();

		context.doUpdate(movie("A", "{\"b\":{\"d\":3,\"c\":2},\"a\":1}"));
		assertEquals(0, context.changeCount());

		context.doUpdate(movie("A", "{\"b\":{\"d\":4,\"c\":2},\"a\":1}"));
		assertEquals(1, context.changeCount());
	}

	@Test
	void uidIsDerivedFromTheUriAndStable() throws Exception {
		String expected = Uid.of(Uid.KIND_PROGRAM, SOURCE, uri.toString());

		context.doUpdate(movie("A"));
		assertEquals(expected, column(PROGRAM.UID));

		context.doUpdate(movie("B"));
		assertEquals(expected, column(PROGRAM.UID));

		// Rebuilding the database gives the same UID
		ctx.deleteFrom(PROGRAM).where(PROGRAM.URI.eq(uri)).execute();
		context.doUpdate(movie("C"));
		assertEquals(expected, column(PROGRAM.UID));
	}

	@Test
	void peopleAreSharedWithinTheSourceAndHaveStableUids() throws Exception {
		context.doUpdate(movieWithLinks());
		long first = programId();

		uri = URI.create(uri + "-other");
		context.doUpdate(movieWithLinks());
		long second = programId();

		Field<Integer> person = PROGRAM_CREDIT.PERSON_ID;
		var firstPeople = ctx.select(person).from(PROGRAM_CREDIT).where(PROGRAM_CREDIT.PROGRAM_ID.eq(first)).orderBy(person).fetch(person);
		var secondPeople = ctx.select(person).from(PROGRAM_CREDIT).where(PROGRAM_CREDIT.PROGRAM_ID.eq(second)).orderBy(person).fetch(person);
		assertEquals(firstPeople, secondPeople);

		String uid = ctx.select(DSL.field("uid", String.class)).from(DSL.table("person"))
			.where(DSL.field("key").eq("name:a")).fetchSingle().value1();
		assertEquals(Uid.of(Uid.KIND_PERSON, SOURCE, "name:a"), uid);
	}

	@Test
	void movieCannotHaveSeriesColumns() {
		assertThrows(Exception.class, () -> ctx.execute("""
			INSERT INTO program (uid, uri, type, source_id, source_data, source_data_format,
			                     synced_at, modified_at, number_of_seasons)
			SELECT '0000000000000000', 'https://example.com/invalid', 'movie', id, '{}', 'jsonld',
			       now(), now(), 1
			FROM source LIMIT 1
			"""));
	}

	@Test
	void inaccessibleProgramStaysActiveWithOldDataAndIsMarkedOnce() throws Exception {
		context.doUpdate(movie("A"));
		OffsetDateTime synced = state().syncedAt();
		context.resetChangeCount();

		context.markInaccessible(Movie.class, uri);

		ProgramState state = state();
		assertTrue(state.active());
		assertEquals(synced, state.syncedAt());
		assertEquals(1, context.changeCount());

		context.markInaccessible(Movie.class, uri);
		assertEquals(1, context.changeCount());
	}

	@Test
	void successClearsInaccessibleMark() throws Exception {
		context.doUpdate(movie("A"));
		context.markInaccessible(Movie.class, uri);
		context.resetChangeCount();

		context.doUpdate(movie("A"));

		assertEquals(1, context.changeCount());
		context.markInaccessible(Movie.class, uri);
		assertEquals(2, context.changeCount());
	}

	@Test
	void markingAnUnknownProgramDoesNothing() throws Exception {
		context.markInaccessible(Movie.class, uri);

		assertNull(state());
		assertEquals(0, context.changeCount());
	}

	@Test
	void deactivatedProgramIsNotActiveAndKeepsItsData() throws Exception {
		context.doUpdate(movie("A"));
		context.resetChangeCount();

		context.deactivate(Movie.class, uri);

		ProgramState state = state();
		assertFalse(state.active());
		assertEquals("A", column(PROGRAM.TITLE));
		assertEquals(1, context.changeCount());

		context.deactivate(Movie.class, uri);
		assertEquals(1, context.changeCount());
	}

	@Test
	void reactivatedProgramIsActiveAgain() throws Exception {
		context.doUpdate(movie("A"));
		context.deactivate(Movie.class, uri);
		context.resetChangeCount();

		context.doUpdate(movie("A"));

		assertTrue(state().active());
		assertEquals(1, context.changeCount());
	}

	@Test
	void countryNamesResolveByAliases() {
		assertEquals("US", countries.resolveByName("USA").code());
		assertEquals("CZ", countries.resolveByName("ČR").code());
		assertEquals("GB", countries.resolveByName(" Velká Británie ").code());
		assertEquals("CSHH", countries.resolveByName("Československo").code());
		assertEquals(Country.CODE_UNKNOWN, countries.resolveByName("Narnie").code());
	}
	
	@Test
	void countriesResolveByCodeThenName() {
		// The deprecated CS and YU are not codes of ours, the names decide
		assertEquals("CSHH", countries.resolve("CS", "Československo").code());
		assertEquals("YUCS", countries.resolve("YU", "Jugoslávie").code());
		assertEquals("FR", countries.resolve("FR", "Nesmysl").code());
		assertEquals("FR", countries.resolve("fr", null).code());
		assertEquals(Country.CODE_UNKNOWN, countries.resolve("CS", null).code());
		assertEquals(Country.CODE_UNKNOWN, countries.resolve("XX", "Narnie").code());
	}
	
	@Test
	void countryCodesResolve() {
		assertEquals("US", countries.resolveByCode("US").code());
		assertEquals("CZ", countries.resolveByCode(" cz ").code());
		assertEquals("CSHH", countries.resolveByCode("CSHH").code());
		assertEquals(Country.CODE_UNKNOWN, countries.resolveByCode("XX").code());
		assertEquals(Country.CODE_UNKNOWN, countries.resolveByCode(null).code());
		
		// A code and a name may clash, each path keeps its own meaning
		assertEquals("SR", countries.resolveByCode("SR").code());
		assertEquals("SK", countries.resolveByName("SR").code());
	}

	@Test
	void datasetVersionIsIncremented() {
		int version = datasetMeta.version();
		assertEquals(version + 1, datasetMeta.bump());
		assertEquals(version + 1, datasetMeta.version());
	}

	@Test
	void nonAsciiJsonIsStoredAsUtf8() throws Exception {
		String sourceData = DefaultLinkedDataCleaner.INSTANCE.clean(
			JSON.read("{\"@type\": \"Movie\", \"name\": \"T\\u00e1ta je doma\", \"path\": \"C:\\\\new\"}")
		);
		Movie movie = movie("Táta je doma", sourceData);
		movie.extra().set("note", "Žluťoučký kůň \\ \"x\"");
		context.doUpdate(movie);

		Field<String> name = DSL.field("source_data->>'name'", String.class);
		Field<String> path = DSL.field("source_data->>'path'", String.class);
		Field<String> note = DSL.field("extra->>'note'", String.class);
		assertEquals("Táta je doma", column(name));
		assertEquals("C:\\new", column(path));
		assertEquals("Žluťoučký kůň \\ \"x\"", column(note));
	}

	@Test
	void programDetailsAreStored() throws Exception {
		TVSeries series = new TVSeries();
		series.source(SOURCE);
		series.uri(uri);
		series.title("S");
		series.year(2016);
		series.ageRating(7);
		series.numberOfSeasons(1);
		series.numberOfEpisodes(13);
		series.extra().set("ids", JSON.read("{\"playId\": \"p596820\"}"));
		series.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{\"@type\":\"TVSeries\"}"));
		context.doUpdate(series);

		assertEquals((short) 2016, column(PROGRAM.YEAR));
		assertEquals((short) 7, column(PROGRAM.AGE_RATING));
		assertEquals(1, column(PROGRAM.NUMBER_OF_SEASONS));
		assertEquals(13, column(PROGRAM.NUMBER_OF_EPISODES));
		assertEquals("p596820", column(DSL.field("extra->'ids'->>'playId'", String.class)));
	}

	@Test
	void movieCannotHaveNumberOfEpisodes() throws Exception {
		context.doUpdate(movie("A"));

		assertThrows(DataAccessException.class, () -> ctx.update(PROGRAM)
			.set(PROGRAM.NUMBER_OF_EPISODES, 3)
			.where(PROGRAM.URI.eq(uri))
			.execute());
	}

	@Test
	void reindexUpdatesDataButKeepsSyncState() throws Exception {
		context.doUpdate(movie("A"));
		context.markInaccessible(Movie.class, uri);
		OffsetDateTime synced = column(PROGRAM.SYNCED_AT);
		OffsetDateTime inaccessible = column(PROGRAM.INACCESSIBLE_SINCE);
		OffsetDateTime modified = column(PROGRAM.MODIFIED_AT);
		context.resetChangeCount();

		Thread.sleep(20);
		context.mode(ExtractionMode.REINDEX);

		try {
			context.doUpdate(movie("B"));
		} finally {
			context.mode(ExtractionMode.NORMAL);
		}

		assertEquals("B", column(PROGRAM.TITLE));
		assertEquals(1, context.changeCount());
		assertEquals(synced, column(PROGRAM.SYNCED_AT));
		assertEquals(inaccessible, column(PROGRAM.INACCESSIBLE_SINCE));
		assertTrue(column(PROGRAM.MODIFIED_AT).isAfter(modified));
	}

	@Test
	void reindexOfUnchangedProgramChangesNothing() throws Exception {
		context.doUpdate(movieWithLinks());
		OffsetDateTime synced = column(PROGRAM.SYNCED_AT);
		OffsetDateTime modified = column(PROGRAM.MODIFIED_AT);
		context.resetChangeCount();

		Thread.sleep(20);
		context.mode(ExtractionMode.REINDEX);

		try {
			context.doUpdate(movieWithLinks());
		} finally {
			context.mode(ExtractionMode.NORMAL);
		}

		assertEquals(0, context.changeCount());
		assertEquals(synced, column(PROGRAM.SYNCED_AT));
		assertEquals(modified, column(PROGRAM.MODIFIED_AT));
		assertNull(column(PROGRAM.INACCESSIBLE_SINCE));
		assertTrue(state().active());
	}

	private static final record ProgramState(OffsetDateTime syncedAt, boolean active) {
	}

	/** The program writes of the entry handlers, counting the dataset changes. */
	private static final class Writes {

		private final ProgramRepository programs;
		private final Transactions transactions;
		private ExtractionMode mode = ExtractionMode.NORMAL;
		private int changes;

		Writes(ProgramRepository programs, Transactions transactions) {
			this.programs = programs;
			this.transactions = transactions;
		}

		private void count(boolean changed) {
			if(changed) {
				++changes;
			}
		}

		void doUpdate(Program program) throws Exception {
			OffsetDateTime now = OffsetDateTime.now();
			count(transactions.doTransaction(() -> mode == ExtractionMode.REINDEX
				? programs.resync(program, now)
				: programs.sync(program, now)));
		}

		void markInaccessible(Class<? extends Program> clazz, URI uri) throws Exception {
			count(transactions.doTransaction(() -> programs.markInaccessible(
				ProgramType.of(clazz), uri, OffsetDateTime.now()
			)));
		}

		void deactivate(Class<? extends Program> clazz, URI uri) throws Exception {
			count(transactions.doTransaction(() -> programs.deactivate(
				ProgramType.of(clazz), uri, OffsetDateTime.now()
			)));
		}

		Map<URI, ProgramState> programStates(ProgramType type, String source) {
			return ctx.select(PROGRAM.URI, PROGRAM.SYNCED_AT, PROGRAM.ACTIVE)
				.from(PROGRAM)
				.join(Tables.SOURCE).on(Tables.SOURCE.ID.eq(PROGRAM.SOURCE_ID))
				.where(
					PROGRAM.TYPE.eq(type == ProgramType.MOVIE
						? sune.app.mediadown.index.db.enums.ProgramType.movie
						: sune.app.mediadown.index.db.enums.ProgramType.tv_series),
					Tables.SOURCE.NAME.eq(source)
				)
				.fetchMap((r) -> r.value1(), (r) -> new ProgramState(r.value2(), r.value3()));
		}

		void mode(ExtractionMode mode) {
			this.mode = mode;
		}

		int changeCount() {
			return changes;
		}

		void resetChangeCount() {
			changes = 0;
		}
	}
}
