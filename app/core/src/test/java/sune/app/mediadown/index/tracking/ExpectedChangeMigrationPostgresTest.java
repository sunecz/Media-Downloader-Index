package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

class ExpectedChangeMigrationPostgresTest {

	private static PostgreSQLContainer database;

	@BeforeAll
	static void startDatabase() {
		database = new PostgreSQLContainer("postgres:18.7-alpine3.24");
		database.start();
	}

	@AfterAll
	static void stopDatabase() {
		database.stop();
	}

	private static Flyway flyway(String target) {
		var configuration = Flyway.configure()
			.dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
		return (target != null ? configuration.target(target) : configuration).load();
	}

	private static Connection connection() throws Exception {
		return DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
	}

	@Test
	void observationsStartAtTheLastFetches() throws Exception {
		flyway("6").migrate();

		try(Connection connection = connection()) {
			connection.createStatement().execute("""
				INSERT INTO source (name) VALUES ('test');
				INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at, last_fetched_at)
				SELECT id, 'movie', u.uri, 'movie', now(), u.fetched
				FROM source, (VALUES
					('https://test.example/fetched', '2026-11-20T10:00:00Z'::timestamptz),
					('https://test.example/fresh', NULL)
				) AS u(uri, fetched);
				""");
		}

		flyway(null).migrate();

		try(Connection connection = connection();
				ResultSet result = connection.createStatement().executeQuery("""
					SELECT last_fetched_at, last_observed_at, expected_change_at FROM tracked_entry ORDER BY uri
					""")) {
			result.next();
			assertEquals(result.getObject("last_fetched_at"), result.getObject("last_observed_at"));
			assertNull(result.getObject("expected_change_at"));
			result.next();
			assertNull(result.getObject("last_observed_at"));
			assertNull(result.getObject("expected_change_at"));
		}
	}
}
