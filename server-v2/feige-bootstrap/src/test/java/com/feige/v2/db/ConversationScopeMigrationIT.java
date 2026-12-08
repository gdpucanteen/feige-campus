package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ConversationScopeMigrationIT {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("feige_campus_v2")
            .withUsername("feige")
            .withPassword("feige");

    private Flyway flyway(MigrationVersion target) {
        return Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    @Test
    void legacyMixedMessagesStayInOrdinaryThreadAndNewListingsGetSeparateThreads() {
        flyway(MigrationVersion.fromVersion("206")).migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        String oldId = "00000000000000000000000000000001";
        String buyer = "00000000000000000000000000000002";
        String seller = "00000000000000000000000000000003";
        String firstListing = "00000000000000000000000000000004";
        String lastListing = "00000000000000000000000000000005";
        String nextListing = "00000000000000000000000000000006";
        jdbc.execute("INSERT INTO conversation (id, tenant_id, participant_a, participant_b, created_at, "
                + "version, listing_id) VALUES (X'" + oldId + "', 1, X'" + buyer + "', X'" + seller
                + "', UTC_TIMESTAMP(6), 1, X'" + lastListing + "')");
        jdbc.execute("INSERT INTO conversation_listing_link (tenant_id, conversation_id, listing_id, created_at) "
                + "VALUES (1, X'" + oldId + "', X'" + firstListing + "', UTC_TIMESTAMP(6))");

        // 只跑被测的 V207；LATEST 会把后续迁移也算进来，导致该断言随版本增长失效。
        assertThat(flyway(MigrationVersion.fromVersion("207")).migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT listing_id IS NULL FROM conversation WHERE id = X'" + oldId + "'",
                Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM conversation_listing_link "
                + "WHERE conversation_id = X'" + oldId + "'", Integer.class)).isEqualTo(2);

        insertConversation(jdbc, "00000000000000000000000000000007", buyer, seller, lastListing);
        insertConversation(jdbc, "00000000000000000000000000000008", buyer, seller, nextListing);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE tenant_id = 1 "
                + "AND participant_a = X'" + buyer + "' AND participant_b = X'" + seller + "'",
                Integer.class)).isEqualTo(3);
        assertThatThrownBy(() -> insertConversation(jdbc, "00000000000000000000000000000009",
                buyer, seller, lastListing)).isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }

    private static void insertConversation(JdbcTemplate jdbc, String id, String buyer, String seller, String listing) {
        jdbc.execute("INSERT INTO conversation (id, tenant_id, participant_a, participant_b, created_at, "
                + "version, listing_id) VALUES (X'" + id + "', 1, X'" + buyer + "', X'" + seller
                + "', UTC_TIMESTAMP(6), 1, X'" + listing + "')");
    }
}
