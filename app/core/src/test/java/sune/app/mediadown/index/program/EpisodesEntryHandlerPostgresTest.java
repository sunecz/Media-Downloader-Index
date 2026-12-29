package sune.app.mediadown.index.program;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static sune.app.mediadown.index.db.Tables.EPISODE;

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
import sune.app.mediadown.index.tracking.TrackedEntryRepository;
import sune.app.mediadown.index.util.DefaultTransactions;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.Transactions;

class EpisodesEntryHandlerPostgresTest {

	private static final String SOURCE = "iprima";

	private static PostgreSQLContainer database;
	private static DSLContext ctx;
	private static Transactions transactions;
	private static ProgramRepository programs;
	private static EpisodeRepository episodes;

	private URI uri;
	private long programId;
	private int counter;

	// The pages the fake lister serves and what it was asked
	private List<List<String>> pages = List.of();
	private boolean newestFirst;
	private boolean endless;
	private int failAtPage = -1;
	private boolean numbered;
	private int seasonFrom = -1, seasonTo = -1;
	private final List<Integer> requested = new ArrayList<>();

	// The state of the entry between the claims
	private JSONCollection state;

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

	@BeforeEach
	void newSeries() throws Exception {
		uri = URI.create("https://www.iprima.cz/serialy/test-" + (++counter) + "-" + System.nanoTime());
		TVSeries series = new TVSeries();
		series.source(SOURCE);
		series.uri(uri);
		series.title("Test");
		series.sourceData(new SourceData(SourceData.FORMAT_JSONLD, "{}"));
		transactions.doTransaction(() -> programs.sync(series, OffsetDateTime.now()));
		programId = programs.idOf(uri);
		pages = List.of();
		newestFirst = false;
		endless = false;
		failAtPage = -1;
		numbered = false;
		seasonFrom = seasonTo = -1;
		requested.clear();
		state = null;
	}

	private EpisodesEntryHandler handler() {
		return new EpisodesEntryHandler(new EpisodeLister() {

			@Override
			public Page page(TVSeries program, JSONCollection position) throws Exception {
				int index = position != null ? position.getInt("i") : 0;
				requested.add(index);

				if(index == failAtPage) {
					throw new java.io.IOException("down");
				}

				List<String> names = endless ? List.of("e" + index) : pages.get(index);
				List<Episode> listed = names.stream().map((name) -> episode(name)).toList();
				boolean more = endless || index + 1 < pages.size();
				return new Page(listed, more ? JSONCollection.ofObject("i", index + 1) : null);
			}

			@Override
			public boolean newestFirst() {
				return newestFirst;
			}
		}, programs, episodes);
	}

	private Episode episode(String name) {
		Episode episode = new Episode();
		episode.uri(URI.create(uri + "/" + name));
		episode.title(name);

		if(numbered) {
			int number = Integer.parseInt(name.substring(1));
			episode.number(number + 1);
			episode.season(number >= seasonFrom && number <= seasonTo ? 2 : null);
		}

		return episode;
	}

	private static List<List<String>> pagesOf(int count) {
		List<List<String>> pages = new ArrayList<>();

		for(int i = 0; i < count; ++i) {
			pages.add(List.of("e" + i));
		}

		return pages;
	}

	private EntryContext context(ExtractionMode mode) {
		TrackedEntry entry = new TrackedEntry(
			1L, (short) 1, SOURCE, ProgramEntryHandler.KIND_EPISODES, EpisodesEntryHandler.uriOf(uri), programId,
			null, "episodes:running", OffsetDateTime.now().plus(TrackedEntryRepository.LEASE), null, null,
			OffsetDateTime.now(), 0, 0, RevisitPolicy.Stats.EMPTY, false, null, null, state
		);

		return new EntryContext() {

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
	}

	// A claim, the state moves on as the entry's does
	private Outcome claim() throws Exception {
		EntryContext context = context(ExtractionMode.NORMAL);
		Outcome outcome = handler().handle(context);
		transactions.doTransaction(() -> outcome.write().apply(context));

		if(outcome.state() != null) {
			state = outcome.state().value();
		}

		return outcome;
	}

	// Claims up to the end of the pass
	private int pass() throws Exception {
		int claims = 0;

		while(true) {
			++claims;

			if(!claim().isMore()) {
				return claims;
			}
		}
	}

	private int stored() {
		return ctx.fetchCount(EPISODE, EPISODE.PROGRAM_ID.eq(programId));
	}

	private int active() {
		return ctx.fetchCount(EPISODE, EPISODE.PROGRAM_ID.eq(programId), EPISODE.ACTIVE.isTrue());
	}

	private boolean active(String name) {
		return ctx.fetchCount(EPISODE, EPISODE.URI.eq(episode(name).uri()), EPISODE.ACTIVE.isTrue()) == 1;
	}

	private void store(String... names) throws Exception {
		List<Episode> listed = new ArrayList<>();

		for(String name : names) {
			listed.add(episode(name));
		}

		OffsetDateTime past = OffsetDateTime.now().minusHours(1);
		transactions.doTransaction(() -> episodes.syncSlice(programId, SOURCE, listed, past, past));
	}

	@Test
	void firstPassReadsAFewPagesPerClaimAndStoresEverything() throws Exception {
		pages = pagesOf(25);

		assertTrue(claim().isMore());
		assertEquals(10, requested.size());
		assertEquals(10, stored());
		assertTrue(claim().isMore());
		assertEquals(20, stored());
		Outcome last = claim();

		assertTrue(last.isOk());
		assertFalse(last.isMore());
		assertEquals(25, stored());
		assertEquals(25, requested.stream().distinct().count());
	}

	@Test
	void theStateHoldsThePassUntilItEndsAndThenOnlyTheFullTime() throws Exception {
		pages = pagesOf(15);

		claim();
		assertNotNull(state.getCollection("pass"));
		assertEquals(10, state.getInt("pass.pages"));
		assertNull(state.getString("fullAt"));

		claim();
		assertNull(state.getCollection("pass"));
		assertNotNull(state.getString("fullAt"));
	}

	@Test
	void aClaimResumesFromTheStoredPosition() throws Exception {
		pages = pagesOf(25);
		claim();
		requested.clear();

		claim();

		assertEquals(10, requested.get(0));
		assertEquals(19, requested.get(requested.size() - 1));
	}

	@Test
	void aClaimThatCrashedBeforeItsWriteIsRepeated() throws Exception {
		pages = pagesOf(25);
		claim();
		JSONCollection saved = state;
		// The claim read the pages, but its write never happened
		handler().handle(context(ExtractionMode.NORMAL));
		requested.clear();

		state = saved;
		claim();

		assertEquals(10, requested.get(0));
		assertEquals(20, stored());
	}

	@Test
	void aFailedClaimKeepsTheState() throws Exception {
		pages = pagesOf(25);
		claim();
		JSONCollection saved = state;
		failAtPage = 12;

		assertThrows(java.io.IOException.class, this::claim);

		assertEquals(saved, state);
		assertEquals(10, stored());
		failAtPage = -1;
		requested.clear();
		claim();
		assertEquals(10, requested.get(0));
	}

	@Test
	void nothingIsDeactivatedUntilTheFullPassEnds() throws Exception {
		store("old");
		pages = pagesOf(25);

		claim();
		claim();
		assertTrue(active("old"));
		assertTrue(claim().isOk());

		assertFalse(active("old"));
		assertEquals(25, active());
	}

	@Test
	void anEpisodeOfTheEarlierSlicesIsKeptByTheSweep() throws Exception {
		pages = pagesOf(15);

		pass();

		assertEquals(15, active());
	}

	@Test
	void aPassThatSawNoEpisodeDeactivatesNothingAndIsNotFull() throws Exception {
		store("old");
		pages = List.of(List.of());

		assertTrue(claim().isOk());

		assertTrue(active("old"));
		assertNull(state.getString("fullAt"));
	}

	@Test
	void aPassOverTheLimitIsAbandoned() throws Exception {
		store("old");
		endless = true;

		int claims = pass();

		assertEquals(EpisodePass.MAX_PAGES / EpisodePass.PAGES_PER_CLAIM, claims);
		assertTrue(active("old"));
		assertNull(state.getString("fullAt"));
		assertNull(state.getCollection("pass"));
	}

	@Test
	void aRecentFullPassIsFollowedByAnIncrementalOneThatStopsAtTheKnownPage() throws Exception {
		newestFirst = true;
		pages = pagesOf(30);
		pass();
		requested.clear();

		// The newest page is known
		assertTrue(claim().isOk());

		assertEquals(List.of(0), requested);
	}

	@Test
	void anIncrementalPassKeepsTheEpisodesItDidNotSee() throws Exception {
		newestFirst = true;
		pages = List.of(List.of("a"), List.of("b"));
		pass();
		store("old");
		pages = List.of(List.of("new"), List.of("a"), List.of("b"));

		pass();

		assertTrue(active("old"));
		assertTrue(active("new"));
	}

	@Test
	void anIncrementalPassContinuesPastAPageWithSomethingNew() throws Exception {
		newestFirst = true;
		pages = List.of(List.of("a"), List.of("b"), List.of("c"));
		pass();
		requested.clear();
		pages = List.of(List.of("n2"), List.of("n1"), List.of("a"), List.of("b"), List.of("c"));

		pass();

		assertEquals(List.of(0, 1, 2), requested);
		assertEquals(5, active());
	}

	@Test
	void theFullPassIsDueAgainAfterAWhile() throws Exception {
		newestFirst = true;
		pages = pagesOf(3);
		pass();
		store("old");
		state.set("fullAt", OffsetDateTime.now().minus(EpisodePass.FULL_EVERY).minusHours(1).toInstant().toString());

		pass();

		assertFalse(active("old"));
	}

	private void fullPassMade(Duration ago) {
		state.set("fullAt", OffsetDateTime.now().minus(ago).toInstant().toString());
	}

	@Test
	void aLargeListingIsListedInFullLessOften() throws Exception {
		newestFirst = true;
		pages = pagesOf(EpisodePass.LARGE_PAGES + 1);
		pass();
		assertEquals(EpisodePass.LARGE_PAGES + 1, state.getInt("fullPages"));
		store("old");

		fullPassMade(EpisodePass.FULL_EVERY.plusHours(1));
		pass();

		assertTrue(active("old"));
		assertEquals(EpisodePass.LARGE_PAGES + 1, state.getInt("fullPages"));

		fullPassMade(EpisodePass.FULL_EVERY_LARGE.plusHours(1));
		pass();

		assertFalse(active("old"));
	}

	@Test
	void aListerNotNewestFirstAlwaysListsInFull() throws Exception {
		pages = pagesOf(3);
		pass();
		store("old");
		requested.clear();

		pass();

		assertEquals(List.of(0, 1, 2), requested);
		assertFalse(active("old"));
	}

	@Test
	void aMoreOutcomeIsNotTheEndOfTheEntry() throws Exception {
		pages = pagesOf(25);

		Outcome outcome = claim();

		assertTrue(outcome.isMore());
		assertTrue(outcome.isOk());
	}

	@Test
	void reindexReadsEveryPageAndOnlyAdds() throws Exception {
		store("old");
		pages = pagesOf(25);

		EntryContext context = context(ExtractionMode.REINDEX);
		Outcome outcome = handler().handle(context);
		transactions.doTransaction(() -> outcome.write().apply(context));

		assertEquals(25, requested.size());
		assertEquals(26, stored());
		assertTrue(active("old"));
		assertNull(outcome.state());
		assertEquals(Set.of(), Set.of());
	}

	private Integer season(String name) {
		return ctx.select(EPISODE.SEASON).from(EPISODE).where(EPISODE.URI.eq(episode(name).uri())).fetchOne(EPISODE.SEASON);
	}

	private boolean assumed(String name) {
		return ctx.fetchCount(EPISODE, EPISODE.URI.eq(episode(name).uri()), DSL.condition("extra->>'seasonAssumed' = 'true'")) == 1;
	}

	@Test
	void numberedEpisodesWithoutAnySeasonGetTheFirstOne() throws Exception {
		numbered = true;
		pages = pagesOf(25);
		pass();

		assertEquals(1, season("e0"));
		assertEquals(1, season("e24"));
		assertTrue(assumed("e0"));
	}

	@Test
	void aSeasonStatedByASliceStopsTheAssumptionForTheRestOfThePass() throws Exception {
		numbered = true;
		seasonFrom = 10;
		seasonTo = 12;
		pages = pagesOf(25);
		pass();

		assertEquals(1, season("e0"));
		assertEquals(2, season("e11"));
		assertNull(season("e22"));
		assertFalse(assumed("e22"));
	}

	@Test
	void episodesWithoutNumbersKeepNoSeason() throws Exception {
		pages = pagesOf(3);
		pass();

		assertNull(season("e1"));
		assertFalse(assumed("e1"));
	}

	@Test
	void reindexAssumesTheSeasonToo() throws Exception {
		numbered = true;
		pages = pagesOf(12);

		EntryContext context = context(ExtractionMode.REINDEX);
		Outcome outcome = handler().handle(context);
		transactions.doTransaction(() -> outcome.write().apply(context));

		assertEquals(1, season("e5"));
	}
}
