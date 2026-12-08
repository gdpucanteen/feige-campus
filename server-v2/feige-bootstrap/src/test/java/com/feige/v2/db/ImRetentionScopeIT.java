package com.feige.v2.db;

import static com.feige.v2.infrastructure.db.UuidBytes.toBytes;
import static com.feige.v2.infrastructure.db.UuidBytes.fromBytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Future;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing.State;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.social.JooqImRetentionPort;
import com.feige.v2.infrastructure.db.social.JooqConversationListingLinkPort;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageRepository;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageAdminReadPort;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageReportAccess;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandPayoutHoldRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderImageRetentionRepository;
import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.commerce.port.SecondhandPayoutHoldRepository.HoldRecord;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldType;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaType;
import com.feige.v2.social.port.ImRetentionPort.ExpiredMessage;
import com.feige.v2.social.port.ImRetentionPort.RetentionBatch;
import com.feige.v2.social.port.ImRetentionPort.Scope;
import com.feige.v2.social.domain.DirectMessage;
import org.flywaydb.core.Flyway;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ImRetentionScopeIT {
    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("feige_campus_v2")
            .withUsername("feige")
            .withPassword("feige")
            .withCommand("--default-time-zone=+00:00");

    @Test
    void forumAndListingMessagesUseSeparateCutoffsAndTenantScope() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns "
                + "WHERE table_schema=DATABASE() AND table_name='direct_message' AND column_name='body_search'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT pii_columns FROM schema_catalog WHERE table_name='direct_message'",
                String.class)).isEqualTo("body_ciphertext");
        var port = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");

        PublicId forum = conversation(jdbc, 1L, null);
        PublicId listingId = PublicId.random();
        PublicId listing = conversation(jdbc, 1L, listingId);
        alignParticipants(jdbc, listing, forum);
        PublicId otherSchool = conversation(jdbc, 2L, PublicId.random());
        PublicId forumRecent = message(jdbc, 1L, forum, now.minus(40, ChronoUnit.DAYS));
        PublicId forumOld = message(jdbc, 1L, forum, now.minus(100, ChronoUnit.DAYS));
        PublicId listingRecent = message(jdbc, 1L, listing, now.minus(40, ChronoUnit.DAYS));
        PublicId foreignMessage = message(jdbc, 2L, otherSchool, now.minus(100, ChronoUnit.DAYS));
        PublicId attachmentId = PublicId.random();
        var mediaRepository = new JooqMediaObjectRepository(DSL.using(source, SQLDialect.MYSQL));
        assertThat(mediaRepository.insert(MediaObject.fresh(attachmentId, 1L, PublicId.random(),
                "im/retention/" + attachmentId.value(), MediaType.IMAGE_JPEG, 32L, "aa".repeat(32), now)
                .approved(now))).isTrue();
        jdbc.update("UPDATE direct_message SET media_id=? WHERE id=?",
                toBytes(attachmentId.uuid()), toBytes(forumOld.uuid()));

        assertThat(port.findExpiredBatch(1L, Scope.FORUM, now.minus(90, ChronoUnit.DAYS), now, 20)
                .messages()).extracting(ExpiredMessage::messageId).containsExactly(forumOld);
        RetentionBatch staleListingBatch = port.findExpiredBatch(1L, Scope.SECONDHAND,
                now.minus(30, ChronoUnit.DAYS), now, 20);
        assertThat(staleListingBatch.messages()).extracting(ExpiredMessage::messageId)
                .containsExactly(listingRecent);
        orderWithOpenCase(jdbc, 1L, listingId, now);
        jdbc.update("INSERT INTO conversation_listing_link (tenant_id, conversation_id, listing_id, created_at) "
                        + "VALUES (?, ?, ?, ?)",
                1L, toBytes(forum.uuid()), toBytes(listingId.uuid()), Timestamp.from(now));
        assertThat(port.findExpiredBatch(1L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 20))
                .extracting(RetentionBatch::isEmpty).isEqualTo(true);
        assertThat(port.findExpiredBatch(1L, Scope.FORUM, now.minus(30, ChronoUnit.DAYS), now, 20)
                .isEmpty()).as("V207 历史关联会话不得绕过开放仲裁保护").isTrue();
        assertThat(port.destroyBatch(staleListingBatch, now, "held-case")).isZero();
        jdbc.update("UPDATE secondhand_order_arbitration SET has_open_case=0, has_unexecuted_case=0 WHERE tenant_id=?", 1L);
        assertThat(port.findExpiredBatch(1L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 20)
                .isEmpty()).as("缺少密文摘要的旧投影不能被当作已结案").isTrue();
        assertThat(port.findExpiredBatch(1L, Scope.FORUM, now.minus(30, ChronoUnit.DAYS), now, 20)
                .isEmpty()).as("历史关联也要拒绝摘要缺失的投影").isTrue();
        jdbc.update("UPDATE secondhand_order_arbitration SET open_case_document_sha256=UNHEX(SHA2(arbitrations_ciphertext,256)) "
                + "WHERE tenant_id=?", 1L);
        jdbc.update("UPDATE secondhand_order SET order_state='COMPLETED' WHERE tenant_id=?", 1L);
        assertThat(port.findExpiredBatch(1L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 20)
                .messages()).extracting(ExpiredMessage::messageId).containsExactly(listingRecent);
        assertThat(port.findExpiredBatch(1L, Scope.FORUM, now.minus(30, ChronoUnit.DAYS), now, 20)
                .messages()).extracting(ExpiredMessage::messageId).containsExactly(forumOld, forumRecent);

        assertThat(port.destroyBatch(new RetentionBatch(1L,
                java.util.List.of(new ExpiredMessage(foreignMessage, otherSchool, null))), now, "foreign"))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_im_destroy_audit", Integer.class)).isZero();
        RetentionBatch oldForumBatch = port.findExpiredBatch(1L, Scope.FORUM,
                now.minus(90, ChronoUnit.DAYS), now, 20);
        assertThat(port.destroyBatch(oldForumBatch, now, "forum"))
                .isEqualTo(1);
        assertThat(port.destroyBatch(oldForumBatch, now, "retry")).isZero();
        assertThat(jdbc.queryForObject("SELECT OCTET_LENGTH(body_ciphertext) FROM direct_message WHERE id=?",
                Integer.class, toBytes(forumOld.uuid()))).isZero();
        assertThat(jdbc.queryForObject("SELECT destroyed_at IS NOT NULL FROM direct_message WHERE id=?",
                Boolean.class, toBytes(forumOld.uuid()))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_im_destroy_audit", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT media_id FROM direct_message WHERE id=?",
                byte[].class, toBytes(forumOld.uuid()))).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM im_attachment_retirement WHERE message_id=? AND media_id=?",
                Integer.class, toBytes(forumOld.uuid()), toBytes(attachmentId.uuid()))).isEqualTo(1);
        var claimed = port.claimAttachmentRetirements(now, Duration.ofMinutes(5), 10);
        assertThat(claimed).hasSize(1);
        assertThat(claimed.getFirst().mediaId()).isEqualTo(attachmentId);
        assertThat(port.completeAttachmentRetirement(forumOld, PublicId.random(), now)).isFalse();
        assertThat(port.completeAttachmentRetirement(forumOld, claimed.getFirst().token(), now)).isTrue();
        assertThat(port.claimAttachmentRetirements(now.plusSeconds(600), Duration.ofMinutes(5), 10)).isEmpty();
    }

    @Test
    void attachmentRetirementInsertFailureRollsBackMessageAndAudit() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var port = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        PublicId forum = conversation(jdbc, 91L, null);
        PublicId target = message(jdbc, 91L, forum, now.minus(100, ChronoUnit.DAYS));
        PublicId attachment = PublicId.random();
        jdbc.update("UPDATE direct_message SET media_id=? WHERE id=?",
                toBytes(attachment.uuid()), toBytes(target.uuid()));
        jdbc.update("INSERT INTO im_attachment_retirement (message_id, tenant_id, media_id, created_at) "
                        + "VALUES (?, ?, ?, ?)",
                toBytes(target.uuid()), 91L, toBytes(attachment.uuid()), Timestamp.from(now));
        RetentionBatch batch = port.findExpiredBatch(91L, Scope.FORUM,
                now.minus(90, ChronoUnit.DAYS), now, 10);
        assertThatThrownBy(() -> port.destroyBatch(batch, now, "fault-injection"))
                .hasMessageContaining("Duplicate entry");
        assertThat(jdbc.queryForObject("SELECT OCTET_LENGTH(body_ciphertext) FROM direct_message WHERE id=?",
                Integer.class, toBytes(target.uuid()))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT media_id FROM direct_message WHERE id=?",
                byte[].class, toBytes(target.uuid()))).containsExactly(toBytes(attachment.uuid()));
        assertThat(jdbc.queryForObject("SELECT destroyed_at FROM direct_message WHERE id=?",
                Timestamp.class, toBytes(target.uuid()))).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_im_destroy_audit WHERE message_id=?",
                Integer.class, toBytes(target.uuid()))).isZero();
    }

    @Test
    void arbitrationFilingWinsOrderLockBeforeStaleMessageDestruction() throws Exception {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var port = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        PublicId listingId = PublicId.random();
        PublicId conversationId = conversation(jdbc, 92L, listingId);
        PublicId messageId = message(jdbc, 92L, conversationId, now.minus(40, ChronoUnit.DAYS));
        PublicId orderId = order(jdbc, 92L, listingId, now);
        jdbc.update("UPDATE secondhand_order SET order_state='COMPLETED' WHERE id=?",
                toBytes(orderId.uuid()));
        RetentionBatch stale = port.findExpiredBatch(92L, Scope.SECONDHAND,
                now.minus(30, ChronoUnit.DAYS), now, 10);
        assertThat(stale.messages()).extracting(ExpiredMessage::messageId).containsExactly(messageId);

        var executor = Executors.newSingleThreadExecutor();
        try (Connection filing = source.getConnection()) {
            filing.setAutoCommit(false);
            try (var lock = filing.prepareStatement("SELECT id FROM secondhand_order WHERE id=? FOR UPDATE")) {
                lock.setBytes(1, toBytes(orderId.uuid()));
                lock.executeQuery().close();
            }
            var destroying = executor.submit(() -> port.destroyBatch(stale, now, "concurrent-case"));
            assertThatThrownBy(() -> destroying.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            try (var insert = filing.prepareStatement("INSERT INTO secondhand_order_arbitration "
                    + "(order_id, tenant_id, arbitrations_ciphertext, updated_at, has_open_case) "
                    + "VALUES (?, ?, ?, ?, ?)")) {
                insert.setBytes(1, toBytes(orderId.uuid()));
                insert.setLong(2, 92L);
                insert.setBytes(3, new byte[] {1});
                insert.setTimestamp(4, Timestamp.from(now));
                insert.setBoolean(5, true);
                insert.executeUpdate();
            }
            filing.commit();
            assertThat(destroying.get(5, TimeUnit.SECONDS)).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void reportEligibilityLockPreventsConcurrentRetentionDestructionUntilReportCommits() throws Exception {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var retention = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        PublicId listingId = PublicId.random();
        PublicId conversationId = conversation(jdbc, 94L, listingId);
        PublicId messageId = message(jdbc, 94L, conversationId, now.minus(40, ChronoUnit.DAYS));
        byte[] reporterBytes = jdbc.queryForObject("SELECT participant_a FROM conversation WHERE id=?",
                byte[].class, toBytes(conversationId.uuid()));
        PublicId reporter = PublicId.of(fromBytes(reporterBytes));
        RetentionBatch stale = retention.findExpiredBatch(94L, Scope.SECONDHAND,
                now.minus(30, ChronoUnit.DAYS), now, 10);
        assertThat(stale.messages()).extracting(ExpiredMessage::messageId).containsExactly(messageId);

        var executor = Executors.newSingleThreadExecutor();
        try (Connection report = source.getConnection()) {
            report.setAutoCommit(false);
            var reportAccess = new JooqDirectMessageReportAccess(DSL.using(report, SQLDialect.MYSQL));
            assertThat(reportAccess.reportableBy(94L, reporter, messageId)).isTrue();

            var destroying = executor.submit(() -> retention.destroyBatch(stale, now, "report-retention-race"));
            assertThatThrownBy(() -> destroying.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class)
                    .as("retention may not destroy evidence while report eligibility is being committed");

            report.commit();
            assertThat(destroying.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT destroyed_at IS NOT NULL FROM direct_message WHERE id=?",
                Boolean.class, toBytes(messageId.uuid()))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_im_destroy_audit WHERE message_id=?",
                Integer.class, toBytes(messageId.uuid()))).isEqualTo(1);
    }

    @Test
    void ruledCaseAndOrderSnapshotHoldProtectCurrentAndHistoricalMessages() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var port = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        PublicId listingId = PublicId.random();
        PublicId current = conversation(jdbc, 93L, listingId);
        PublicId historical = conversation(jdbc, 93L, null);
        alignParticipants(jdbc, current, historical);
        jdbc.update("INSERT INTO conversation_listing_link (tenant_id, conversation_id, listing_id, created_at) "
                        + "VALUES (?, ?, ?, ?)", 93L, toBytes(historical.uuid()), toBytes(listingId.uuid()),
                Timestamp.from(now));
        PublicId currentMessage = message(jdbc, 93L, current, now.minus(40, ChronoUnit.DAYS));
        PublicId historicalMessage = message(jdbc, 93L, historical, now.minus(100, ChronoUnit.DAYS));
        PublicId orderId = order(jdbc, 93L, listingId, now);
        jdbc.update("UPDATE secondhand_order SET order_state='COMPLETED' WHERE id=?",
                toBytes(orderId.uuid()));
        jdbc.update("INSERT INTO secondhand_order_arbitration "
                        + "(order_id, tenant_id, arbitrations_ciphertext, updated_at, has_open_case, "
                        + "has_unexecuted_case, open_case_document_sha256) "
                        + "VALUES (?, ?, ?, ?, 0, 1, UNHEX(SHA2(?,256)))",
                toBytes(orderId.uuid()), 93L, new byte[] {1}, Timestamp.from(now), new byte[] {1});
        assertThat(port.findExpiredBatch(93L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 10)
                .isEmpty()).as("已裁决未执行仍需保留商品消息").isTrue();
        assertThat(port.findExpiredBatch(93L, Scope.FORUM, now.minus(90, ChronoUnit.DAYS), now, 10)
                .isEmpty()).as("历史混合会话同样受未执行裁决保护").isTrue();

        jdbc.update("UPDATE secondhand_order_arbitration SET has_unexecuted_case=0 WHERE order_id=?",
                toBytes(orderId.uuid()));
        jdbc.update("INSERT INTO secondhand_payout_hold "
                        + "(tenant_id, order_id, seller_id, wallet_account_id, amount_minor, currency, "
                        + "hold_until, created_at, released_at) VALUES (?, ?, ?, ?, 100, 'CNY', ?, ?, ?)",
                93L, toBytes(orderId.uuid()), toBytes(PublicId.random().uuid()),
                toBytes(PublicId.random().uuid()), LocalDateTime.ofInstant(now.plusSeconds(3600), ZoneOffset.UTC),
                LocalDateTime.ofInstant(now.minus(1, ChronoUnit.DAYS), ZoneOffset.UTC),
                LocalDateTime.ofInstant(now, ZoneOffset.UTC));
        jdbc.update("INSERT INTO secondhand_payout_hold_settings "
                        + "(tenant_id, hold_days, revision, updated_at, updated_by) VALUES (?, 0, 1, ?, ?)",
                93L, Timestamp.from(now), toBytes(PublicId.random().uuid()));
        assertThat(port.findExpiredBatch(93L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 10)
                .isEmpty()).as("历史订单冻结截止未到，当前配置改为零天也不能提前销毁").isTrue();
        assertThat(port.findExpiredBatch(93L, Scope.FORUM, now.minus(90, ChronoUnit.DAYS), now, 10)
                .isEmpty()).as("历史关联会话沿用订单冻结截止").isTrue();
        RetentionBatch stale = new RetentionBatch(93L, java.util.List.of(
                new ExpiredMessage(currentMessage, current, listingId),
                new ExpiredMessage(historicalMessage, historical, null)));
        assertThat(port.destroyBatch(stale, now, "still-held")).isZero();
        assertThat(port.findExpiredBatch(93L, Scope.SECONDHAND,
                now.plusSeconds(3601).minus(30, ChronoUnit.DAYS), now.plusSeconds(3601), 10).messages())
                .extracting(ExpiredMessage::messageId).containsExactly(currentMessage);
        assertThat(port.findExpiredBatch(93L, Scope.FORUM,
                now.plusSeconds(3601).minus(90, ChronoUnit.DAYS), now.plusSeconds(3601), 10).messages())
                .extracting(ExpiredMessage::messageId).containsExactly(historicalMessage);
    }

    @Test
    void evidenceHoldProtectsCurrentOrderAndMappedHistoryWithinTheRightSchoolAndPair() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var port = new JooqImRetentionPort(dsl);
        var holds = new JooqSecondhandOrderImageRetentionRepository(dsl);
        var admin = PublicId.random();
        long school = 9811L;
        long foreignSchool = 9812L;
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        Instant cutoff = now.minus(90, ChronoUnit.DAYS);
        PublicId listing = PublicId.random();
        PublicId current = conversation(jdbc, school, listing);
        PublicId heldOrder = completedOrderWithImageSnapshot(jdbc, school, listing, now);
        PublicId unrelatedOrder = completedOrderWithImageSnapshot(jdbc, school, listing, now);
        PublicId legacy = conversation(jdbc, school, null);
        PublicId unrelatedPair = conversation(jdbc, school, listing);
        PublicId foreign = conversation(jdbc, foreignSchool, listing);
        alignParticipants(jdbc, current, legacy);
        alignParticipants(jdbc, current, foreign);
        jdbc.update("INSERT INTO conversation_listing_link (tenant_id,conversation_id,listing_id,created_at) "
                + "VALUES (?,?,?,UTC_TIMESTAMP(6))", school, toBytes(legacy.uuid()), toBytes(listing.uuid()));

        Instant sentAt = cutoff.minus(1, ChronoUnit.DAYS);
        PublicId consultation = message(jdbc, school, current, sentAt);
        PublicId heldMessage = message(jdbc, school, current, sentAt);
        PublicId otherOrderMessage = message(jdbc, school, current, sentAt);
        PublicId oldMessage = message(jdbc, school, legacy, sentAt);
        PublicId otherPairMessage = message(jdbc, school, unrelatedPair, sentAt);
        PublicId foreignMessage = message(jdbc, foreignSchool, foreign, sentAt);
        var links = new JooqConversationListingLinkPort(dsl);
        for (PublicId candidate : java.util.List.of(heldOrder, unrelatedOrder)) {
            jdbc.update("INSERT INTO secondhand_order_conversation_link (tenant_id,order_id,conversation_id,listing_id,linked_at) "
                            + "VALUES (?,?,?,?,UTC_TIMESTAMP(6))", school, toBytes(candidate.uuid()), toBytes(current.uuid()),
                    toBytes(listing.uuid()));
        }
        links.bindMessageToOrder(school, heldOrder, current, heldMessage);
        links.bindMessageToOrder(school, unrelatedOrder, current, otherOrderMessage);
        RetentionBatch stale = port.findExpiredBatch(school, Scope.SECONDHAND, cutoff, now, 20);
        RetentionBatch staleHistory = port.findExpiredBatch(school, Scope.FORUM, cutoff, now, 20);
        assertThat(stale.messages()).hasSize(4);
        assertThat(staleHistory.messages()).extracting(ExpiredMessage::messageId).containsExactly(oldMessage);

        holds.applyHold(school, heldOrder, HoldType.LEGAL, "司法保全", admin, "im-legal", "a".repeat(64), now);
        holds.applyHold(school, heldOrder, HoldType.DISPUTE, "投诉证据", admin, "im-dispute", "b".repeat(64), now);
        assertThat(port.findExpiredBatch(school, Scope.SECONDHAND, cutoff, now, 20).messages())
                .extracting(ExpiredMessage::messageId).containsExactlyInAnyOrder(otherPairMessage, otherOrderMessage);
        assertThat(port.findExpiredBatch(school, Scope.FORUM, cutoff, now, 20).isEmpty()).isTrue();
        var foreignBatch = port.findExpiredBatch(foreignSchool, Scope.SECONDHAND, cutoff, now, 20);
        assertThat(foreignBatch.messages()).extracting(ExpiredMessage::messageId).containsExactly(foreignMessage);
        assertThat(port.destroyBatch(foreignBatch, now, "foreign-independent")).isEqualTo(1);
        assertThat(port.destroyBatch(stale, now, "partially-protected")).isEqualTo(2);
        assertThat(port.destroyBatch(staleHistory, now, "history-protected")).isZero();

        holds.releaseHold(school, heldOrder, HoldType.LEGAL, "司法保全解除", admin, "im-legal-release", "c".repeat(64), now);
        assertThat(port.destroyBatch(stale, now, "one-hold-left")).isZero();
        holds.releaseHold(school, heldOrder, HoldType.DISPUTE, "投诉处理完毕", admin, "im-dispute-release", "d".repeat(64), now);
        assertThat(port.findExpiredBatch(school, Scope.SECONDHAND, cutoff, now, 20).messages())
                .extracting(ExpiredMessage::messageId).containsExactlyInAnyOrder(consultation, heldMessage);
        assertThat(port.destroyBatch(stale, now, "released-current")).isEqualTo(2);
        assertThat(port.destroyBatch(staleHistory, now, "released-history")).isEqualTo(1);
        assertThat(links.orderIdForMessage(school, heldMessage)).contains(heldOrder);
        assertThat(links.listingIdsForConversations(school, java.util.List.of(legacy))).containsEntry(legacy, java.util.List.of(listing));
    }

    @Test
    void evidenceHoldCommitWinsAgainstTheSameOrdersStaleDestructionBatch() throws Exception {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var port = new JooqImRetentionPort(dsl);
        var admin = PublicId.random();
        long school = 9813L;
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        Instant cutoff = now.minus(30, ChronoUnit.DAYS);
        PublicId listing = PublicId.random();
        PublicId conversation = conversation(jdbc, school, listing);
        PublicId message = message(jdbc, school, conversation, cutoff.minus(1, ChronoUnit.DAYS));
        PublicId media = PublicId.random();
        jdbc.update("UPDATE direct_message SET media_id=? WHERE id=?", toBytes(media.uuid()), toBytes(message.uuid()));
        PublicId order = completedOrderWithImageSnapshot(jdbc, school, listing, now);
        RetentionBatch stale = port.findExpiredBatch(school, Scope.SECONDHAND, cutoff, now, 20);
        assertThat(stale.messages()).extracting(ExpiredMessage::messageId).containsExactly(message);

        var executor = Executors.newSingleThreadExecutor();
        try (Connection connection = source.getConnection()) {
            connection.setAutoCommit(false);
            var txHolds = new JooqSecondhandOrderImageRetentionRepository(DSL.using(connection, SQLDialect.MYSQL));
            assertThat(txHolds.applyHold(school, order, HoldType.DISPUTE, "并发保全", admin, "im-race", "e".repeat(64), now)
                    .changed()).isTrue();
            var destruction = executor.submit(() -> port.destroyBatch(stale, now, "im-hold-race"));
            assertThatThrownBy(() -> destruction.get(250, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            connection.commit();
            assertThat(destruction.get(5, TimeUnit.SECONDS)).isZero();
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT destroyed_at IS NULL AND OCTET_LENGTH(body_ciphertext)>0 AND media_id=? "
                        + "FROM direct_message WHERE id=?", Boolean.class, toBytes(media.uuid()), toBytes(message.uuid())))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM im_attachment_retirement WHERE message_id=?",
                Integer.class, toBytes(message.uuid()))).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_im_destroy_audit WHERE message_id=?",
                Integer.class, toBytes(message.uuid()))).isZero();
    }

    @Test
    void payoutHoldWriterLocksOrderBeforeMessageDestruction() throws Exception {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var port = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        PublicId listingId = PublicId.random();
        PublicId conversationId = conversation(jdbc, 94L, listingId);
        PublicId messageId = message(jdbc, 94L, conversationId, now.minus(40, ChronoUnit.DAYS));
        PublicId orderId = order(jdbc, 94L, listingId, now);
        jdbc.update("UPDATE secondhand_order SET order_state='COMPLETED' WHERE id=?",
                toBytes(orderId.uuid()));
        RetentionBatch stale = port.findExpiredBatch(94L, Scope.SECONDHAND,
                now.minus(30, ChronoUnit.DAYS), now, 10);
        assertThat(stale.messages()).extracting(ExpiredMessage::messageId).containsExactly(messageId);

        var executor = Executors.newSingleThreadExecutor();
        try (Connection holding = source.getConnection()) {
            holding.setAutoCommit(false);
            new JooqSecondhandPayoutHoldRepository(DSL.using(holding, SQLDialect.MYSQL))
                    .record(new HoldRecord(94L, orderId, PublicId.random(), PublicId.random(),
                            Money.ofCnyMinor(100), now.plusSeconds(3600), now));
            var competingOrderLock = executor.submit(() -> {
                try (Connection competing = source.getConnection();
                     var lock = competing.prepareStatement("SELECT id FROM secondhand_order WHERE id=? FOR UPDATE")) {
                    lock.setBytes(1, toBytes(orderId.uuid()));
                    lock.executeQuery().close();
                    return true;
                }
            });
            assertThatThrownBy(() -> competingOrderLock.get(200, TimeUnit.MILLISECONDS))
                    .as("冻结写入必须与 IM 销毁争用同一订单锁")
                    .isInstanceOf(TimeoutException.class);
            holding.commit();
            assertThat(competingOrderLock.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(port.destroyBatch(stale, now, "hold-won")).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void activeOrderAndPendingRefundKeepCurrentAndHistoricalEvidence() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var port = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        PublicId listingId = PublicId.random();
        PublicId current = conversation(jdbc, 95L, listingId);
        PublicId historical = conversation(jdbc, 95L, null);
        alignParticipants(jdbc, current, historical);
        jdbc.update("INSERT INTO conversation_listing_link (tenant_id, conversation_id, listing_id, created_at) "
                        + "VALUES (?, ?, ?, ?)", 95L, toBytes(historical.uuid()), toBytes(listingId.uuid()),
                Timestamp.from(now));
        PublicId currentMessage = message(jdbc, 95L, current, now.minus(40, ChronoUnit.DAYS));
        PublicId historicalMessage = message(jdbc, 95L, historical, now.minus(100, ChronoUnit.DAYS));
        RetentionBatch beforeOrder = port.findExpiredBatch(95L, Scope.SECONDHAND,
                now.minus(30, ChronoUnit.DAYS), now, 10);
        assertThat(beforeOrder.messages()).extracting(ExpiredMessage::messageId).containsExactly(currentMessage);

        PublicId orderId = order(jdbc, 95L, listingId, now);
        PublicId otherConversation = conversation(jdbc, 95L, listingId);
        PublicId otherMessage = message(jdbc, 95L, otherConversation, now.minus(40, ChronoUnit.DAYS));
        assertThat(port.findExpiredBatch(95L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 10)
                .messages()).extracting(ExpiredMessage::messageId)
                .as("订单只保护买卖双方，其他咨询者的消息仍可按期销毁")
                .containsExactly(otherMessage);
        assertThat(port.findExpiredBatch(95L, Scope.FORUM, now.minus(90, ChronoUnit.DAYS), now, 10)
                .isEmpty()).as("历史关联会话沿用同一在途订单保护").isTrue();
        assertThat(port.destroyBatch(beforeOrder, now, "ordered-after-scan")).isZero();

        jdbc.update("UPDATE secondhand_order SET order_state='COMPLETED', payment_state='REFUND_REQUESTED' "
                + "WHERE id=?", toBytes(orderId.uuid()));
        assertThat(port.findExpiredBatch(95L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 10)
                .messages()).extracting(ExpiredMessage::messageId)
                .as("完成后退款命令待回执仍只保护相关会话")
                .containsExactly(otherMessage);
        jdbc.update("UPDATE secondhand_order SET order_state='CANCELLED' WHERE id=?", toBytes(orderId.uuid()));
        assertThat(port.findExpiredBatch(95L, Scope.FORUM, now.minus(90, ChronoUnit.DAYS), now, 10)
                .isEmpty()).as("取消后退款在途仍保留历史证据").isTrue();

        jdbc.update("UPDATE secondhand_order SET payment_state='REFUNDED_FULL' WHERE id=?",
                toBytes(orderId.uuid()));
        assertThat(port.findExpiredBatch(95L, Scope.SECONDHAND, now.minus(30, ChronoUnit.DAYS), now, 10)
                .messages()).extracting(ExpiredMessage::messageId)
                .containsExactlyInAnyOrder(currentMessage, otherMessage);
        assertThat(port.findExpiredBatch(95L, Scope.FORUM, now.minus(90, ChronoUnit.DAYS), now, 10)
                .messages()).extracting(ExpiredMessage::messageId).containsExactly(historicalMessage);
    }

    @Test
    void failedAttachmentRetirementsDoNotStarveNewerTasks() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var port = new JooqImRetentionPort(DSL.using(source, SQLDialect.MYSQL));
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        for (int i = 0; i < 101; i++) {
            jdbc.update("INSERT INTO im_attachment_retirement "
                            + "(message_id, tenant_id, media_id, created_at) VALUES (?, ?, ?, ?)",
                    toBytes(PublicId.random().uuid()), 96L, toBytes(PublicId.random().uuid()),
                    LocalDateTime.ofInstant(now.minusSeconds(101 - i), ZoneOffset.UTC));
        }
        var first = port.claimAttachmentRetirements(now, Duration.ofMinutes(5), 100);
        assertThat(first).hasSize(100);
        assertThat(port.completeAttachmentRetirement(first.getFirst().messageId(),
                first.getFirst().token(), now.plus(Duration.ofMinutes(5)))).isFalse();
        for (var task : first) {
            assertThat(task.attempts()).isEqualTo(1);
            assertThat(port.deferAttachmentRetirement(task.messageId(), task.token(), now,
                    Duration.ofMinutes(5))).isTrue();
        }
        var next = port.claimAttachmentRetirements(now, Duration.ofMinutes(5), 100);
        assertThat(next).hasSize(1);
        assertThat(port.deferAttachmentRetirement(first.getFirst().messageId(),
                first.getFirst().token(), now, Duration.ofMinutes(5))).isFalse();
        assertThat(port.claimAttachmentRetirements(now.plus(Duration.ofMinutes(5)),
                Duration.ofMinutes(5), 100)).hasSize(100);
    }

    @Test
    void orderCreatedUnderListingLockPreventsConcurrentMessageDestruction() throws Exception {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var retention = new JooqImRetentionPort(dsl);
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        long tenantId = 98L;
        PublicId listingId = PublicId.random();
        PublicId sellerId = PublicId.random();
        var listingRepository = new JooqSecondhandListingRepository(dsl,
                new AesGcmCipher("0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(listingRepository.insert(new SecondhandListing(listingId, tenantId, sellerId,
                "锁协议测试商品", "描述", ConditionLevel.LIKE_NEW, Money.ofCnyMinor(100L), "教材", java.util.List.of(),
                ContactPolicy.DM_ONLY, false, State.ON_SALE, 0L, now, now, 1L, null, null, null))).isTrue();
        PublicId conversationId = conversation(jdbc, tenantId, listingId);
        PublicId messageId = message(jdbc, tenantId, conversationId, now.minus(100, ChronoUnit.DAYS));
        var batch = retention.findExpiredBatch(tenantId, Scope.SECONDHAND,
                now.minus(30, ChronoUnit.DAYS), now, 10);
        assertThat(batch.messages()).extracting(ExpiredMessage::messageId).containsExactly(messageId);

        try (var executor = Executors.newSingleThreadExecutor();
             Connection orderConnection = source.getConnection()) {
            orderConnection.setAutoCommit(false);
            try (PreparedStatement lock = orderConnection.prepareStatement(
                    "SELECT id FROM secondhand_listing WHERE id=? AND tenant_id=? AND deleted_at IS NULL FOR UPDATE")) {
                lock.setBytes(1, toBytes(listingId.uuid()));
                lock.setLong(2, tenantId);
                try (var rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
            }

            Future<Integer> destruction = executor.submit(() -> retention.destroyBatch(batch, now, "listing-lock-race"));
            assertThatThrownBy(() -> destruction.get(250, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            insertOrder(orderConnection, jdbc, tenantId, listingId, now);
            orderConnection.commit();

            assertThat(destruction.get(10, TimeUnit.SECONDS)).isZero();
            assertThat(jdbc.queryForObject("SELECT destroyed_at IS NULL FROM direct_message WHERE id=?",
                    Boolean.class, toBytes(messageId.uuid()))).isTrue();
        }
    }

    @Test
    void orderConversationLinksCoverOrderBeforeAndAfterConversationCreation() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var links = new JooqConversationListingLinkPort(dsl);
        Instant now = Instant.parse("2026-11-30T00:00:00Z");

        long tenantId = 97L;
        PublicId listingId = PublicId.random();
        PublicId sellerId = PublicId.random();
        var listingRepository = new JooqSecondhandListingRepository(dsl,
                new AesGcmCipher("0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(listingRepository.insert(new SecondhandListing(listingId, tenantId, sellerId,
                "会话订单关联商品", "描述", ConditionLevel.LIKE_NEW, Money.ofCnyMinor(100L), "教材", java.util.List.of(),
                ContactPolicy.DM_ONLY, false, State.ON_SALE, 0L, now, now, 1L, null, null, null))).isTrue();

        PublicId beforeConversationOrder = PublicId.random();
        jdbc.update("INSERT INTO secondhand_order (id, order_no, item_title, tenant_id, listing_id, buyer_id, "
                        + "seller_id, amount_minor, currency, order_state, payment_state, shipping_state, "
                        + "escrow_state, settlement_state, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 100, 'CNY', 'COMPLETED', 'PAID', 'DELIVERED', "
                        + "'RELEASED', 'SETTLED', ?, ?)", toBytes(beforeConversationOrder.uuid()),
                beforeConversationOrder.value(), "会话订单关联商品", tenantId, toBytes(listingId.uuid()),
                toBytes(PublicId.random().uuid()), toBytes(sellerId.uuid()), Timestamp.from(now), Timestamp.from(now));
        PublicId buyerId = PublicId.of(fromBytes(jdbc.queryForObject(
                "SELECT buyer_id FROM secondhand_order WHERE id=?", byte[].class,
                toBytes(beforeConversationOrder.uuid()))));
        PublicId conversationId = PublicId.random();
        jdbc.update("INSERT INTO conversation (id, tenant_id, participant_a, participant_b, created_at, "
                        + "version, listing_id) VALUES (?, ?, ?, ?, ?, 1, ?)", toBytes(conversationId.uuid()), tenantId,
                toBytes(buyerId.uuid()), toBytes(sellerId.uuid()), Timestamp.from(now), toBytes(listingId.uuid()));
        assertThat(links.bind(tenantId, conversationId, listingId)).isTrue();
        assertThat(links.conversationForOrder(tenantId, beforeConversationOrder)).contains(conversationId);
        assertThat(links.hasMultipleOrdersForConversation(tenantId, conversationId)).isFalse();

        PublicId afterConversationOrder = PublicId.random();
        jdbc.update("INSERT INTO secondhand_order (id, order_no, item_title, tenant_id, listing_id, buyer_id, "
                        + "seller_id, amount_minor, currency, order_state, payment_state, shipping_state, "
                        + "escrow_state, settlement_state, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 100, 'CNY', 'COMPLETED', 'PAID', 'DELIVERED', "
                        + "'RELEASED', 'SETTLED', ?, ?)", toBytes(afterConversationOrder.uuid()),
                afterConversationOrder.value(), "会话订单关联商品", tenantId, toBytes(listingId.uuid()),
                toBytes(buyerId.uuid()), toBytes(sellerId.uuid()), Timestamp.from(now), Timestamp.from(now));
        links.bindOrderToExistingConversation(tenantId, afterConversationOrder);
        assertThat(links.conversationForOrder(tenantId, afterConversationOrder)).contains(conversationId);
        assertThat(links.hasMultipleOrdersForConversation(tenantId, conversationId)).isTrue();
        assertThat(links.hasMultipleOrdersForConversation(tenantId + 1, conversationId)).isFalse();
        assertThat(links.conversationForOrder(tenantId + 1, afterConversationOrder)).isEmpty();
    }

    @Test
    void orderEvidenceReturnsOnlyExplicitlyAttributedMessagesAndRejectsForeignOrderCursor() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var links = new JooqConversationListingLinkPort(dsl);
        var cipher = new AesGcmCipher("0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var messages = new JooqDirectMessageRepository(dsl, cipher);
        var adminRead = new JooqDirectMessageAdminReadPort(dsl, cipher);
        Instant now = Instant.parse("2026-11-30T00:00:00Z");

        long tenantId = 98L;
        PublicId listingId = PublicId.random();
        PublicId sellerId = PublicId.random();
        PublicId buyerId = PublicId.random();
        var listingRepository = new JooqSecondhandListingRepository(dsl, cipher);
        assertThat(listingRepository.insert(new SecondhandListing(listingId, tenantId, sellerId,
                "订单消息归属商品", "描述", ConditionLevel.LIKE_NEW, Money.ofCnyMinor(100L), "教材", java.util.List.of(),
                ContactPolicy.DM_ONLY, false, State.ON_SALE, 0L, now, now, 1L, null, null, null))).isTrue();
        PublicId conversationId = PublicId.random();
        jdbc.update("INSERT INTO conversation (id, tenant_id, participant_a, participant_b, created_at, version, listing_id) "
                        + "VALUES (?, ?, ?, ?, ?, 1, ?)", toBytes(conversationId.uuid()), tenantId,
                toBytes(buyerId.uuid()), toBytes(sellerId.uuid()), Timestamp.from(now), toBytes(listingId.uuid()));
        assertThat(links.bind(tenantId, conversationId, listingId)).isTrue();

        PublicId order1 = order(jdbc, tenantId, listingId, now.plusSeconds(1));
        PublicId order2 = order(jdbc, tenantId, listingId, now.plusSeconds(2));
        links.bindOrderToExistingConversation(tenantId, order1);
        links.bindOrderToExistingConversation(tenantId, order2);
        PublicId message1 = PublicId.random();
        PublicId message2 = PublicId.random();
        PublicId unassigned = PublicId.random();
        assertThat(messages.insertIfNew(DirectMessage.send(message1, conversationId, buyerId, sellerId, tenantId,
                null, null, null, "本单一号消息", "order-one-message", now.plusSeconds(10)))).isPresent();
        assertThat(messages.insertIfNew(DirectMessage.send(message2, conversationId, buyerId, sellerId, tenantId,
                null, null, null, "本单二号消息", "order-two-message", now.plusSeconds(20)))).isPresent();
        assertThat(messages.insertIfNew(DirectMessage.send(unassigned, conversationId, buyerId, sellerId, tenantId,
                null, null, null, "旧的商品咨询消息", "unassigned-message", now.plusSeconds(30)))).isPresent();
        links.bindMessageToOrder(tenantId, order1, conversationId, message1);
        links.bindMessageToOrder(tenantId, order2, conversationId, message2);
        assertThatThrownBy(() -> links.bindMessageToOrder(tenantId, order2, conversationId, message1))
                .hasMessageContaining("消息已归属另一笔订单");
        assertThat(links.orderIdForMessage(tenantId, message1)).contains(order1);

        var firstOrderPage = adminRead.pageOfOrder(tenantId, order1, conversationId, null, 200);
        var secondOrderPage = adminRead.pageOfOrder(tenantId, order2, conversationId, null, 200);
        assertThat(firstOrderPage.items()).extracting(JooqDirectMessageAdminReadPort.Message::id)
                .containsExactly(message1);
        assertThat(secondOrderPage.items()).extracting(JooqDirectMessageAdminReadPort.Message::id)
                .containsExactly(message2);
        assertThat(firstOrderPage.items()).extracting(JooqDirectMessageAdminReadPort.Message::body)
                .containsExactly("本单一号消息");
        assertThatThrownBy(() -> adminRead.pageOfOrder(tenantId, order1, conversationId, message2, 200))
                .hasMessageContaining("订单沟通消息游标无效");
        assertThat(links.orderIdForMessage(tenantId, unassigned)).isEmpty();
        assertThat(adminRead.pageOfOrder(tenantId + 1, order1, conversationId, null, 200).items()).isEmpty();
    }

    private static PublicId conversation(JdbcTemplate jdbc, long tenantId, PublicId listingId) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO conversation (id, tenant_id, participant_a, participant_b, created_at, "
                        + "version, listing_id) VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6), 1, ?)",
                toBytes(id.uuid()), tenantId, toBytes(PublicId.random().uuid()),
                toBytes(PublicId.random().uuid()), listingId == null ? null : toBytes(listingId.uuid()));
        return id;
    }

    private static void alignParticipants(JdbcTemplate jdbc, PublicId source, PublicId target) {
        var pair = jdbc.queryForMap("SELECT participant_a, participant_b FROM conversation WHERE id=?",
                toBytes(source.uuid()));
        jdbc.update("UPDATE conversation SET participant_a=?, participant_b=? WHERE id=?",
                pair.get("participant_a"), pair.get("participant_b"), toBytes(target.uuid()));
    }

    private static void insertOrder(Connection connection, JdbcTemplate jdbc, long tenantId,
                                    PublicId listingId, Instant now) throws Exception {
        var pair = jdbc.queryForMap("SELECT participant_a, participant_b FROM conversation "
                + "WHERE tenant_id=? AND listing_id=? LIMIT 1", tenantId, toBytes(listingId.uuid()));
        PublicId orderId = PublicId.random();
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO secondhand_order "
                + "(id, order_no, item_title, tenant_id, listing_id, buyer_id, seller_id, amount_minor, currency, "
                + "order_state, payment_state, shipping_state, escrow_state, settlement_state, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            insert.setBytes(1, toBytes(orderId.uuid()));
            insert.setString(2, orderId.value());
            insert.setString(3, "锁竞争订单");
            insert.setLong(4, tenantId);
            insert.setBytes(5, toBytes(listingId.uuid()));
            insert.setBytes(6, (byte[]) pair.get("participant_a"));
            insert.setBytes(7, (byte[]) pair.get("participant_b"));
            insert.setLong(8, 100L);
            insert.setString(9, "CNY");
            insert.setString(10, "PAID");
            insert.setString(11, "PAID");
            insert.setString(12, "NOT_SHIPPED");
            insert.setString(13, "HELD");
            insert.setString(14, "NOT_SETTLED");
            insert.setTimestamp(15, Timestamp.from(now));
            insert.setTimestamp(16, Timestamp.from(now));
            insert.executeUpdate();
        }
    }

    private static void orderWithOpenCase(JdbcTemplate jdbc, long tenantId, PublicId listingId, Instant now) {
        PublicId orderId = order(jdbc, tenantId, listingId, now);
        jdbc.update("INSERT INTO secondhand_order_arbitration "
                        + "(order_id, tenant_id, arbitrations_ciphertext, updated_at, has_open_case) "
                        + "VALUES (?, ?, ?, ?, ?)",
                toBytes(orderId.uuid()), tenantId, new byte[] {1}, Timestamp.from(now), true);
    }

    private static PublicId order(JdbcTemplate jdbc, long tenantId, PublicId listingId, Instant now) {
        PublicId orderId = PublicId.random();
        var pair = jdbc.queryForMap("SELECT participant_a, participant_b FROM conversation "
                + "WHERE tenant_id=? AND listing_id=? LIMIT 1", tenantId, toBytes(listingId.uuid()));
        jdbc.update("INSERT INTO secondhand_order (id, order_no, item_title, tenant_id, listing_id, buyer_id, "
                        + "seller_id, amount_minor, currency, order_state, payment_state, shipping_state, "
                        + "escrow_state, settlement_state, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                toBytes(orderId.uuid()), orderId.value(), "test listing", tenantId, toBytes(listingId.uuid()),
                pair.get("participant_a"), pair.get("participant_b"), 100L, "CNY", "PAID",
                "PAID", "NOT_SHIPPED", "HELD", "NOT_SETTLED", Timestamp.from(now), Timestamp.from(now));
        return orderId;
    }

    private static PublicId completedOrderWithImageSnapshot(JdbcTemplate jdbc, long tenantId, PublicId listingId, Instant now) {
        PublicId order = order(jdbc, tenantId, listingId, now);
        jdbc.update("UPDATE secondhand_order SET order_state='COMPLETED' WHERE id=?", toBytes(order.uuid()));
        jdbc.update("INSERT INTO secondhand_order_listing_snapshot "
                        + "(tenant_id,order_id,listing_version,description_ciphertext,condition_level,category,image_count) "
                        + "VALUES (?,?,1,?,'GOOD','BOOKS',0)", tenantId, toBytes(order.uuid()), new byte[] {1});
        return order;
    }

    private static PublicId message(JdbcTemplate jdbc, long tenantId, PublicId conversationId, Instant createdAt) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO direct_message (id, tenant_id, conversation_id, sender_id, body_ciphertext, "
                        + "client_message_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                toBytes(id.uuid()), tenantId, toBytes(conversationId.uuid()),
                toBytes(PublicId.random().uuid()), new byte[] {1}, id.value(), Timestamp.from(createdAt));
        return id;
    }
}
