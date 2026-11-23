package sune.app.mediadown.index.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V5 keeps the existing credits, their roles become text. */
class CreditRoleMigrationPostgresTest {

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
	void existingRolesBecomeText() throws Exception {
		flyway("4").migrate();

		try(Connection connection = connection()) {
			connection.createStatement().execute("""
				INSERT INTO source (name) VALUES ('test');
				INSERT INTO program (uid, uri, type, source_id, source_data, source_data_format, synced_at, modified_at)
				SELECT '0000000000000001', 'https://test.example/a', 'movie', id, '{}', 'jsonld', now(), now()
				FROM source;
				INSERT INTO person (uid, source_id, key, name)
				SELECT '0000000000000002', id, 'name:a', 'A' FROM source;
				INSERT INTO program_credit (program_id, role, person_id, position)
				SELECT p.id, r.role::credit_role, n.id, 0
				FROM program p, person n, (VALUES ('actor'), ('director')) AS r(role);
				""");
		}

		flyway(null).migrate();

		try(Connection connection = connection()) {
			List<String> roles = new ArrayList<>();

			try(ResultSet result = connection.createStatement().executeQuery(
					"SELECT role FROM program_credit ORDER BY role")) {
				while(result.next()) {
					roles.add(result.getString("role"));
				}
			}

			assertEquals(List.of("actor", "director"), roles);
			connection.createStatement().execute("""
				INSERT INTO program_credit (program_id, role, person_id, position)
				SELECT program_id, 'kamera', person_id, 0 FROM program_credit LIMIT 1
				""");

			try(ResultSet result = connection.createStatement().executeQuery(
					"SELECT 1 FROM pg_type WHERE typname = 'credit_role'")) {
				assertFalse(result.next());
			}
		}
	}
}
