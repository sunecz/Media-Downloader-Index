package sune.app.mediadown.index.program;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static sune.app.mediadown.index.db.Tables.EPISODE;
import static sune.app.mediadown.index.db.Tables.PROGRAM;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.GenreRepository;
import sune.app.mediadown.index.repository.PersonRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.repository.SourceRepository;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.ExtractionMode;
import sune.app.mediadown.index.tracking.Outcome;
import sune.app.mediadown.index.tracking.RevisitPolicy;
import sune.app.mediadown.index.tracking.TrackedEntry;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.Transactions;

class ProgramEntryHandlerEpisodesPostgresTest {

	private static final String SOURCE = "iprima";
	private static final Duration REFRESH = Duration.ofDays(7);

	private static PostgreSQLContainer database;
	private static DSLContext ctx;
	private static Transactions transactions;
	private static ProgramRepository programs;
	private static EpisodeRepository episodes;

	private URI uri;
	private int counter;

	// What the fake lister was asked, and what it answers
	private final List<EpisodeLister.Mode> modes = new ArrayList<>();
	private final List<Set<URI>> knowns = new ArrayList<>();
	private List<Episode> listed = List.of();
	private boolean full = true;
	private Exception failure;

	@BeforeAll
	static void startDatabase() {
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

		SourceRepository sources = new SourceRepository(ctx);
		sources.register(SOURCE, "iPrima");
		programs = new ProgramRepository(ctx, sources, new GenreRepository(ctx), new PersonRepository(ctx));
		episodes = new EpisodeRepository(ctx, REFRESH);
		transactions = new DefaultTransactions(new DataSourceTransactionManager(dataSource));
	}

	@AfterAll
	static void stopDatabase() {
		database.stop();
	}

	@BeforeEach
	void newSeries() {
		uri = URI.create("https://www.iprima.cz/serialy/test-" + (++counter) + "-" + System.nanoTime());
		modes.clear();
		knowns.clear();
		listed = List.of();
		full = true;
		failure = null;
	}

	private ProgramEntryHandler handler() {
		return new ProgramEntryHandler(
			(_) -> {
				TVSeries series = new TVSeries();
				series.title("Test");
				series.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{}"));
				return series;
			},
			programs,
			ProgramEntryHandler.Lifecycle.DEFAULT,
			(_, _, mode, known) -> {
				modes.add(mode);
				knowns.add(known);

				if(failure != null) {
					throw failure;
				}

				return new EpisodeLister.Listing(listed, full);
			},
			episodes
		);
	}

	private Episode episode(String name) {
		Episode episode = new Episode();
		episode.uri(URI.create(uri + "/" + name));
		episode.title(name);
		return episode;
	}

	private void handle(ExtractionMode mode) throws Exception {
		TrackedEntry entry = new TrackedEntry(
			1L, (short) 1, SOURCE, ProgramEntryHandler.KIND_TV_SERIES, uri, null, null, "tv_series:running:young",
			OffsetDateTime.now(), null, null, OffsetDateTime.now(), 0, 0, RevisitPolicy.Stats.EMPTY, false, null, null
		);
		EntryContext context = new EntryContext() {

			@Override
			public TrackedEntry entry() {
				return entry;
			}

			@Override
			public ExtractionMode mode() {
				return mode;
			}

			@Override
			public Discovery discovery() {
				throw new UnsupportedOperationException();
			}

			@Override
			public void linkRef(long refId) {
			}
		};

		Outcome outcome = handler().handle(context);
		transactions.doTransaction(() -> outcome.write().apply(context));
	}

	private int stored() {
		return ctx.fetchCount(EPISODE, EPISODE.PROGRAM_ID.eq(programId()));
	}

	private int active() {
		return ctx.fetchCount(EPISODE, EPISODE.PROGRAM_ID.eq(programId()), EPISODE.ACTIVE.isTrue());
	}

	private long programId() {
		return programs.idOf(uri);
	}

	private OffsetDateTime programFullSyncedAt() {
		return ctx.select(PROGRAM.EPISODES_FULL_SYNCED_AT).from(PROGRAM).where(PROGRAM.URI.eq(uri)).fetchSingle().value1();
	}

	@Test
	void firstVisitListsInFullAndStoresTheEpisodes() throws Exception {
		listed = List.of(episode("a"), episode("b"));

		handle(ExtractionMode.NORMAL);

		assertEquals(List.of(EpisodeLister.Mode.FULL), modes);
		assertEquals(2, stored());
		assertTrue(programFullSyncedAt() != null);
	}

	@Test
	void laterVisitListsIncrementallyWithTheKnownEpisodes() throws Exception {
		listed = List.of(episode("a"), episode("b"));
		handle(ExtractionMode.NORMAL);

		full = false;
		listed = List.of(episode("c"));
		handle(ExtractionMode.NORMAL);

		assertEquals(List.of(EpisodeLister.Mode.FULL, EpisodeLister.Mode.INCREMENTAL), modes);
		assertEquals(Set.of(episode("a").uri(), episode("b").uri()), knowns.get(1));
		assertEquals(3, stored());
	}

	@Test
	void fullPassIsDueAgainAfterTheRefreshInterval() throws Exception {
		listed = List.of(episode("a"));
		handle(ExtractionMode.NORMAL);
		ctx.update(PROGRAM)
			.set(PROGRAM.EPISODES_FULL_SYNCED_AT, OffsetDateTime.now().minus(REFRESH).minusMinutes(1))
			.where(PROGRAM.URI.eq(uri))
			.execute();

		handle(ExtractionMode.NORMAL);

		assertEquals(List.of(EpisodeLister.Mode.FULL, EpisodeLister.Mode.FULL), modes);
	}

	@Test
	void fullPassDeactivatesAndAnIncrementalOneDoesNot() throws Exception {
		listed = List.of(episode("a"), episode("b"));
		handle(ExtractionMode.NORMAL);

		full = false;
		listed = List.of(episode("a"));
		handle(ExtractionMode.NORMAL);
		assertEquals(2, active());

		ctx.update(PROGRAM).set(PROGRAM.EPISODES_FULL_SYNCED_AT, (OffsetDateTime) null).where(PROGRAM.URI.eq(uri)).execute();
		full = true;
		handle(ExtractionMode.NORMAL);
		assertEquals(1, active());
	}

	@Test
	void failedListingKeepsTheStoredEpisodesAndStillSyncsTheProgram() throws Exception {
		listed = List.of(episode("a"));
		handle(ExtractionMode.NORMAL);
		OffsetDateTime fullAt = programFullSyncedAt();

		failure = new java.io.IOException("down");
		handle(ExtractionMode.NORMAL);

		assertEquals(1, stored());
		assertEquals(fullAt, programFullSyncedAt());
	}

	@Test
	void emptyListingKeepsTheStoredEpisodes() throws Exception {
		listed = List.of(episode("a"));
		handle(ExtractionMode.NORMAL);

		listed = List.of();
		handle(ExtractionMode.NORMAL);

		assertEquals(1, active());
	}

	@Test
	void reindexListsIncrementallyAndKeepsTheSyncState() throws Exception {
		listed = List.of(episode("a"));
		handle(ExtractionMode.NORMAL);
		OffsetDateTime fullAt = programFullSyncedAt();

		full = false;
		listed = List.of(episode("a"), episode("b"));
		handle(ExtractionMode.REINDEX);

		assertEquals(EpisodeLister.Mode.INCREMENTAL, modes.get(1));
		assertEquals(2, stored());
		assertEquals(fullAt, programFullSyncedAt());
		assertFalse(modes.isEmpty());
	}
}
