package sune.app.mediadown.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Map;

import org.apache.jena.fuseki.main.FusekiServer;
import org.apache.jena.query.DatasetFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Types;
import sune.app.mediadown.index.extract.ExtractionContext;
import sune.app.mediadown.index.extract.ProgramState;
import sune.app.mediadown.index.util.DefaultTransactions;

class ExtractionContextFusekiTest {
	
	private static FusekiServer server;
	private static ApplicationConfiguration configuration;
	private static ExtractionContext context;
	
	private URI uri;
	
	@BeforeAll
	static void startDatabase() {
		server = FusekiServer.create()
			.port(0)
			.add("/mdi", DatasetFactory.createTxnMem(), true)
			.build()
			.start();
		
		StandardEnvironment env = new StandardEnvironment();
		env.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
			"APP_DB_URI", "http://localhost:" + server.getPort() + "/mdi",
			"APP_DB_USER", "test",
			"APP_DB_PASS", "test"
		)));
		
		configuration = new ApplicationConfiguration(env);
		configuration.init();
		
		var entityManager = configuration.entityManager();
		var transactions = new DefaultTransactions(
			configuration.transactionManager(configuration.entityManagerFactory(), entityManager)
		);
		
		context = new ExtractionContext(env, entityManager, transactions);
	}
	
	@AfterAll
	static void stopDatabase() {
		configuration.close();
		server.stop();
	}
	
	private int counter;
	
	@BeforeEach
	void newProgram() {
		uri = URI.create("https://www.iprima.cz/test/movie-" + (++counter) + "-" + System.nanoTime());
		context.resetChangeCount();
	}
	
	private Movie movie(String title) {
		Movie movie = new Movie();
		movie.setSource("iprima");
		movie.setUri(uri);
		movie.setIsActive(true);
		movie.setTitle(title);
		return movie;
	}
	
	private ProgramState state() {
		return context.programStates(Types.MOVIE, "iprima").get(uri);
	}
	
	@Test
	void newProgramIsStoredAsUpdatedAndCounted() throws Exception {
		assertNull(state());
		
		context.doUpdate(movie("A"));
		
		ProgramState state = state();
		assertNotNull(state);
		assertTrue(state.active());
		assertNotNull(state.changedDate());
		assertEquals(1, context.changeCount());
	}
	
	@Test
	void unchangedProgramOnlyRefreshesChangedDateWithoutCountingAChange() throws Exception {
		context.doUpdate(movie("A"));
		OffsetDateTime first = state().changedDate();
		context.resetChangeCount();
		
		Thread.sleep(20);
		context.doUpdate(movie("A"));
		
		OffsetDateTime second = state().changedDate();
		assertTrue(second.isAfter(first), "changedDate not refreshed: " + first + " -> " + second);
		assertEquals(0, context.changeCount());
	}
	
	@Test
	void changedProgramIsCounted() throws Exception {
		context.doUpdate(movie("A"));
		context.resetChangeCount();
		
		context.doUpdate(movie("B"));
		
		assertEquals(1, context.changeCount());
	}
	
	@Test
	void inaccessibleProgramStaysActiveWithOldDataAndIsMarkedOnce() throws Exception {
		context.doUpdate(movie("A"));
		OffsetDateTime updated = state().changedDate();
		context.resetChangeCount();
		
		context.markInaccessible(Movie.class, uri);
		
		ProgramState state = state();
		assertTrue(state.active());
		assertEquals(updated, state.changedDate());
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
		assertEquals(1, context.changeCount());
		
		context.deactivate(Movie.class, uri);
		assertEquals(1, context.changeCount());
	}
	
	@Test
	void reactivatedProgramIsActiveAgain() throws Exception {
		context.doUpdate(movie("A"));
		context.deactivate(Movie.class, uri);
		
		context.doUpdate(movie("A"));
		
		assertTrue(state().active());
	}
}
