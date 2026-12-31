import java.nio.file.Path;

import org.flywaydb.core.Flyway;
import org.jooq.codegen.GenerationTool;
import org.jooq.meta.jaxb.Configuration;
import org.jooq.meta.jaxb.Database;
import org.jooq.meta.jaxb.ForcedType;
import org.jooq.meta.jaxb.Generate;
import org.jooq.meta.jaxb.Generator;
import org.jooq.meta.jaxb.Jdbc;
import org.jooq.meta.jaxb.Target;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Generates the jOOQ classes from the Flyway migrations. Starts a temporary PostgreSQL
 * container, applies the migrations and generates the classes from the resulting schema.
 * Run via the {@code jooq-codegen} Maven profile, the only argument is the module directory.
 */
public final class JooqCodegen {
	
	private static final String IMAGE = "postgres:18.7-alpine3.24";
	private static final String PACKAGE = "sune.app.mediadown.index.db";
	private static final String SUPPORT = PACKAGE + ".support";
	
	public static void main(String[] args) throws Exception {
		Path module = Path.of(args[0]).toAbsolutePath();
		
		try(PostgreSQLContainer db = new PostgreSQLContainer(IMAGE)) {
			db.start();
			
			Flyway.configure()
				.dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
				.locations("filesystem:" + module.resolve("src/main/resources/db/migration"))
				.load()
				.migrate();
			
			GenerationTool.generate(new Configuration()
				.withJdbc(new Jdbc()
					.withDriver("org.postgresql.Driver")
					.withUrl(db.getJdbcUrl())
					.withUser(db.getUsername())
					.withPassword(db.getPassword()))
				.withGenerator(new Generator()
					.withDatabase(new Database()
						.withName("org.jooq.meta.postgres.PostgresDatabase")
						.withInputSchema("public")
						.withOutputSchemaToDefault(true)
						.withExcludes("flyway_schema_history")
						.withForcedTypes(
							new ForcedType()
								.withUserType("java.net.URI")
								.withConverter(SUPPORT + ".UriConverter")
								.withIncludeExpression("(program|episode)\\.(uri|image)|tracked_entry\\.uri"),
							new ForcedType()
								.withUserType("java.time.Duration")
								.withConverter(SUPPORT + ".DurationConverter")
								.withIncludeExpression("(program|episode)\\.duration|source_stats\\.(i_min|lag)|class_stats\\.(i_max|hint_max_delay)")))
					.withGenerate(new Generate()
						.withJavaTimeTypes(true)
						.withRecords(true)
						.withPojos(false)
						.withDaos(false)
						.withGeneratedAnnotation(false))
					.withTarget(new Target()
						.withPackageName(PACKAGE)
						.withDirectory(module.resolve("src/generated/java").toString()))));
		}
	}
}
