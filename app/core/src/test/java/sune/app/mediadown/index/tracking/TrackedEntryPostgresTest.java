package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static sune.app.mediadown.index.db.Tables.CLASS_STATS;
import static sune.app.mediadown.index.db.Tables.PROGRAM;
import static sune.app.mediadown.index.db.Tables.SOURCE_STATS;
import static sune.app.mediadown.index.db.Tables.TRACKED_ENTRY;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.DataSourceConnectionProvider;
import org.jooq.impl.DefaultConfiguration;
import org.jooq.impl.SQLDataType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.testcontainers.postgresql.PostgreSQLContainer;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.db.enums.TrackedStatus;
import sune.app.mediadown.index.db.tables.records.TrackedEntryRecord;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.program.ProgramEntryHandler;
import sune.app.mediadown.index.program.ProgramEntryListener;
import sune.app.mediadown.index.repository.DatasetMetaRepository;
import sune.app.mediadown.index.repository.GenreRepository;
import sune.app.mediadown.index.repository.PersonRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.repository.SourceRepository;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.EntryProcessor.Result;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.LinkedDataHydrator;
import sune.app.mediadown.index.util.Transactions;

class TrackedEntryPostgresTest {

	private static final String SOURCE = "test";
	private static final String KIND_PAGE = "page";
	private static final String KIND_LIST = "list";
	private static final String KIND_MOVIE = ProgramEntryHandler.KIND_MOVIE;
	private static final String KIND_PROGRAM = ProgramEntryHandler.KIND_PROGRAM;
	private static final URI LIST_URI = URI.create("https://test.example/list");

	private static PostgreSQLContainer database;
	private static DSLContext ctx;
	private static Transactions transactions;
	private static TrackedEntryRepository entries;
	private static EntryHandlers handlers;
	private static EntryProcessor processor;
	private static ProgramRepository programs;
	private static DatasetMetaRepository datasetMeta;
	private static SourceRepository sources;
	private static short sourceId;

	// Behavior of the test handlers, set by the tests
	private static volatile PageBehavior page;
	private static volatile List<Listed> listed;
	private static volatile String title;
	private static volatile String listKind;

	@TempDir
	Path archiveDir;

	@FunctionalInterface
	private static interface PageBehavior {

		Outcome handle(EntryContext context) throws Exception;
	}

	/** Movie data from {@link #title}, recorded to and replayed from the archive. */
	private static final LinkedDataHydrator HYDRATOR = new LinkedDataHydrator() {

		@Override
		public <T> T hydrate(T object) throws Exception {
			Program program = (Program) object;
			Archive.Scope scope = Archive.current();
			String value;

			if(scope != null && scope.isReplay()) {
				value = new String(scope.get("title"), StandardCharsets.UTF_8);
			} else {
				value = title;

				if(scope != null) {
					scope.put("title", value.getBytes(StandardCharsets.UTF_8));
				}
			}

			if("404".equals(value)) {
				throw new HttpStatusException(404, program.uri());
			}

			program.title(value);
			program.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{\"name\":\"" + value + "\"}"));
			return object;
		}
	};

	/** A series if {@link #title} starts with {@code S:}, otherwise a movie. */
	private static final ProgramEntryHandler.TypedHydrator TYPED_HYDRATOR = (uri) -> {
		Program program = title.startsWith("S:") ? new TVSeries() : new Movie();
		program.uri(uri);
		return HYDRATOR.hydrate(program);
	};

	private static final class TestWebsite implements Website {

		@Override
		public void register(EntryRegistrar registrar) {
			registrar.handler(KIND_PAGE, new EntryHandler() {

				@Override
				public Outcome handle(EntryContext context) throws Exception {
					return page.handle(context);
				}

				@Override
				public boolean archives() {
					return true;
				}
			});
			registrar.handler(KIND_LIST, (_) -> {
				List<Listed> children = listed;
				return Outcome.ok(null, (c) -> c.discovery().sync(listKind, children).changed());
			});
			registrar.handler(KIND_MOVIE, new ProgramEntryHandler(HYDRATOR, Movie::new, programs));
			registrar.handler(
				KIND_PROGRAM,
				new ProgramEntryHandler(
					TYPED_HYDRATOR, programs, ProgramEntryHandler.Lifecycle.DEFAULT, ProgramEntryHandler.KIND_EPISODES
				)
			);
			registrar.handler(ProgramEntryHandler.KIND_EPISODES, (c) -> page.handle(c));
			registrar.seed(KIND_LIST, LIST_URI);
		}

		@Override
		public String name() {
			return SOURCE;
		}

		@Override
		public String title() {
			return "Test";
		}
	}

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
		transactions = new DefaultTransactions(new DataSourceTransactionManager(dataSource));

		sources = new SourceRepository(ctx);
		sourceId = sources.register(SOURCE, "Test");
		programs = new ProgramRepository(ctx, sources, new GenreRepository(ctx), new PersonRepository(ctx));
		datasetMeta = new DatasetMetaRepository(ctx);
		entries = new TrackedEntryRepository(ctx);
		handlers = new EntryHandlers(entries, transactions);

		TrackedEntryEvents events = new TrackedEntryEvents();
		new ProgramEntryListener(events, programs, entries);
		MaintenanceHandler maintenance = new MaintenanceHandler(entries, handlers, datasetMeta);
		processor = new EntryProcessor(handlers, maintenance, entries, transactions, events);
		handlers.register(new TestWebsite(), sourceId);
	}

	@AfterAll
	static void stopDatabase() {
		database.stop();
	}

	@BeforeEach
	void reset() throws Exception {
		Archive.configure(archiveDir, true);
		page = (_) -> Outcome.ok("page:x", (_) -> true);
		listed = List.of();
		title = "A";
		listKind = KIND_MOVIE;

		ctx.execute("TRUNCATE tracked_entry, program, class_stats CASCADE");
		ctx.execute("UPDATE dataset_meta SET version = 0, bumped_at = NULL");
		ctx.update(SOURCE_STATS)
			.set(SOURCE_STATS.N, 0.5)
			.set(SOURCE_STATS.S, 1.0)
			.set(SOURCE_STATS.BUDGET_PER_HOUR, 60.0)
			.set(SOURCE_STATS.MAX_CONCURRENCY, 1)
			.set(SOURCE_STATS.UPDATED_AT, (OffsetDateTime) null)
			.execute();
		handlers.register(new TestWebsite(), sourceId);
	}

	@AfterEach
	void stopRecording() {
		Archive.configure(archiveDir, false);
	}

	// ----- Helpers

	private static long insert(String kind, String uri, boolean fetched, String scheduledIn) {
		return ctx.fetchOne("""
			INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at, last_fetched_at, last_observed_at)
			VALUES (?, ?, ?, ?, now() + ?::interval,
				CASE WHEN ? THEN now() - interval '1 day' END, CASE WHEN ? THEN now() - interval '1 day' END)
			RETURNING id
			""", sourceId, kind, uri, kind, scheduledIn, fetched, fetched).get(0, Long.class);
	}

	private static TrackedEntryRecord row(long id) {
		return ctx.selectFrom(TRACKED_ENTRY).where(TRACKED_ENTRY.ID.eq(id)).fetchSingle();
	}

	private static long idOf(String kind, URI uri) {
		return ctx.select(TRACKED_ENTRY.ID).from(TRACKED_ENTRY)
			.where(TRACKED_ENTRY.KIND.eq(kind), TRACKED_ENTRY.URI.eq(uri))
			.fetchSingle().value1();
	}

	private static void makeDue(long id) {
		ctx.execute("UPDATE tracked_entry SET scheduled_at = now() - interval '1 second' WHERE id = ?", id);
	}

	private static SourceSettings settings() {
		return new SourceSettings(entries.sourceStats(sourceId), entries.classStats(sourceId));
	}

	private static List<TrackedEntry> claim(int limit) {
		return entries.claim(sourceId, SOURCE, limit);
	}

	private static TrackedEntry claimOne(long id) {
		makeDue(id);
		return claim(100).stream().filter((e) -> e.id() == id).findFirst().orElseThrow();
	}

	private static Result process(TrackedEntry entry) {
		return processor.process(entry, settings());
	}

	/** Steals the lease of the entry being processed, as if it expired and another worker claimed it. */
	private static void stealLease(long id) {
		makeDue(id);
		assertEquals(1, claim(100).stream().filter((e) -> e.id() == id).count());
	}

	private static URI uri(String name) {
		return URI.create("https://test.example/" + name);
	}

	private static Movie movie(URI uri, String name) {
		Movie movie = new Movie();
		movie.source(SOURCE);
		movie.uri(uri);
		movie.active(true);
		movie.title(name);
		movie.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{\"name\":\"" + name + "\"}"));
		return movie;
	}

	private static Boolean programActive(URI uri) {
		return ctx.select(PROGRAM.ACTIVE).from(PROGRAM).where(PROGRAM.URI.eq(uri)).fetchOne(PROGRAM.ACTIVE);
	}

	private static String programType(URI uri) {
		return ctx.select(PROGRAM.TYPE).from(PROGRAM).where(PROGRAM.URI.eq(uri)).fetchSingle().value1().getLiteral();
	}

	private static TrackedEntry processList(List<Listed> children) {
		listed = children;
		long id = idOf(KIND_LIST, LIST_URI);
		TrackedEntry entry = claimOne(id);
		assertEquals(Result.DONE, process(entry));
		return entry;
	}

	private static List<Listed> children(String... names) {
		return java.util.Arrays.stream(names).map((n) -> Listed.of(uri(n))).toList();
	}

	// ----- Claiming

	@Test
	void claimInterleavesDueAndFreshEntries() {
		ctx.execute("DELETE FROM tracked_entry WHERE kind = ?", KIND_LIST);
		insert(KIND_PAGE, "https://test.example/due", true, "-1 hour");

		for(int i = 0; i < 20; ++i) {
			insert(KIND_PAGE, "https://test.example/fresh-" + i, false, "-1 hour");
		}

		List<TrackedEntry> batch = claim(10);
		assertEquals(10, batch.size());
		assertEquals(1, batch.stream().filter((e) -> !e.isFirstFetch()).count());

		// The fresh side fills the batch when the due side is empty
		assertEquals(10, claim(10).size());
		assertEquals(1, claim(10).size());
		assertEquals(0, claim(10).size());
	}

	@Test
	void claimSkipsFutureAndMaintenanceEntries() {
		ctx.execute("DELETE FROM tracked_entry WHERE kind = ?", KIND_LIST);
		insert(KIND_PAGE, "https://test.example/future", true, "1 hour");

		assertEquals(0, claim(10).size());
		assertEquals(1, entries.claimMaintenance(Map.of(sourceId, SOURCE)).size());
	}

	@Test
	void claimLeasesTheEntryWithAToken() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		TrackedEntry entry = claimOne(id);

		assertEquals(row(id).getScheduledAt(), entry.token());
		assertTrue(entry.token().isAfter(OffsetDateTime.now().plusMinutes(9)));
		assertEquals(1, row(id).getAttempts());
	}

	// ----- Completion

	@Test
	void completionReschedulesAndLearns() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");

		assertEquals(Result.DONE, process(claimOne(id)));

		TrackedEntryRecord r = row(id);
		assertTrue(r.getScheduledAt().isAfter(OffsetDateTime.now().plusMinutes(30)));
		assertTrue(r.getLastFetchedAt().isAfter(OffsetDateTime.now().minusMinutes(1)));
		assertEquals("page:x", r.getClass_());
		assertEquals(0, r.getAttempts());
		assertEquals(1.0, r.getObservations(), 1e-9);
		assertEquals(1.0, r.getChanges(), 1e-9);
	}

	@Test
	void firstFetchLearnsNothing() {
		long id = insert(KIND_PAGE, "https://test.example/a", false, "-1 hour");

		assertEquals(Result.DONE, process(claimOne(id)));

		assertEquals(0.0, row(id).getObservations(), 1e-9);
		assertNotNull(row(id).getLastFetchedAt());
	}

	@Test
	void staleTokenRollsBackTheWrite() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		URI program = uri("stale");
		page = (_) -> {
			stealLease(id);
			return Outcome.ok("page:x", (_) -> programs.sync(movie(program, "S"), OffsetDateTime.now()));
		};
		TrackedEntry entry = claimOne(id);

		assertEquals(Result.LOST, process(entry));

		assertNull(programs.idOf(program));
		assertTrue(row(id).getLastFetchedAt().isBefore(OffsetDateTime.now().minusHours(1)));
	}

	@Test
	void entryDeactivatedWhileLeasedRollsBackTheWrite() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		URI program = uri("deactivated");
		page = (_) -> {
			ctx.execute("UPDATE tracked_entry SET status = 'inactive' WHERE id = ?", id);
			return Outcome.ok("page:x", (_) -> programs.sync(movie(program, "D"), OffsetDateTime.now()));
		};

		assertEquals(Result.LOST, process(claimOne(id)));

		assertNull(programs.idOf(program));
		assertEquals(TrackedStatus.inactive, row(id).getStatus());
	}

	@Test
	void failureBacksOff() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		page = (_) -> { throw new IllegalStateException("Boom"); };

		assertEquals(Result.FAILED, process(claimOne(id)));
		assertEquals(Result.FAILED, process(claimOne(id)));

		TrackedEntryRecord r = row(id);
		assertEquals(2, r.getFailCount());
		assertTrue(r.getScheduledAt().isAfter(OffsetDateTime.now().plusMinutes(110)));
		assertEquals(0.0, r.getObservations(), 1e-9);
	}

	@Test
	void inaccessibleProgramIsMarkedAndBacksOff() throws Exception {
		processList(children("m"));
		long id = idOf(KIND_MOVIE, uri("m"));
		assertEquals(Result.DONE, process(claimOne(id)));

		title = "404";
		assertEquals(Result.FAILED, process(claimOne(id)));

		assertNotNull(ctx.select(PROGRAM.INACCESSIBLE_SINCE).from(PROGRAM).fetchSingle().value1());
		assertEquals(1, row(id).getFailCount());
	}

	@Test
	void entryWithoutCompletedAttemptsIsGivenUp() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		ctx.execute("UPDATE tracked_entry SET attempts = ? WHERE id = ?", EntryProcessor.MAX_ATTEMPTS, id);
		AtomicBoolean called = new AtomicBoolean();
		page = (_) -> {
			called.set(true);
			return Outcome.ok(null, (_) -> true);
		};

		assertEquals(Result.FAILED, process(claimOne(id)));

		assertFalse(called.get());
		assertEquals(1, row(id).getFailCount());
		assertEquals(0, row(id).getAttempts());
	}

	@Test
	void releaseMakesEntriesDueRightAway() throws Exception {
		ctx.execute("DELETE FROM tracked_entry WHERE kind = ?", KIND_LIST);
		insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		insert(KIND_PAGE, "https://test.example/b", true, "-1 hour");
		List<TrackedEntry> batch = claim(10);
		assertEquals(0, claim(10).size());

		assertEquals(2, transactions.doTransaction(() -> entries.release(batch)));

		assertEquals(2, claim(10).size());
	}

	// ----- Discovery

	@Test
	void listingInsertsChildrenDueNow() {
		processList(children("a", "b"));

		long a = idOf(KIND_MOVIE, uri("a"));
		assertEquals(TrackedStatus.active, row(a).getStatus());
		assertFalse(row(a).getScheduledAt().isAfter(OffsetDateTime.now()));
		assertEquals(idOf(KIND_LIST, LIST_URI), row(a).getParentId());
	}

	@Test
	void sweepDeactivatesProgramsAndReappearingReactivates() {
		processList(children("a", "b"));
		long a = idOf(KIND_MOVIE, uri("a"));
		long b = idOf(KIND_MOVIE, uri("b"));
		assertEquals(Result.DONE, process(claimOne(a)));
		assertEquals(Boolean.TRUE, programActive(uri("a")));

		processList(children("b"));
		assertEquals(TrackedStatus.inactive, row(a).getStatus());
		assertEquals(Boolean.FALSE, programActive(uri("a")));

		ctx.execute("UPDATE tracked_entry SET status = 'disabled' WHERE id = ?", b);
		processList(children("a"));
		assertEquals(TrackedStatus.active, row(a).getStatus());
		assertFalse(row(a).getScheduledAt().isAfter(OffsetDateTime.now()));
		assertEquals(TrackedStatus.disabled, row(b).getStatus());

		processList(children("a", "b"));
		assertEquals(TrackedStatus.disabled, row(b).getStatus());

		// The fetch of the reactivated entry makes its program active again
		assertEquals(Result.DONE, process(claimOne(a)));
		assertEquals(Boolean.TRUE, programActive(uri("a")));
	}

	@Test
	void pageTypedProgramTakesItsTypeFromThePage() {
		listKind = KIND_PROGRAM;
		processList(children("p", "q"));
		long id = idOf(KIND_PROGRAM, uri("p"));

		assertEquals(Result.DONE, process(claimOne(id)));
		assertEquals("movie", programType(uri("p")));
		assertEquals("movie:young", row(id).getClass_());

		title = "S:B";
		assertEquals(Result.DONE, process(claimOne(id)));
		assertEquals("tv_series", programType(uri("p")));
		assertEquals("tv_series:running:young", row(id).getClass_());

		title = "404";
		assertEquals(Result.FAILED, process(claimOne(id)));
		assertNotNull(
			ctx.select(PROGRAM.INACCESSIBLE_SINCE).from(PROGRAM).where(PROGRAM.URI.eq(uri("p"))).fetchSingle().value1()
		);

		processList(children("q"));
		assertEquals(TrackedStatus.inactive, row(id).getStatus());
		assertEquals(Boolean.FALSE, programActive(uri("p")));
	}

	// ----- State and the continued entries

	private static String state(long id) {
		JSONB state = row(id).getState();
		return state == null ? null : state.data();
	}

	private static void setState(long id, String json) {
		ctx.execute("UPDATE tracked_entry SET state = ?::jsonb WHERE id = ?", json, id);
	}

	@Test
	void moreContinuesRightAwayWithoutCountingAsAFetch() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		OffsetDateTime fetched = row(id).getLastFetchedAt();
		page = (_) -> Outcome.more("page:x", () -> JSONCollection.ofObject("n", 1), (_) -> true);

		assertEquals(Result.DONE, process(claimOne(id)));

		TrackedEntryRecord row = row(id);
		assertEquals(fetched, row.getLastFetchedAt());
		assertFalse(row.getScheduledAt().isAfter(OffsetDateTime.now()));
		assertEquals(0, row.getAttempts());
		assertEquals("{\"n\": 1}", state(id));
	}

	@Test
	void completionStoresTheNewStateAndKeepsTheOldOneWhenThereIsNone() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		setState(id, "{\"old\": true}");
		page = (_) -> Outcome.ok("page:x", (_) -> true);
		assertEquals(Result.DONE, process(claimOne(id)));
		assertEquals("{\"old\": true}", state(id));

		page = (_) -> Outcome.ok("page:x", (_) -> true).withState(() -> JSONCollection.ofObject("fresh", 1));
		assertEquals(Result.DONE, process(claimOne(id)));
		assertEquals("{\"fresh\": 1}", state(id));

		page = (_) -> Outcome.ok("page:x", (_) -> true).withState(null);
		assertEquals(Result.DONE, process(claimOne(id)));
		assertNull(state(id));
	}

	@Test
	void failureKeepsTheState() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		setState(id, "{\"keep\": 1}");
		page = (_) -> { throw new IllegalStateException("Boom"); };

		assertEquals(Result.FAILED, process(claimOne(id)));

		assertEquals("{\"keep\": 1}", state(id));
	}

	@Test
	void entryClaimedAgainSeesItsState() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		setState(id, "{\"seen\": 1}");

		assertEquals(1, claimOne(id).state().getInt("seen"));
	}

	@Test
	void aSeriesGetsItsEpisodesEntryOnce() {
		listKind = KIND_PROGRAM;
		processList(children("p"));
		long id = idOf(KIND_PROGRAM, uri("p"));
		title = "S:B";

		assertEquals(Result.DONE, process(claimOne(id)));
		assertEquals(Result.DONE, process(claimOne(id)));

		URI episodesUri = URI.create(uri("p") + "#episodes");
		TrackedEntryRecord episodes = row(idOf(ProgramEntryHandler.KIND_EPISODES, episodesUri));
		assertEquals(id, episodes.getParentId());
		assertEquals(programs.idOf(uri("p")), episodes.getRefId());
		assertEquals("episodes:running", episodes.getClass_());
		assertEquals(1, ctx.fetchCount(TRACKED_ENTRY, TRACKED_ENTRY.KIND.eq(ProgramEntryHandler.KIND_EPISODES)));
	}

	@Test
	void aMovieGetsNoEpisodesEntry() {
		listKind = KIND_PROGRAM;
		processList(children("p"));
		long id = idOf(KIND_PROGRAM, uri("p"));

		assertEquals(Result.DONE, process(claimOne(id)));

		assertEquals(0, ctx.fetchCount(TRACKED_ENTRY, TRACKED_ENTRY.KIND.eq(ProgramEntryHandler.KIND_EPISODES)));
	}

	@Test
	void theEpisodesEntryFollowsTheTypeOfItsProgram() {
		listKind = KIND_PROGRAM;
		processList(children("p"));
		long id = idOf(KIND_PROGRAM, uri("p"));
		title = "S:B";
		assertEquals(Result.DONE, process(claimOne(id)));
		long episodes = idOf(ProgramEntryHandler.KIND_EPISODES, URI.create(uri("p") + "#episodes"));
		setState(episodes, "{\"fullAt\": \"2026-01-01T00:00:00Z\"}");

		title = "A";
		assertEquals(Result.DONE, process(claimOne(id)));

		assertEquals("movie", programType(uri("p")));
		assertEquals(TrackedStatus.inactive, row(episodes).getStatus());
		assertNull(state(episodes));

		title = "S:B";
		assertEquals(Result.DONE, process(claimOne(id)));

		assertEquals("tv_series", programType(uri("p")));
		assertEquals(TrackedStatus.active, row(episodes).getStatus());
		assertEquals(1, ctx.fetchCount(TRACKED_ENTRY, TRACKED_ENTRY.KIND.eq(ProgramEntryHandler.KIND_EPISODES)));
	}

	@Test
	void theEpisodesEntryFollowsItsProgram() {
		listKind = KIND_PROGRAM;
		processList(children("p", "q"));
		long id = idOf(KIND_PROGRAM, uri("p"));
		title = "S:B";
		assertEquals(Result.DONE, process(claimOne(id)));
		long episodes = idOf(ProgramEntryHandler.KIND_EPISODES, URI.create(uri("p") + "#episodes"));
		setState(episodes, "{\"fullAt\": \"2026-01-01T00:00:00Z\"}");

		processList(children("q"));

		assertEquals(TrackedStatus.inactive, row(episodes).getStatus());
		assertNull(state(episodes));

		ctx.execute("UPDATE tracked_entry SET scheduled_at = now() + interval '1 day' WHERE id = ?", episodes);
		processList(children("p", "q"));

		assertEquals(TrackedStatus.active, row(episodes).getStatus());
		assertFalse(row(episodes).getScheduledAt().isAfter(OffsetDateTime.now()));
		assertNull(state(episodes));
	}

	@Test
	void emptyListingDeactivatesNothing() {
		processList(children("a"));
		long list = idOf(KIND_LIST, LIST_URI);
		listed = List.of();

		assertEquals(Result.FAILED, process(claimOne(list)));

		assertEquals(TrackedStatus.active, row(idOf(KIND_MOVIE, uri("a"))).getStatus());
		assertEquals(1, row(list).getFailCount());
	}

	/** Makes the child look fetched a day ago, with a known lastmod and the given next fetch. */
	private static void fetched(long id, String scheduledIn) {
		ctx.execute("""
			UPDATE tracked_entry SET last_version = 'v0', last_fetched_at = now() - interval '1 day',
				last_observed_at = now() - interval '1 day', scheduled_at = now() + ?::interval
			WHERE id = ?
			""", scheduledIn, id);
	}
	
	private static void classStats(String entryClass, double trustPrior, Double missWeight) {
		ctx.execute("""
			INSERT INTO class_stats (source_id, class, trust_prior, sample_count, hint_miss_weight)
			VALUES (?, ?, ?, 100, ?)
			ON CONFLICT (source_id, class) DO UPDATE SET trust_prior = EXCLUDED.trust_prior,
				sample_count = EXCLUDED.sample_count, hint_miss_weight = EXCLUDED.hint_miss_weight
			""", sourceId, entryClass, trustPrior, DSL.val(missWeight, SQLDataType.DOUBLE));
	}
	
	private static void maxDelay(String entryClass, String delay) {
		ctx.execute("""
			INSERT INTO class_stats (source_id, class, hint_max_delay) VALUES (?, ?, ?::interval)
			ON CONFLICT (source_id, class) DO UPDATE SET hint_max_delay = EXCLUDED.hint_max_delay
			""", sourceId, entryClass, delay);
	}
	
	private static OffsetDateTime dbNow() {
		return ctx.fetchOne("SELECT now()").get(0, OffsetDateTime.class);
	}
	
	/** @return the child's ID, fetched a day ago and due in the given time */
	private static long fetchedChild(String name, String scheduledIn) {
		processList(children(name));
		long id = idOf(KIND_MOVIE, uri(name));
		fetched(id, scheduledIn);
		return id;
	}
	
	private static void hint(String name, OffsetDateTime lastmod) {
		processList(List.of(Listed.ofTimestamp(uri(name), lastmod)));
	}
	
	@Test
	void trustedHintIsDueAtItsLastmod() {
		long id = fetchedChild("a", "100 days");
		OffsetDateTime lastmod = dbNow().minusHours(1);
		
		// Default trust 0.5 reaches the threshold of N = 0.5 (39%)
		hint("a", lastmod);
		
		assertEquals(lastmod.toInstant(), row(id).getScheduledAt().toInstant());
		assertTrue(row(id).getHintPending());
		assertEquals(Listed.timestampVersion(lastmod), row(id).getLastVersion());
	}
	
	@Test
	void distrustedHintIsDueWhereItsChanceReachesTheThreshold() {
		classStats(KIND_MOVIE, 0.05, null);
		long id = fetchedChild("a", "100 days");
		
		hint("a", dbNow().minusHours(1));
		
		TrackedEntryRecord r = row(id);
		Duration delay = RevisitPolicy.hintDue(0.05, RevisitPolicy.DEFAULT_LAMBDA, 0.5).afterLastFetch();
		assertEquals(r.getLastObservedAt().plus(delay).toInstant().toEpochMilli(), r.getScheduledAt().toInstant().toEpochMilli(), 1.0);
		// Before the regular schedule N / lambda (3.5 days after the last observation)
		assertTrue(r.getScheduledAt().isBefore(r.getLastObservedAt().plusHours(84)));
		assertTrue(r.getHintPending());
	}
	
	@Test
	void hintMaxDelayOfTheKindLimitsTheWaitAfterTheChange() {
		classStats(KIND_MOVIE, 0.05, null);
		maxDelay(KIND_MOVIE, "2 hours");
		long id = fetchedChild("a", "100 days");
		OffsetDateTime lastmod = dbNow().minusHours(1);
		
		hint("a", lastmod);
		
		assertEquals(lastmod.plusHours(2).toInstant(), row(id).getScheduledAt().toInstant());
	}
	
	@Test
	void hintMaxDelayOfTheClassOverridesTheKindAndNeverDelays() {
		classStats(KIND_MOVIE, 0.05, null);
		maxDelay(KIND_MOVIE, "2 hours");
		maxDelay("movie:old", "1000 days");
		long id = fetchedChild("a", "100 days");
		ctx.execute("UPDATE tracked_entry SET class = 'movie:old' WHERE id = ?", id);
		
		hint("a", dbNow().minusHours(1));
		
		// The delay by trust, as without a limit
		TrackedEntryRecord r = row(id);
		Duration delay = RevisitPolicy.hintDue(0.05, RevisitPolicy.DEFAULT_LAMBDA, 0.5).afterLastFetch();
		assertEquals(r.getLastObservedAt().plus(delay).toInstant().toEpochMilli(), r.getScheduledAt().toInstant().toEpochMilli(), 1.0);
	}
	
	@Test
	void missWeightZeroOnTheKindTrustsHintsDespiteMisses() {
		classStats(KIND_MOVIE, 0.05, 0.0);
		long id = fetchedChild("a", "100 days");
		ctx.execute("UPDATE tracked_entry SET hint_trials = 10, hint_hits = 0 WHERE id = ?", id);
		OffsetDateTime lastmod = dbNow().minusHours(1);
		
		hint("a", lastmod);
		
		assertEquals(lastmod.toInstant(), row(id).getScheduledAt().toInstant());
	}
	
	@Test
	void missWeightOfTheClassOverridesTheKind() {
		classStats(KIND_MOVIE, 0.05, 0.0);
		classStats("movie:old", 0.05, 1.0);
		long id = fetchedChild("a", "100 days");
		ctx.execute("UPDATE tracked_entry SET class = 'movie:old', hint_trials = 10, hint_hits = 0 WHERE id = ?", id);
		
		hint("a", dbNow().minusHours(1));
		
		// Misses count, the trust is low, only a partial pull
		OffsetDateTime scheduled = row(id).getScheduledAt();
		assertTrue(scheduled.isAfter(dbNow()));
		assertTrue(scheduled.isBefore(dbNow().plusDays(99)));
	}
	
	@Test
	void lastmodNotAfterTheLastFetchIsOnlyRecorded() {
		long id = fetchedChild("a", "100 days");
		OffsetDateTime before = row(id).getScheduledAt();
		OffsetDateTime lastmod = dbNow().minusDays(2);
		
		hint("a", lastmod);
		
		assertFalse(row(id).getHintPending());
		assertEquals(before, row(id).getScheduledAt());
		assertEquals(Listed.timestampVersion(lastmod), row(id).getLastVersion());
	}
	
	@Test
	void leasedChildKeepsItsLeaseButGetsTheHint() {
		long id = fetchedChild("a", "5 minutes");
		OffsetDateTime before = row(id).getScheduledAt();
		
		hint("a", dbNow().minusHours(1));
		
		assertEquals(before, row(id).getScheduledAt());
		assertTrue(row(id).getHintPending());
	}
	
	@Test
	void versionWithoutChangeTimeIsHintDueAtDetection() {
		long id = fetchedChild("a", "100 days");
		OffsetDateTime before = dbNow();
		
		// No change time: the "after the last fetch" check does not apply
		processList(List.of(new Listed(uri("a"), "v1", null)));
		
		OffsetDateTime scheduled = row(id).getScheduledAt();
		assertFalse(scheduled.isBefore(before));
		assertFalse(scheduled.isAfter(dbNow()));
		assertTrue(row(id).getHintPending());
		assertEquals("v1", row(id).getLastVersion());
	}
	
	@Test
	void unchangedVersionMakesNoHint() {
		long id = fetchedChild("a", "100 days");
		OffsetDateTime before = row(id).getScheduledAt();
		
		processList(List.of(new Listed(uri("a"), "v0", null)));
		
		assertFalse(row(id).getHintPending());
		assertEquals(before, row(id).getScheduledAt());
	}
	
	@Test
	void neverFetchedChildOnlyRecordsItsVersion() {
		processList(List.of(new Listed(uri("a"), "v1", null)));
		long id = idOf(KIND_MOVIE, uri("a"));
		assertEquals("v1", row(id).getLastVersion());
		
		processList(List.of(new Listed(uri("a"), "v2", null)));
		
		assertFalse(row(id).getHintPending());
		assertEquals("v2", row(id).getLastVersion());
	}
	
	@Test
	void pullInLeavesLeasedEntriesAlone() throws Exception {
		processList(children("idle", "leased"));
		long idle = idOf(KIND_MOVIE, uri("idle"));
		long leased = idOf(KIND_MOVIE, uri("leased"));
		fetched(idle, "100 days");
		fetched(leased, "5 minutes");
		ctx.execute(
			"UPDATE tracked_entry SET last_fetched_at = now() - interval '10 days', last_observed_at = now() - interval '10 days' WHERE id = ?",
			leased
		);
		OffsetDateTime leasedBefore = row(leased).getScheduledAt();
		
		int pulled = transactions.doTransaction(() -> entries.pullIn(sourceId, KIND_MOVIE, Duration.ofDays(2)));
		
		assertEquals(1, pulled);
		assertTrue(row(idle).getScheduledAt().isBefore(dbNow().plusDays(2)));
		assertEquals(leasedBefore, row(leased).getScheduledAt());
	}
	
	@Test
	void firstLastmodIsOnlyRecorded() {
		OffsetDateTime t1 = OffsetDateTime.parse("2026-01-01T00:00:00Z");
		processList(List.of(Listed.of(uri("a"))));
		long a = idOf(KIND_MOVIE, uri("a"));

		processList(List.of(Listed.ofTimestamp(uri("a"), t1)));

		assertFalse(row(a).getHintPending());
		assertEquals(Listed.timestampVersion(t1), row(a).getLastVersion());
	}

	// ----- Expected changes

	/** A page fetched a day ago, with a pending hint, its change expected in {@code expectedIn}. */
	private static long announcedPage(String expectedIn) {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		ctx.execute("""
			UPDATE tracked_entry SET class = 'page:old', observations = 2, changes = 1, exposure = 86400,
				hint_trials = 1, hint_hits = 1, hint_pending = true, expected_change_at = now() + ?::interval
			WHERE id = ?
			""", expectedIn, id);
		return id;
	}

	private static void announce(boolean changed, OffsetDateTime next) {
		page = (_) -> Outcome.ok("page:x", next, (_) -> changed);
	}

	private static void assertAround(OffsetDateTime expected, OffsetDateTime actual) {
		assertEquals(expected.toInstant().getEpochSecond(), actual.toInstant().getEpochSecond(), 30.0);
	}

	@Test
	void retryInTheExpectedChangeWindowOnlyMovesTheSchedule() {
		long id = announcedPage("-10 minutes");
		TrackedEntryRecord before = row(id);
		announce(false, null);

		assertEquals(Result.DONE, process(claimOne(id)));

		TrackedEntryRecord r = row(id);
		assertAround(dbNow().plusMinutes(10), r.getScheduledAt());
		assertAround(dbNow(), r.getLastFetchedAt());
		assertEquals(before.getLastObservedAt(), r.getLastObservedAt());
		assertEquals(before.getExpectedChangeAt(), r.getExpectedChangeAt());
		assertEquals("page:old", r.getClass_());
		assertEquals(2.0, r.getObservations(), 1e-9);
		assertEquals(1.0, r.getChanges(), 1e-9);
		assertEquals(86400.0, r.getExposure(), 1e-9);
		assertEquals(1.0, r.getHintTrials(), 1e-9);
		assertTrue(r.getHintPending());
		assertEquals(0, r.getAttempts());
	}

	@Test
	void retryLateInTheWindowWaitsAtMostAnHour() {
		long id = announcedPage("-5 hours");
		announce(false, null);

		assertEquals(Result.DONE, process(claimOne(id)));

		assertAround(dbNow().plusHours(1), row(id).getScheduledAt());
	}

	@Test
	void retryFollowsASoonerAnnouncedChange() {
		long id = announcedPage("-30 minutes");
		OffsetDateTime expected = row(id).getExpectedChangeAt();
		announce(false, dbNow().plusMinutes(2));

		assertEquals(Result.DONE, process(claimOne(id)));

		assertAround(dbNow().plusMinutes(3), row(id).getScheduledAt());
		assertEquals(expected, row(id).getExpectedChangeAt());
	}

	@Test
	void changeInTheWindowIsOneObservation() {
		long id = announcedPage("-10 minutes");
		announce(true, null);

		assertEquals(Result.DONE, process(claimOne(id)));

		TrackedEntryRecord r = row(id);
		// One observation of the whole day
		assertEquals(2.0 * RevisitPolicy.DECAY + 1.0, r.getObservations(), 1e-9);
		assertEquals(86400.0 * RevisitPolicy.DECAY + 86400.0, r.getExposure(), 120.0);
		assertEquals(RevisitPolicy.DECAY + 1.0, r.getHintTrials(), 1e-9);
		assertEquals(RevisitPolicy.DECAY + 1.0, r.getHintHits(), 1e-9);
		assertFalse(r.getHintPending());
		assertNull(r.getExpectedChangeAt());
		assertAround(dbNow(), r.getLastObservedAt());
		assertEquals("page:x", r.getClass_());
	}

	@Test
	void windowOverWithoutAChangeCompletesNormally() {
		long id = announcedPage("-25 hours");
		announce(false, null);

		assertEquals(Result.DONE, process(claimOne(id)));

		TrackedEntryRecord r = row(id);
		assertEquals(2.0 * RevisitPolicy.DECAY + 1.0, r.getObservations(), 1e-9);
		assertEquals(RevisitPolicy.DECAY, r.getChanges(), 1e-9);
		assertNull(r.getExpectedChangeAt());
		assertAround(dbNow(), r.getLastObservedAt());
	}

	@Test
	void announcedChangeCapsTheNextFetch() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		OffsetDateTime next = dbNow().plusHours(2);
		announce(true, next);

		assertEquals(Result.DONE, process(claimOne(id)));

		TrackedEntryRecord r = row(id);
		assertAround(next.plus(RevisitPolicy.EXPECTED_CHANGE_DELAY), r.getScheduledAt());
		assertEquals(next.toInstant(), r.getExpectedChangeAt().toInstant());
	}

	@Test
	void pastAnnouncedChangeIsNotStored() {
		long id = insert(KIND_PAGE, "https://test.example/a", true, "-1 hour");
		announce(true, dbNow().minusHours(1));

		assertEquals(Result.DONE, process(claimOne(id)));

		assertNull(row(id).getExpectedChangeAt());
		assertTrue(row(id).getScheduledAt().isAfter(dbNow().plusHours(1)));
	}

	@Test
	void failureInTheWindowKeepsTheExpectedChange() {
		long id = announcedPage("-10 minutes");
		TrackedEntryRecord before = row(id);
		page = (_) -> {
			throw new IllegalStateException("Down");
		};

		assertEquals(Result.FAILED, process(claimOne(id)));

		TrackedEntryRecord r = row(id);
		assertEquals(1, r.getFailCount());
		assertEquals(before.getExpectedChangeAt(), r.getExpectedChangeAt());
		assertEquals(before.getLastObservedAt(), r.getLastObservedAt());
	}

	@Test
	void hintIsMeasuredFromTheLastObservation() {
		long id = fetchedChild("a", "100 days");
		// Retried an hour ago without being observed
		ctx.execute("UPDATE tracked_entry SET last_fetched_at = now() - interval '1 hour' WHERE id = ?", id);

		hint("a", dbNow().minusHours(3));

		assertTrue(row(id).getHintPending());
	}

	@Test
	void pullInIsMeasuredFromTheLastObservation() throws Exception {
		long id = fetchedChild("a", "100 days");
		ctx.execute("""
			UPDATE tracked_entry SET last_fetched_at = now() - interval '1 hour', last_observed_at = now() - interval '10 days'
			WHERE id = ?
			""", id);

		int pulled = transactions.doTransaction(() -> entries.pullIn(sourceId, KIND_MOVIE, Duration.ofDays(2)));

		assertEquals(1, pulled);
		assertAround(row(id).getLastObservedAt().plusDays(2), row(id).getScheduledAt());
	}

	// ----- Archive

	@Test
	void snapshotIsSavedOnlyAfterTheCommit() throws Exception {
		URI uri = uri("archived");
		long id = insert(KIND_PAGE, uri.toString(), true, "-1 hour");
		page = (_) -> {
			Archive.current().put("body", "v1".getBytes(StandardCharsets.UTF_8));
			return Outcome.ok(null, (_) -> true);
		};
		assertEquals(Result.DONE, process(claimOne(id)));
		Archive.awaitWrites();

		page = (_) -> {
			Archive.current().put("body", "v2".getBytes(StandardCharsets.UTF_8));
			stealLease(id);
			return Outcome.ok(null, (_) -> true);
		};
		assertEquals(Result.LOST, process(claimOne(id)));
		Archive.awaitWrites();

		try(Archive.Scope scope = Archive.replay(uri)) {
			assertArrayEquals("v1".getBytes(StandardCharsets.UTF_8), scope.get("body"));
		}
	}

	// ----- Run modes

	private static Worker worker() {
		return new Worker(handlers, processor, entries, transactions, new DefaultApplicationArguments(), "normal");
	}

	@Test
	void reindexReplaysWithoutRequestsAndKeepsTheEntry() throws Exception {
		processList(children("m"));
		long id = idOf(KIND_MOVIE, uri("m"));
		assertEquals(Result.DONE, process(claimOne(id)));
		Archive.awaitWrites();

		ctx.execute("UPDATE program SET title = 'X'");
		OffsetDateTime synced = ctx.select(PROGRAM.SYNCED_AT).from(PROGRAM).fetchSingle().value1();
		TrackedEntryRecord before = row(id);
		title = "404"; // A request would fail

		worker().runStartAction(ExtractionMode.REINDEX, handlers.sources());

		assertEquals("A", ctx.select(PROGRAM.TITLE).from(PROGRAM).fetchSingle().value1());
		assertEquals(synced, ctx.select(PROGRAM.SYNCED_AT).from(PROGRAM).fetchSingle().value1());
		assertEquals(before, row(id));
	}

	@Test
	void fullRunMakesIdleEntriesDue() throws Exception {
		long idle = insert(KIND_PAGE, "https://test.example/idle", true, "10 days");
		long leased = insert(KIND_PAGE, "https://test.example/leased", true, "5 minutes");
		OffsetDateTime leasedBefore = row(leased).getScheduledAt();

		worker().runStartAction(ExtractionMode.FULL, handlers.sources());

		assertFalse(row(idle).getScheduledAt().isAfter(OffsetDateTime.now()));
		assertEquals(leasedBefore, row(leased).getScheduledAt());
	}

	/** With its own handlers, so the shared ones keep only the test source. */
	private static Worker localWorker(Website... websites) throws Exception {
		EntryHandlers local = new EntryHandlers(entries, transactions);
		local.register(new TestWebsite(), sourceId);

		for(Website website : websites) {
			local.register(website, sources.register(website.name(), website.title()));
		}

		MaintenanceHandler maintenance = new MaintenanceHandler(entries, local, datasetMeta);
		EntryProcessor localProcessor = new EntryProcessor(local, maintenance, entries, transactions, new TrackedEntryEvents());
		return new Worker(local, localProcessor, entries, transactions, new DefaultApplicationArguments(), "normal");
	}

	private static void setSourceStats(double budgetPerHour, int maxConcurrency) {
		ctx.update(SOURCE_STATS)
			.set(SOURCE_STATS.BUDGET_PER_HOUR, budgetPerHour)
			.set(SOURCE_STATS.MAX_CONCURRENCY, maxConcurrency)
			.where(SOURCE_STATS.SOURCE_ID.eq(sourceId))
			.execute();
	}

	@Test
	void untilDueIsTheEarliestActiveEntry() {
		ctx.execute("DELETE FROM tracked_entry WHERE kind = ?", KIND_LIST);
		assertNull(entries.untilDue(sourceId)); // Maintenance only

		insert(KIND_PAGE, "https://test.example/later", true, "1 hour");
		long inactive = insert(KIND_PAGE, "https://test.example/inactive", true, "-3 hours");
		ctx.execute("UPDATE tracked_entry SET status = 'inactive' WHERE id = ?", inactive);
		Duration untilDue = entries.untilDue(sourceId);
		assertTrue(untilDue.compareTo(Duration.ofMinutes(59)) > 0 && untilDue.compareTo(Duration.ofHours(1)) <= 0);

		insert(KIND_PAGE, "https://test.example/overdue", false, "-1 hour");
		untilDue = entries.untilDue(sourceId);
		assertTrue(untilDue.compareTo(Duration.ofMinutes(-61)) > 0 && untilDue.compareTo(Duration.ofMinutes(-59)) < 0);
	}

	@Test
	void slowSourceDoesNotBlockOthers() throws Exception {
		CountDownLatch slowStarted = new CountDownLatch(1);
		CountDownLatch slowRelease = new CountDownLatch(1);
		CountDownLatch fastDone = new CountDownLatch(1);
		Website slow = new Website() {

			@Override
			public void register(EntryRegistrar registrar) {
				registrar.handler(KIND_PAGE, (_) -> {
					slowStarted.countDown();
					slowRelease.await();
					return Outcome.ok("page:x", (_) -> true);
				});
			}

			@Override public String name() { return "test-slow"; }
			@Override public String title() { return "Slow"; }
		};

		Worker worker = localWorker(slow);
		short slowId = sources.idOf("test-slow");
		ctx.execute("DELETE FROM tracked_entry WHERE kind = ?", KIND_LIST);
		ctx.execute("""
			INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at)
			VALUES (?, ?, 'https://slow.test/a', ?, now())
			""", slowId, KIND_PAGE, KIND_PAGE);
		// Due later, its loop must wake for it
		insert(KIND_PAGE, "https://test.example/fast", false, "3 seconds");
		page = (_) -> {
			fastDone.countDown();
			return Outcome.ok("page:x", (_) -> true);
		};

		worker.start();

		try {
			assertTrue(slowStarted.await(10, TimeUnit.SECONDS));
			assertTrue(fastDone.await(10, TimeUnit.SECONDS), "The fast source waited for the slow one");
		} finally {
			slowRelease.countDown();
			worker.destroy();
		}
	}

	@Test
	void slotFreesWithoutWaitingForTheBatch() throws Exception {
		CountDownLatch blockedStarted = new CountDownLatch(1);
		CountDownLatch blockedRelease = new CountDownLatch(1);
		CountDownLatch otherDone = new CountDownLatch(1);
		setSourceStats(36_000.0, 2);
		ctx.execute("DELETE FROM tracked_entry WHERE kind = ?", KIND_LIST);
		insert(KIND_PAGE, "https://test.example/blocked", false, "0 seconds");
		insert(KIND_PAGE, "https://test.example/other", false, "3 seconds");
		page = (c) -> {
			if(c.entry().uri().getPath().equals("/blocked")) {
				blockedStarted.countDown();
				blockedRelease.await();
			} else {
				otherDone.countDown();
			}

			return Outcome.ok("page:x", (_) -> true);
		};

		Worker worker = localWorker();
		worker.start();

		try {
			assertTrue(blockedStarted.await(10, TimeUnit.SECONDS));
			assertTrue(otherDone.await(10, TimeUnit.SECONDS), "The free slot waited for the blocked entry");
		} finally {
			blockedRelease.countDown();
			worker.destroy();
		}
	}

	@Test
	void discoveredChildrenAreClaimedAfterTheParent() throws Exception {
		CountDownLatch childDone = new CountDownLatch(1);
		setSourceStats(36_000.0, 1);
		listKind = KIND_PAGE;
		listed = children("child");
		page = (_) -> {
			childDone.countDown();
			return Outcome.ok("page:x", (_) -> true);
		};

		Worker worker = localWorker();
		worker.start();

		try {
			// Well below MAX_IDLE, so woken by the finished list
			assertTrue(childDone.await(10, TimeUnit.SECONDS), "The child waited for the idle sleep");
		} finally {
			worker.destroy();
		}
	}

	@Test
	void requestInsideTransactionIsRejected() {
		Web.Request request = Web.Request.of(uri("x")).GET();
		assertThrows(IllegalStateException.class, () -> transactions.doTransaction(() -> Web.request(request)));
	}

	// ----- Maintenance

	@Test
	void maintenanceLearnsPriorsAndBumpsTheVersionOnlyOnChange() throws Exception {
		for(int i = 0; i < 40; ++i) {
			long id = insert(KIND_PAGE, "https://test.example/p" + i, true, "1 day");
			ctx.execute("""
				UPDATE tracked_entry SET class = 'page:x', observations = 5, changes = 1,
					exposure = 5 * 86400, hint_trials = 2, hint_hits = 1
				WHERE id = ?
				""", id);
		}

		programs.sync(movie(uri("v"), "V"), OffsetDateTime.now());
		List<TrackedEntry> due = entries.claimMaintenance(Map.of(sourceId, SOURCE));
		assertEquals(1, due.size());
		assertEquals(Result.DONE, process(due.get(0)));

		var stats = ctx.selectFrom(CLASS_STATS).where(CLASS_STATS.CLASS.eq("page:x")).fetchSingle();
		assertEquals(40, stats.getSampleCount());
		assertEquals(1.0 / (5 * 86400), stats.getLambdaPrior(), 1e-12);
		assertEquals(0.5, stats.getTrustPrior(), 1e-12);
		assertEquals(40, ctx.selectFrom(CLASS_STATS).where(CLASS_STATS.CLASS.eq(KIND_PAGE)).fetchSingle().getSampleCount());
		assertNotNull(entries.sourceStats(sourceId).getUpdatedAt());
		assertEquals(1, datasetMeta.version());

		// The maintenance runs every 15 minutes
		long maintenance = due.get(0).id();
		assertTrue(row(maintenance).getScheduledAt().isAfter(OffsetDateTime.now().plusMinutes(14)));

		makeDue(maintenance);
		assertEquals(Result.DONE, process(entries.claimMaintenance(Map.of(sourceId, SOURCE)).get(0)));
		assertEquals(1, datasetMeta.version());

		programs.sync(movie(uri("v"), "V2"), OffsetDateTime.now());
		assertEquals(2, datasetMeta.bumpIfChanged());
		assertNull(datasetMeta.bumpIfChanged());
	}

	@Test
	void seedsAreCreatedOnce() throws Exception {
		handlers.register(new TestWebsite(), sourceId);

		assertEquals(1, ctx.fetchCount(TRACKED_ENTRY, TRACKED_ENTRY.KIND.eq(KIND_LIST)));
		assertEquals(1, ctx.fetchCount(TRACKED_ENTRY, TRACKED_ENTRY.KIND.eq(TrackedEntryRepository.KIND_MAINTENANCE)));
		assertThrows(IllegalArgumentException.class, () -> handlers.register(new Website() {

			@Override
			public void register(EntryRegistrar registrar) {
				registrar.seed("unknown", LIST_URI);
			}

			@Override
			public String name() {
				return SOURCE;
			}

			@Override
			public String title() {
				return "Test";
			}
		}, sourceId));
	}
}
