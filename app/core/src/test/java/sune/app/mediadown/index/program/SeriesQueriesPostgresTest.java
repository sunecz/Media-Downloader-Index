package sune.app.mediadown.index.program;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.DataSourceConnectionProvider;
import org.jooq.impl.DefaultConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import sune.app.mediadown.index.tracking.TrackedEntryRepository;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.Transactions;

class SeriesQueriesPostgresTest {

	private static final String SOURCE = "iprima";

	private static PostgreSQLContainer database;
	private static DSLContext ctx;
	private static Transactions transactions;
	private static ProgramRepository programs;
	private static EpisodeRepository episodes;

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
		episodes = new EpisodeRepository(ctx);
		transactions = new DefaultTransactions(new DataSourceTransactionManager(dataSource));
	}

	@AfterAll
	static void stopDatabase() {
		database.stop();
	}

	private static long series(String uri, String title, String tag, boolean active) throws Exception {
		TVSeries series = new TVSeries();
		series.source(SOURCE);
		series.uri(URI.create(uri));
		series.title(title);
		series.numberOfSeasons(2);
		series.extra().set("ids", JSONCollection.ofObject("tagId", tag));
		series.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{}"));
		transactions.doTransaction(() -> programs.sync(series, OffsetDateTime.now()));

		if(!active) {
			programs.deactivate(series.uri(), OffsetDateTime.now());
		}

		return programs.idOf(series.uri());
	}

	private static void episode(long programId, String uri) throws Exception {
		Episode episode = new Episode();
		episode.uri(URI.create(uri));
		episode.title("");
		episode.extra().set("seriesTags", JSONCollection.ofArray());
		OffsetDateTime now = OffsetDateTime.now();
		transactions.doTransaction(() -> episodes.syncSlice(programId, SOURCE, List.of(episode), now, now));
	}

	@Test
	void findsTheActiveSeriesByAValueOfTheExtra() throws Exception {
		series("https://a.test/tag-1", "Tag 1", "t1", true);
		series("https://a.test/tag-2", "Tag 2", "t1", false);
		series("https://a.test/tag-3", "Tag 3", "t3", true);

		var found = programs.activeSeriesByExtra(SOURCE, "ids.tagId", List.of("t1", "t2"));

		assertEquals(1, found.size());
		assertEquals(URI.create("https://a.test/tag-1"), found.get(0).uri());
		assertEquals(2, found.get(0).numberOfSeasons());
		assertEquals("t1", found.get(0).extra().getString("ids.tagId"));
		assertTrue(programs.activeSeriesByExtra(SOURCE, "ids.tagId", List.of()).isEmpty());
	}

	@Test
	void aSeriesWithEpisodesUnderThePrefixIsFoundByItsUriOrTitle() throws Exception {
		long listed = series("https://www.test/serialy/listed", "Listed Show", "x", true);
		series("https://www.test/serialy/empty", "Empty Show", "x", true);
		episode(listed, "https://www.test/serialy/listed/1");
		URI other = URI.create("https://www.test/serialy/other");

		assertTrue(programs.hasSeriesWithEpisodes(
			SOURCE, "https://www.test/", URI.create("https://www.test/serialy/listed"), null
		));
		assertTrue(programs.hasSeriesWithEpisodes(SOURCE, "https://www.test/", other, "listed show"));
		assertFalse(programs.hasSeriesWithEpisodes(SOURCE, "https://sub.test/", other, "Listed Show"));
		assertFalse(programs.hasSeriesWithEpisodes(SOURCE, "https://www.test/", other, "Empty Show"));
	}

	@Test
	void theSeriesOfASourceHaveTheActiveOnesFirst() throws Exception {
		long inactive = series("https://o.test/old", "Same", "o", false);
		long active = series("https://o.test/new", "Same", "o", true);

		List<Long> ids = programs.seriesOf(SOURCE).stream().map(ProgramRepository.SeriesTitle::id).toList();

		assertTrue(ids.indexOf(active) < ids.indexOf(inactive));
	}

	@Test
	void theProgramsOfTheEpisodesAreTheActiveOnes() throws Exception {
		long active = series("https://p.test/active", "Active", "p", true);
		long inactive = series("https://p.test/inactive", "Inactive", "p", false);
		episode(active, "https://p.test/active/1");
		episode(inactive, "https://p.test/inactive/1");
		URI stored = URI.create("https://p.test/active/1");

		assertEquals(
			Map.of(stored, URI.create("https://p.test/active")),
			episodes.programsOf(List.of(
				stored, URI.create("https://p.test/inactive/1"), URI.create("https://p.test/missing")
			))
		);
	}

	@Test
	void readsTheExtraOfTheEpisodes() throws Exception {
		long id = series("https://e.test/extras", "Extras", "e", true);
		episode(id, "https://e.test/extras/1");

		assertEquals(1, episodes.extras(id).size());
		assertTrue(episodes.extras(id).get(0).has("seriesTags"));
	}

	@Test
	void anIdleEntryIsMadeDueFromTheBeginning() {
		TrackedEntryRepository entries = new TrackedEntryRepository(ctx);
		URI later = URI.create("https://d.test/later#episodes");
		URI soon = URI.create("https://d.test/soon#episodes");

		ctx.execute("""
			INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at, state)
			SELECT id, 'episodes', ?, 'episodes:running', now() + interval '3 days', '{"fullAt": "2026-01-01T00:00:00Z"}'
			FROM source WHERE name = ?
			""", later.toString(), SOURCE);
		ctx.execute("""
			INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at, state)
			SELECT id, 'episodes', ?, 'episodes:running', now() + interval '1 minute', '{}'
			FROM source WHERE name = ?
			""", soon.toString(), SOURCE);

		assertTrue(entries.makeDueIfActive(SOURCE, "episodes", later));
		assertFalse(entries.makeDueIfActive(SOURCE, "episodes", soon));
		assertTrue(ctx.fetchSingle(
			"SELECT scheduled_at <= now() AND state IS NULL FROM tracked_entry WHERE uri = ?", later.toString()
		).get(0, Boolean.class));
	}
}
