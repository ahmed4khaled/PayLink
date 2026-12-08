package com.paylink.paylink;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class PostgresMigrationIT {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Test
    void migratesOnceAcrossApplicationRestarts() {
        try (ConfigurableApplicationContext first = startFlywayProbe()) {
            JdbcTemplate jdbc = first.getBean(JdbcTemplate.class);
            int version = jdbc.queryForObject("SELECT current_setting('server_version_num')::int", Integer.class);
            assertEquals(17, version / 10000);
            assertEquals("applied", jdbc.queryForObject(
                    "SELECT marker FROM foundation_migration_probe WHERE id = 1", String.class));
            assertMigrationAppliedOnce(jdbc);
            jdbc.update("UPDATE foundation_migration_probe SET marker = 'after-startup' WHERE id = 1");
        }

        try (ConfigurableApplicationContext second = startFlywayProbe()) {
            JdbcTemplate jdbc = second.getBean(JdbcTemplate.class);
            assertMigrationAppliedOnce(jdbc);
            assertEquals("after-startup", jdbc.queryForObject(
                    "SELECT marker FROM foundation_migration_probe WHERE id = 1", String.class));
        }
    }

    @Test
    void defaultMigrationLocationExcludesTestFixture() {
        try (ConfigurableApplicationContext app = start("--spring.flyway.schemas=runtime_probe",
                "--spring.jpa.properties.hibernate.default_schema=runtime_probe")) {
            JdbcTemplate jdbc = app.getBean(JdbcTemplate.class);
            assertNull(jdbc.queryForObject(
                    "SELECT to_regclass('runtime_probe.foundation_migration_probe')::text", String.class));
        }
    }

    private ConfigurableApplicationContext startFlywayProbe() {
        // This isolated fixture contains only the Flyway probe table.
        return start("--spring.flyway.locations=classpath:db/foundation-test", "--spring.jpa.hibernate.ddl-auto=none");
    }

    private ConfigurableApplicationContext start(String flywayOption, String hibernateOption) {
        return new SpringApplicationBuilder(PaylinkApplication.class)
                .web(WebApplicationType.NONE)
                .run(
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        flywayOption,
                        "--spring.jpa.hibernate.ddl-auto=none");
    }

    private void assertMigrationAppliedOnce(JdbcTemplate jdbc) {
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history "
                + "WHERE version = '1' AND success", Integer.class));
    }
}
