package org.kobol_lang.examples.orders;

import org.flywaydb.core.Flyway;

import javax.sql.DataSource;

/** Runs the versioned PostgreSQL schema before the service starts. */
public final class DatabaseMigrator {
    private DatabaseMigrator() {
    }

    public static void migrate(DataSource dataSource) {
        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()
            .migrate();
    }
}
