package com.jipbyul.api.support;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** PostgreSQL 16에 운영 Flyway migration 전체를 적용하는 통합 테스트 기반. */
public abstract class PostgresIntegrationTestSupport {

    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("postgis/postgis:16-3.5")
                            .asCompatibleSubstituteFor("postgres"))
                    .withCreateContainerCmdModifier(command -> command.withPlatform("linux/amd64"));

    protected static DataSource dataSource;
    protected static JdbcClient jdbcClient;

    @BeforeAll
    static void startPostgres() {
        POSTGRES.start();

        DriverManagerDataSource testDataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        dataSource = testDataSource;
        jdbcClient = JdbcClient.create(testDataSource);

        Flyway.configure()
                .dataSource(testDataSource)
                .locations("filesystem:" + migrationDirectory())
                .load()
                .migrate();
    }

    @AfterAll
    static void stopPostgres() {
        POSTGRES.stop();
    }

    private static String migrationDirectory() {
        Path projectDirectory = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path siblingDirectory = projectDirectory.resolve("../db/migration").normalize();
        Path rootDirectory = projectDirectory.resolve("db/migration").normalize();
        Path migrationDirectory = Files.isDirectory(siblingDirectory) ? siblingDirectory : rootDirectory;
        if (!Files.isDirectory(migrationDirectory)) {
            throw new IllegalStateException("db/migration 경로를 찾을 수 없습니다: " + projectDirectory);
        }
        return migrationDirectory.toString();
    }
}
