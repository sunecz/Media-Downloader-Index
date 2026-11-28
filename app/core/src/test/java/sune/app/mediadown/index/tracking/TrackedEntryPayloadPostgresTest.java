package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static sune.app.mediadown.index.db.Tables.SOURCE_STATS;
import static sune.app.mediadown.index.db.Tables.TRACKED_ENTRY;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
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

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.db.enums.TrackedStatus;
import sune.app.mediadown.index.db.tables.records.TrackedEntryRecord;
import sune.app.mediadown.index.repository.DatasetMetaRepository;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.EntryProcessor.Result;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.Transactions;

class TrackedEntryPayloadPostgresTest {

	private static final String SOURCE = "test";
	private static final String KIND_LIST = "list";
	private static final String KIND_CHILD = "child";
	private static final URI LIST_URI = URI.create("https://test.example/list");

	private static PostgreSQLContainer database;
	private static DSLContext ctx;
	private static TrackedEntryRepository entries;
	private static EntryProcessor processor;
	private static short sourceId;

	// Set by the tests
	private static volatile List<Listed> listed;
	private static volatile EntryContext.Result synced;
	private static final List<Payload> seen = new CopyOnWriteArrayList<>();

	private static final class TestWebsite implements Website {

		@Override
		public void register(EntryRegistrar registrar) {
			registrar.handler(KIND_LIST, (_) -> {
				List<Listed> children = listed;
				return Outcome.ok(null, (c) -> {
					synced = c.discovery().sync(KIND_CHILD, children);
					return synced.changed();
				});
			});
			registrar.handler(KIND_CHILD, (context) -> {
				seen.add(context.payload());
				return Outcome.ok("v", (_) -> true);
			});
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

		DataSource transactional = new TransactionAwareDataSourceProxy(dataSource);
		ctx = DSL.using(new DefaultConfiguration()
			.set(new DataSourceConnectionProvider(transactional))
			.set(SQLDialect.POSTGRES));
		Transactions transactions = new DefaultTransactions(new DataSourceTransactionManager(dataSource));

		sourceId = new sune.app.mediadown.index.repository.SourceRepository(ctx).register(SOURCE, "Test");
		entries = new TrackedEntryRepository(ctx);
		EntryHandlers handlers = new EntryHandlers(entries, transactions);
		MaintenanceHandler maintenance = new MaintenanceHandler(entries, handlers, new DatasetMetaRepository(ctx));
		processor = new EntryProcessor(handlers, maintenance, entries, transactions, new TrackedEntryEvents());
		handlers.register(new TestWebsite(), sourceId);
	}

	@AfterAll
	static void stopDatabase() {
		database.stop();
	}

	@BeforeEach
	void reset() {
		listed = List.of();
		synced = null;
		seen.clear();
		ctx.execute("TRUNCATE tracked_entry, class_stats CASCADE");
		ctx.update(SOURCE_STATS)
			.set(SOURCE_STATS.N, 0.5)
			.set(SOURCE_STATS.S, 1.0)
			.set(SOURCE_STATS.BUDGET_PER_HOUR, 60.0)
			.set(SOURCE_STATS.MAX_CONCURRENCY, 1)
			.set(SOURCE_STATS.UPDATED_AT, (OffsetDateTime) null)
			.execute();
		// Truncating removed the seed
		entries.ensureSource(sourceId, Map.of(KIND_LIST, List.of(LIST_URI)));
	}

	private static URI uri(String name) {
		return URI.create("https://test.example/" + name);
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

	private static TrackedEntry claimOne(long id) {
		makeDue(id);
		return entries.claim(sourceId, SOURCE, 100).stream().filter((e) -> e.id() == id).findFirst().orElseThrow();
	}

	private static Result process(TrackedEntry entry) {
		return processor.process(entry, new SourceSettings(entries.sourceStats(sourceId), entries.classStats(sourceId)));
	}

	private static void processList(List<Listed> children) {
		listed = children;
		assertEquals(Result.DONE, process(claimOne(idOf(KIND_LIST, LIST_URI))));
	}

	private static Listed child(String name, Payload payload) {
		return Listed.of(uri(name)).withPayload(payload);
	}

	private static Payload data(String json) {
		return Payload.ofData(JSON.read(json));
	}

	/** Makes the child look fetched a day ago, due in the given time. */
	private static void fetched(long id, String scheduledIn) {
		ctx.execute("""
			UPDATE tracked_entry SET last_version = 'v0', last_fetched_at = now() - interval '1 day',
				last_observed_at = now() - interval '1 day', scheduled_at = now() + ?::interval
			WHERE id = ?
			""", scheduledIn, id);
	}

	private static Payload stored(long id) {
		var json = row(id).getPayload();
		return json == null ? null : Payload.fromJSON(JSON.read(json.data()));
	}

	@Test
	void insertStoresThePayloadAndTheHandlerGetsIt() {
		Payload payload = new Payload(
			"POST", Map.of("Accept", List.of("application/json")), "{\"q\":1}", null
		).withData(JSON.read("{\"channels\": [\"serial\"]}"));
		processList(List.of(child("a", payload), child("b", Payload.EMPTY)));

		long a = idOf(KIND_CHILD, uri("a"));
		long b = idOf(KIND_CHILD, uri("b"));
		assertEquals(payload, stored(a));
		assertNull(row(b).getPayload());
		assertEquals(2, synced.inserted());

		assertEquals(Result.DONE, process(claimOne(a)));
		assertEquals(Result.DONE, process(claimOne(b)));
		assertEquals(List.of(payload, Payload.EMPTY), seen);
	}

	@Test
	void duplicateInTheListingKeepsTheFirst() {
		processList(List.of(child("a", data("{\"n\": 1}")), child("a", data("{\"n\": 2}"))));

		assertEquals(data("{\"n\": 1}"), stored(idOf(KIND_CHILD, uri("a"))));
	}

	@Test
	void reactivationSetsThePayload() {
		processList(List.of(child("a", data("{\"n\": 1}")), child("b", Payload.EMPTY)));
		long a = idOf(KIND_CHILD, uri("a"));
		processList(List.of(child("b", Payload.EMPTY)));
		assertEquals(TrackedStatus.inactive, row(a).getStatus());

		processList(List.of(child("a", data("{\"n\": 2}")), child("b", Payload.EMPTY)));

		assertEquals(TrackedStatus.active, row(a).getStatus());
		assertEquals(data("{\"n\": 2}"), stored(a));
		assertEquals(1, synced.reactivated());
		assertEquals(0, synced.updated());
	}

	@Test
	void changedPayloadIsStoredAndPullsAnIdleChildInWithoutBeingAHint() {
		processList(List.of(child("a", data("{\"n\": 1}"))));
		long a = idOf(KIND_CHILD, uri("a"));
		fetched(a, "100 days");
		TrackedEntryRecord before = row(a);

		processList(List.of(child("a", data("{\"n\": 2}"))));

		TrackedEntryRecord after = row(a);
		assertEquals(1, synced.updated());
		assertEquals(0, synced.hinted());
		assertTrue(synced.changed());
		assertEquals(data("{\"n\": 2}"), stored(a));
		assertTrue(after.getScheduledAt().isBefore(OffsetDateTime.now().plusMinutes(1)));
		// Not a hint
		assertFalse(after.getHintPending());
		assertEquals(before.getHintTrials(), after.getHintTrials());
		assertEquals(before.getHintHits(), after.getHintHits());
		assertEquals(before.getLastVersion(), after.getLastVersion());
	}

	@Test
	void unchangedPayloadChangesNothing() {
		processList(List.of(child("a", data("{\"n\": 1}"))));
		long a = idOf(KIND_CHILD, uri("a"));
		fetched(a, "100 days");
		TrackedEntryRecord before = row(a);

		processList(List.of(child("a", data("{\"n\": 1}"))));

		assertEquals(0, synced.updated());
		assertFalse(synced.changed());
		assertEquals(before, row(a));
	}

	@Test
	void emptyPayloadClearsOneAndIsNoChangeWithoutOne() {
		processList(List.of(child("a", data("{\"n\": 1}")), child("b", Payload.EMPTY)));
		long a = idOf(KIND_CHILD, uri("a"));
		long b = idOf(KIND_CHILD, uri("b"));
		fetched(a, "100 days");
		fetched(b, "100 days");
		TrackedEntryRecord beforeB = row(b);

		processList(List.of(child("a", Payload.EMPTY), child("b", Payload.EMPTY)));

		assertEquals(1, synced.updated());
		assertNull(row(a).getPayload());
		assertTrue(row(a).getScheduledAt().isBefore(OffsetDateTime.now().plusMinutes(1)));
		assertEquals(beforeB, row(b));
	}

	@Test
	void leasedChildGetsThePayloadButIsNotRescheduled() {
		processList(List.of(child("a", data("{\"n\": 1}"))));
		long a = idOf(KIND_CHILD, uri("a"));
		// Due within the lease looks claimed
		fetched(a, "5 minutes");
		OffsetDateTime scheduled = row(a).getScheduledAt();

		processList(List.of(child("a", data("{\"n\": 2}"))));

		assertEquals(1, synced.updated());
		assertEquals(data("{\"n\": 2}"), stored(a));
		assertEquals(scheduled, row(a).getScheduledAt());
	}

	@Test
	void neverFetchedChildInBackoffIsPulledIn() {
		processList(List.of(child("a", data("{\"n\": 1}"))));
		long a = idOf(KIND_CHILD, uri("a"));
		// A failed first fetch backs off
		ctx.execute("UPDATE tracked_entry SET scheduled_at = now() + interval '1 hour' WHERE id = ?", a);

		processList(List.of(child("a", data("{\"n\": 2}"))));

		assertEquals(data("{\"n\": 2}"), stored(a));
		assertEquals(1, synced.updated());
		assertTrue(row(a).getScheduledAt().isBefore(OffsetDateTime.now().plusMinutes(1)));
		assertNull(row(a).getLastFetchedAt());
	}
}
