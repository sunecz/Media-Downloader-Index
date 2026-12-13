package sune.app.mediadown.index.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static sune.app.mediadown.index.db.Tables.EPISODE;
import static sune.app.mediadown.index.db.Tables.PROGRAM;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.Field;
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

import sune.app.mediadown.index.db.support.Uid;
import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.Transactions;

class EpisodeRepositoryPostgresTest {

	private static final String SOURCE = "iprima";
	private static final Duration REFRESH = Duration.ofDays(7);

	private static PostgreSQLContainer database;
	private static DSLContext ctx;
	private static Transactions transactions;
	private static ProgramRepository programs;
	private static EpisodeRepository episodes;

	private URI seriesUri;
	private long programId;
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
	void newSeries() throws Exception {
		seriesUri = URI.create("https://www.iprima.cz/serialy/test-" + (++counter) + "-" + System.nanoTime());
		TVSeries series = new TVSeries();
		series.source(SOURCE);
		series.uri(seriesUri);
		series.title("Test");
		series.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{}"));
		transactions.doTransaction(() -> programs.sync(series, OffsetDateTime.now()));
		programId = programs.idOf(seriesUri);
	}

	private Episode episode(String name, Integer season, Integer number) {
		Episode episode = new Episode();
		episode.uri(URI.create(seriesUri + "/" + name));
		episode.title(name);
		episode.season(season);
		episode.number(number);
		episode.availability(EpisodeAvailability.FREE);
		return episode;
	}

	private boolean sync(boolean full, boolean keepSyncState, Episode... listed) throws Exception {
		return transactions.doTransaction(
			() -> episodes.sync(programId, SOURCE, List.of(listed), full, OffsetDateTime.now(), keepSyncState)
		);
	}

	private <T> T column(Field<T> field, Episode episode) {
		return ctx.select(field).from(EPISODE).where(EPISODE.URI.eq(episode.uri())).fetchSingle().value1();
	}

	private <T> T programColumn(Field<T> field) {
		return ctx.select(field).from(PROGRAM).where(PROGRAM.ID.eq(programId)).fetchSingle().value1();
	}

	@Test
	void newEpisodesAreStoredWithTheirFields() throws Exception {
		Episode first = episode("e1", 1, 1);
		first.description("Text");
		first.duration(Duration.ofMinutes(42));
		first.extra().set("id", "x");
		Episode unnumbered = episode("e2", null, null);
		unnumbered.availability(null);

		assertTrue(sync(false, false, first, unnumbered));

		assertEquals(Uid.of(Uid.KIND_EPISODE, SOURCE, first.uri().toString()), column(EPISODE.UID, first));
		assertEquals(1, column(EPISODE.SEASON, first));
		assertEquals(1, column(EPISODE.NUMBER, first));
		assertEquals(Duration.ofMinutes(42), column(EPISODE.DURATION, first));
		assertEquals(sune.app.mediadown.index.db.enums.EpisodeAvailability.free, column(EPISODE.AVAILABILITY, first));
		assertEquals(programId, column(EPISODE.PROGRAM_ID, first));
		assertNull(column(EPISODE.SEASON, unnumbered));
		assertNull(column(EPISODE.NUMBER, unnumbered));
		assertNull(column(EPISODE.AVAILABILITY, unnumbered));
	}

	@Test
	void unchangedEpisodesAreNotRewrittenAndDoNotBumpTheSeries() throws Exception {
		Episode episode = episode("e1", 1, 1);
		sync(false, false, episode);
		OffsetDateTime modified = column(EPISODE.MODIFIED_AT, episode);
		OffsetDateTime seriesModified = programColumn(PROGRAM.MODIFIED_AT);

		assertFalse(sync(false, false, episode("e1", 1, 1)));

		assertEquals(modified, column(EPISODE.MODIFIED_AT, episode));
		assertEquals(seriesModified, programColumn(PROGRAM.MODIFIED_AT));
	}

	@Test
	void changedAvailabilityIsAChangeAndBumpsTheSeries() throws Exception {
		Episode episode = episode("e1", 1, 1);
		episode.availability(EpisodeAvailability.UNAVAILABLE);
		sync(false, false, episode);
		OffsetDateTime seriesModified = programColumn(PROGRAM.MODIFIED_AT);

		assertTrue(sync(false, false, episode("e1", 1, 1)));

		assertEquals(sune.app.mediadown.index.db.enums.EpisodeAvailability.free, column(EPISODE.AVAILABILITY, episode));
		assertTrue(programColumn(PROGRAM.MODIFIED_AT).isAfter(seriesModified));
	}

	@Test
	void fullListingDeactivatesMissingEpisodesAndKeepsReappearingOnesActive() throws Exception {
		Episode a = episode("a", 1, 1), b = episode("b", 1, 2), c = episode("c", 1, 3);
		sync(true, false, a, b, c);

		assertTrue(sync(true, false, a, c));
		assertFalse(column(EPISODE.ACTIVE, b));
		assertTrue(column(EPISODE.ACTIVE, a));

		assertTrue(sync(true, false, a, b, c));
		assertTrue(column(EPISODE.ACTIVE, b));
	}

	@Test
	void incrementalListingNeverDeactivates() throws Exception {
		Episode a = episode("a", 1, 1), b = episode("b", 1, 2);
		sync(true, false, a, b);

		assertFalse(sync(false, false, a));

		assertTrue(column(EPISODE.ACTIVE, b));
	}

	@Test
	void stateTracksFullPassesAndActiveEpisodes() throws Exception {
		EpisodeRepository.State empty = episodes.state(seriesUri);
		assertNull(empty.fullSyncedAt());
		assertTrue(empty.known().isEmpty());
		assertTrue(empty.fullDue(OffsetDateTime.now(), REFRESH));

		Episode a = episode("a", 1, 1), b = episode("b", 1, 2);
		sync(true, false, a, b);
		sync(true, false, a);

		EpisodeRepository.State full = episodes.state(seriesUri);
		assertNotNull(full.fullSyncedAt());
		assertEquals(Set.of(a.uri()), full.known());
		assertNotNull(programColumn(PROGRAM.EPISODES_SYNCED_AT));
		assertFalse(full.fullDue(OffsetDateTime.now(), REFRESH));
		assertTrue(full.fullDue(OffsetDateTime.now().plus(REFRESH), REFRESH));
	}

	@Test
	void incrementalPassKeepsTheFullTimestamp() throws Exception {
		Episode a = episode("a", 1, 1);
		sync(true, false, a);
		OffsetDateTime full = programColumn(PROGRAM.EPISODES_FULL_SYNCED_AT);
		OffsetDateTime synced = programColumn(PROGRAM.EPISODES_SYNCED_AT);

		sync(false, false, episode("b", 1, 2));

		assertEquals(full, programColumn(PROGRAM.EPISODES_FULL_SYNCED_AT));
		assertTrue(programColumn(PROGRAM.EPISODES_SYNCED_AT).isAfter(synced));
	}

	@Test
	void reindexKeepsTheSyncTimestamps() throws Exception {
		sync(true, false, episode("a", 1, 1));
		OffsetDateTime full = programColumn(PROGRAM.EPISODES_FULL_SYNCED_AT);
		OffsetDateTime synced = programColumn(PROGRAM.EPISODES_SYNCED_AT);

		assertTrue(sync(true, true, episode("a", 1, 1), episode("b", 1, 2)));

		assertEquals(full, programColumn(PROGRAM.EPISODES_FULL_SYNCED_AT));
		assertEquals(synced, programColumn(PROGRAM.EPISODES_SYNCED_AT));
	}

	@Test
	void episodesAreDeletedWithTheirSeries() throws Exception {
		Episode a = episode("a", 1, 1);
		sync(true, false, a);

		ctx.deleteFrom(PROGRAM).where(PROGRAM.ID.eq(programId)).execute();

		assertEquals(0, ctx.fetchCount(EPISODE, EPISODE.URI.eq(a.uri())));
	}
}
