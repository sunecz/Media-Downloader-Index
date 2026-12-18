package sune.app.mediadown.index.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.Transactions;

class EpisodeRepositoryPostgresTest {

	private static final String SOURCE = "iprima";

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
		episodes = new EpisodeRepository(ctx);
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

	// Syncs the episodes as a slice of the pass that started at the given time
	private boolean slice(OffsetDateTime passStart, Episode... listed) throws Exception {
		return transactions.doTransaction(
			() -> episodes.syncSlice(programId, SOURCE, List.of(listed), passStart, OffsetDateTime.now())
		);
	}

	private boolean sync(Episode... listed) throws Exception {
		return slice(OffsetDateTime.now(), listed);
	}

	private boolean sweep(OffsetDateTime passStart) throws Exception {
		return transactions.doTransaction(
			() -> episodes.deactivateUnseen(List.of(programId), passStart, OffsetDateTime.now())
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

		assertTrue(sync(first, unnumbered));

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
		sync(episode);
		OffsetDateTime modified = column(EPISODE.MODIFIED_AT, episode);
		OffsetDateTime seriesModified = programColumn(PROGRAM.MODIFIED_AT);

		assertFalse(sync(episode("e1", 1, 1)));

		assertEquals(modified, column(EPISODE.MODIFIED_AT, episode));
		assertEquals(seriesModified, programColumn(PROGRAM.MODIFIED_AT));
	}

	@Test
	void changedAvailabilityIsAChangeAndBumpsTheSeries() throws Exception {
		Episode episode = episode("e1", 1, 1);
		episode.availability(EpisodeAvailability.UNAVAILABLE);
		sync(episode);
		OffsetDateTime seriesModified = programColumn(PROGRAM.MODIFIED_AT);

		assertTrue(sync(episode("e1", 1, 1)));

		assertEquals(sune.app.mediadown.index.db.enums.EpisodeAvailability.free, column(EPISODE.AVAILABILITY, episode));
		assertTrue(programColumn(PROGRAM.MODIFIED_AT).isAfter(seriesModified));
	}

	@Test
	void sweepDeactivatesOnlyTheEpisodesTheStartedPassDidNotSee() throws Exception {
		Episode a = episode("a", 1, 1), b = episode("b", 1, 2), c = episode("c", 1, 3);
		sync(a, b, c);

		OffsetDateTime pass = OffsetDateTime.now();
		slice(pass, a);
		slice(pass, c);

		assertTrue(sweep(pass));
		assertFalse(column(EPISODE.ACTIVE, b));
		assertTrue(column(EPISODE.ACTIVE, a));
		assertTrue(column(EPISODE.ACTIVE, c));
	}

	@Test
	void nothingIsDeactivatedBeforeTheSweep() throws Exception {
		Episode a = episode("a", 1, 1), b = episode("b", 1, 2);
		sync(a, b);

		slice(OffsetDateTime.now(), a);

		assertTrue(column(EPISODE.ACTIVE, b));
	}

	@Test
	void sweepKeepsEpisodesOfALaterPass() throws Exception {
		Episode a = episode("a", 1, 1), b = episode("b", 1, 2);
		OffsetDateTime first = OffsetDateTime.now().minusMinutes(2);
		slice(first, a, b);
		OffsetDateTime second = OffsetDateTime.now().minusMinutes(1);
		slice(second, a);

		assertTrue(sweep(second));
		assertFalse(column(EPISODE.ACTIVE, b));
		assertFalse(sweep(second));
	}

	@Test
	void unchangedEpisodeIsStampedWithoutBeingRewritten() throws Exception {
		Episode a = episode("a", 1, 1);
		sync(a);
		OffsetDateTime modified = column(EPISODE.MODIFIED_AT, a);
		OffsetDateTime pass = OffsetDateTime.now().plusMinutes(1).truncatedTo(java.time.temporal.ChronoUnit.MICROS);

		assertFalse(slice(pass, episode("a", 1, 1)));

		assertEquals(modified, column(EPISODE.MODIFIED_AT, a));
		assertEquals(pass, column(EPISODE.SYNCED_AT, a));
	}

	@Test
	void reappearingEpisodeIsActiveAgain() throws Exception {
		Episode a = episode("a", 1, 1), b = episode("b", 1, 2);
		sync(a, b);
		OffsetDateTime pass = OffsetDateTime.now().plusMinutes(1);
		slice(pass, a);
		sweep(pass);
		assertFalse(column(EPISODE.ACTIVE, b));

		assertTrue(sync(a, b));

		assertTrue(column(EPISODE.ACTIVE, b));
	}

	@Test
	void knownAreTheActiveEpisodesOfTheSeries() throws Exception {
		Episode a = episode("a", 1, 1), b = episode("b", 1, 2);
		sync(a, b);
		OffsetDateTime pass = OffsetDateTime.now().plusMinutes(1);
		slice(pass, a);
		sweep(pass);

		assertEquals(Set.of(a.uri()), episodes.known(programId));
		assertEquals(Set.of(a.uri()), episodes.knownOf(List.of(programId)));
	}

	@Test
	void episodesAreDeletedWithTheirSeries() throws Exception {
		Episode a = episode("a", 1, 1);
		sync(a);

		ctx.deleteFrom(PROGRAM).where(PROGRAM.ID.eq(programId)).execute();

		assertEquals(0, ctx.fetchCount(EPISODE, EPISODE.URI.eq(a.uri())));
	}

	private boolean syncAsMovie(boolean replaceEpisodes) throws Exception {
		Movie movie = new Movie();
		movie.source(SOURCE);
		movie.uri(seriesUri);
		movie.title("Test");
		movie.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{}"));
		return transactions.doTransaction(() -> programs.sync(movie, OffsetDateTime.now(), replaceEpisodes));
	}

	@Test
	void aSeriesWithoutEpisodesCanBecomeAMovie() throws Exception {
		String uid = programColumn(PROGRAM.UID);

		assertTrue(syncAsMovie(false));

		assertEquals(programId, programs.idOf(seriesUri));
		assertEquals(uid, programColumn(PROGRAM.UID));
		assertEquals(sune.app.mediadown.index.db.enums.ProgramType.movie, programColumn(PROGRAM.TYPE));
	}

	@Test
	void aSeriesWithEpisodesIsSkippedAsAMovie() throws Exception {
		sync(episode("e1", 1, 1));

		assertFalse(syncAsMovie(false));

		assertEquals(sune.app.mediadown.index.db.enums.ProgramType.tv_series, programColumn(PROGRAM.TYPE));
		assertEquals(1, ctx.fetchCount(EPISODE, EPISODE.PROGRAM_ID.eq(programId)));
	}

	@Test
	void aSeriesWithEpisodesBecomesAMovieWhenReplacingThem() throws Exception {
		String uid = programColumn(PROGRAM.UID);
		sync(episode("e1", 1, 1));

		assertTrue(syncAsMovie(true));

		assertEquals(programId, programs.idOf(seriesUri));
		assertEquals(uid, programColumn(PROGRAM.UID));
		assertEquals(sune.app.mediadown.index.db.enums.ProgramType.movie, programColumn(PROGRAM.TYPE));
		assertEquals(0, ctx.fetchCount(EPISODE, EPISODE.PROGRAM_ID.eq(programId)));
		assertEquals(sune.app.mediadown.index.entity.ProgramType.MOVIE, programs.typeOf(seriesUri));
	}
}
