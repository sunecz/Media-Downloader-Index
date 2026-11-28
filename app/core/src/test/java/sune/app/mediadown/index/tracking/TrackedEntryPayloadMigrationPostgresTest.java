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

/** V9: existing entries have no payload. */
class TrackedEntryPayloadMigrationPostgresTest {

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
	void existingEntriesHaveNoPayload() throws Exception {
		flyway("8").migrate();

		try(Connection connection = connection()) {
			connection.createStatement().execute("INSERT INTO source (name) VALUES ('test')");
			connection.createStatement().execute("""
				INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at)
				SELECT id, 'movie', 'https://test.example/a', 'movie', now() FROM source WHERE name = 'test'
				""");
		}

		flyway(null).migrate();

		try(Connection connection = connection()) {
			try(ResultSet result = connection.createStatement().executeQuery("SELECT payload FROM tracked_entry")) {
				result.next();
				assertNull(result.getString("payload"));
			}

			connection.createStatement().execute("""
				UPDATE tracked_entry SET payload = '{"data": {"a": 1}}'::jsonb
				WHERE uri = 'https://test.example/a'
				""");

			try(ResultSet result = connection.createStatement().executeQuery(
					"SELECT payload->'data'->>'a' AS a FROM tracked_entry")) {
				result.next();
				assertEquals("1", result.getString("a"));
			}
		}
	}
}
