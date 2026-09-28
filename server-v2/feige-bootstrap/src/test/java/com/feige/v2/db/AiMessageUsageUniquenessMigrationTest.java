package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class AiMessageUsageUniquenessMigrationTest {

    @Test
    void migrationRepairsDuplicatesBeforeAddingUniqueUsageIndex() throws IOException {
        String migration = Files.readString(migrationDir().resolve("V34__ai_message_usage_unique.sql"));
        String rollback = Files.readString(migrationDir().resolve("rollback/U34__ai_message_usage_unique.sql"));

        assertThat(migration).containsIgnoringCase("CREATE TEMPORARY TABLE");
        assertThat(migration).containsIgnoringCase("NOT EXISTS");
        assertThat(migration).containsIgnoringCase("UPDATE ai_usage_record");
        assertThat(migration).containsIgnoringCase("DELETE m");
        assertThat(migration).containsIgnoringCase("information_schema.STATISTICS");
        assertThat(migration).containsIgnoringCase("uk_ai_message_usage_record");
        assertThat(migration).containsIgnoringCase("ADD UNIQUE INDEX");
        assertThat(migration.indexOf("UPDATE ai_usage_record"))
                .isLessThan(migration.indexOf("ADD UNIQUE INDEX"));
        assertThat(migration.indexOf("DELETE m"))
                .isLessThan(migration.indexOf("ADD UNIQUE INDEX"));
        assertThat(rollback).containsIgnoringCase("DROP INDEX");
        assertThat(rollback).containsIgnoringCase("uk_ai_message_usage_record");
    }

    private static Path migrationDir() {
        Path cursor = Path.of("").toAbsolutePath();
        while (cursor != null) {
            Path candidate = cursor.resolve("feige-bootstrap/src/main/resources/db/migration");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            candidate = cursor.resolve("server-v2/feige-bootstrap/src/main/resources/db/migration");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            cursor = cursor.getParent();
        }
        throw new IllegalStateException("V2 migration directory not found");
    }
}
