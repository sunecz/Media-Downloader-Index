package sune.app.mediadown.index.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

class EpisodeMigrationPostgresTest {

	private static PostgreSQLContainer database;

	@BeforeAll
	static void startDatabase() {
		database = new PostgreSQLContainer("postgres:18.7-alpine3.24");
		database.start();
	}

	@BeforeEach
	void resetSchema() throws Exception {
		try(Connection connection = connection(); Statement statement = connection.createStatement()) {
			statement.execute("DROP SCHEMA public CASCADE");
			statement.execute("CREATE SCHEMA public");
		}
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

	private static String insertEpisode(String uid, String uri, long programId, Integer season) {
		return "INSERT INTO episode (uid, uri, program_id, season, modified_at) VALUES ('"
			+ uid + "', '" + uri + "', " + programId + ", " + season + ", now())";
	}

	@Test
	void existingProgramsGetNoEpisodeStateAndOnlySeriesTakeEpisodes() throws Exception {
		flyway("10").migrate();

		try(Connection connection = connection(); Statement statement = connection.createStatement()) {
			statement.execute("INSERT INTO source (name) VALUES ('test')");
			statement.execute("""
				INSERT INTO program (uid, uri, type, source_id, source_data, source_data_format, synced_at, modified_at)
				SELECT u.uid, u.uri, u.type::program_type, source.id, '{}', 'jsonld', now(), now()
				FROM source, (VALUES
					('aaaaaaaaaaaaaaaa', 'https://test.example/series', 'tv_series'),
					('bbbbbbbbbbbbbbbb', 'https://test.example/movie', 'movie')
				) AS u(uid, uri, type)
				""");
		}

		flyway("11").migrate();

		try(Connection connection = connection(); Statement statement = connection.createStatement()) {
			try(ResultSet result = statement.executeQuery(
					"SELECT episodes_synced_at, episodes_full_synced_at FROM program")) {
				while(result.next()) {
					assertNull(result.getObject(1));
					assertNull(result.getObject(2));
				}
			}

			long series = idOf(statement, "https://test.example/series");
			long movie = idOf(statement, "https://test.example/movie");

			statement.execute(insertEpisode("cccccccccccccccc", "https://test.example/series/e1", series, 1));
			assertThrows(SQLException.class, () -> statement.execute(
				insertEpisode("dddddddddddddddd", "https://test.example/movie/e1", movie, 1)
			));
			assertThrows(SQLException.class, () -> statement.execute(
				insertEpisode("eeeeeeeeeeeeeeee", "https://test.example/series/e2", series, -1)
			));
			assertThrows(SQLException.class, () -> statement.execute(
				"UPDATE episode SET availability = 'maybe'"
			));

			statement.execute("DELETE FROM program WHERE id = " + series);

			try(ResultSet result = statement.executeQuery("SELECT count(*) FROM episode")) {
				result.next();
				assertEquals(0, result.getInt(1));
			}
		}
	}

	@Test
	void theSyncStateMovesToTheTrackedEntry() throws Exception {
		flyway("11").migrate();

		try(Connection connection = connection(); Statement statement = connection.createStatement()) {
			statement.execute("INSERT INTO source (name) VALUES ('test2')");
			statement.execute("""
				INSERT INTO program (uid, uri, type, source_id, source_data, source_data_format, synced_at, modified_at)
				SELECT 'ffffffffffffffff', 'https://test2.example/series', 'tv_series', source.id, '{}', 'jsonld', now(), now()
				FROM source WHERE name = 'test2'
				""");
			long series = idOf(statement, "https://test2.example/series");
			statement.execute(insertEpisode("gggggggggggggggg", "https://test2.example/series/e1", series, 1)
				.replace("now())", "'2026-01-02T03:04:05Z')"));
		}

		flyway(null).migrate();

		try(Connection connection = connection(); Statement statement = connection.createStatement()) {
			try(ResultSet result = statement.executeQuery(
					"SELECT synced_at = modified_at FROM episode WHERE uid = 'gggggggggggggggg'")) {
				result.next();
				assertEquals(true, result.getBoolean(1));
			}

			assertThrows(SQLException.class, () -> statement.executeQuery("SELECT episodes_synced_at FROM program"));
			assertThrows(SQLException.class, () -> statement.executeQuery("SELECT episodes_full_synced_at FROM program"));
			long series = idOf(statement, "https://test2.example/series");
			assertThrows(SQLException.class, () -> statement.execute(
				"INSERT INTO episode (uid, uri, program_id, modified_at) VALUES ('hhhhhhhhhhhhhhhh', 'x', "
					+ series + ", now())"
			));

			try(ResultSet result = statement.executeQuery("SELECT state FROM tracked_entry LIMIT 1")) {
				assertEquals(false, result.next() && result.getObject(1) != null);
			}
		}
	}

	private static long idOf(Statement statement, String uri) throws SQLException {
		try(ResultSet result = statement.executeQuery("SELECT id FROM program WHERE uri = '" + uri + "'")) {
			result.next();
			return result.getLong(1);
		}
	}
}
