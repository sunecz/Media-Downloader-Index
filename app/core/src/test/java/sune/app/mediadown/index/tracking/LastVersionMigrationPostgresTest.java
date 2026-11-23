package sune.app.mediadown.index.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.OffsetDateTime;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import sune.app.mediadown.index.tracking.EntryContext.Listed;

/** V4 converts the stored lastmods to the versions the sitemaps produce, so no false hints follow. */
class LastVersionMigrationPostgresTest {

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
	void storedLastmodsBecomeTheSitemapVersions() throws Exception {
		flyway("3").migrate();
		OffsetDateTime lastmod = OffsetDateTime.parse("2026-03-04T05:06:07.123456+02:00");

		try(Connection connection = connection()) {
			connection.createStatement().execute("INSERT INTO source (name) VALUES ('test')");

			try(PreparedStatement insert = connection.prepareStatement("""
					INSERT INTO tracked_entry (source_id, kind, uri, class, scheduled_at, last_lastmod)
					SELECT id, 'movie', ?, 'movie', now(), ? FROM source WHERE name = 'test'
					""")) {
				insert.setString(1, "https://test.example/a");
				insert.setObject(2, lastmod);
				insert.execute();
				insert.setString(1, "https://test.example/b");
				insert.setObject(2, null);
				insert.execute();
			}
		}

		flyway(null).migrate();

		try(Connection connection = connection();
				ResultSet result = connection.createStatement().executeQuery(
					"SELECT uri, last_version FROM tracked_entry ORDER BY uri")) {
			result.next();
			assertEquals(
				Listed.ofTimestamp(URI.create("https://test.example/a"), lastmod).version(),
				result.getString("last_version")
			);
			result.next();
			assertNull(result.getString("last_version"));
		}
	}
}
