package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class V2SecondhandFeedbackNoticeIT extends V2EndToEndFixture {
    private static final String ADMIN_FEEDBACK = "/api/v2/admin/feedback";
    private static final String INBOX = "/api/v2/notifications/platform?category=SYSTEM";
    private static final String ROUTE = "/v2/pages/feedback/index?__lc=native";
    private static final String NOTICE_KIND = "SECONDHAND_FEEDBACK_UPDATE";

    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql().withCommand(
            "--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--log-bin-trust-function-creators=1");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Test
    void persistsReplyAndClosureForSubmitterAndRollsBackIfInboxWriteFails() throws Exception {
        seedSchool(SCHOOL_A, "客服通知学校");
        seedSchool(SCHOOL_B, "客服通知外校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session foreignAdmin = registerAndLoginAdmin(SCHOOL_B);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "客服通知集成测试", codes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session submitter = registerAndLogin(SCHOOL_A);
        submitAndApproveVerification(seller, admin, codes);
        var listing = seller.post("/api/v2/secondhand/listings", body().put("title", "工单通知商品")
                .put("description", "仅在集成测试中使用").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 1300).put("currency", "CNY"));
        assertThat(listing.status()).as("%s", listing.body()).isEqualTo(201);

        var linkedRequest = body().put("category", "OTHER").put("body", "私密工单正文");
        linkedRequest.putObject("source").put("type", "SECONDHAND_LISTING")
                .put("id", listing.body().required("id").asText());
        var created = submitter.post("/api/v2/feedback/secondhand", linkedRequest);
        assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
        String ticketId = created.body().required("id").asText();
        var reply = command(ticketId, "IN_PROGRESS", "私密客服回复");
        assertThat(foreignAdmin.get(ADMIN_FEEDBACK + "/" + ticketId).status()).isEqualTo(404);
        assertThat(foreignAdmin.post(ADMIN_FEEDBACK, reply).status()).isEqualTo(404);
        assertThat(seller.post(ADMIN_FEEDBACK, reply).status()).isEqualTo(403);
        assertThat(admin.postWith(ADMIN_FEEDBACK, "feedback-notice-reply", reply).status()).isEqualTo(200);
        assertThat(notices(submitter, ticketId)).hasSize(1);
        assertThat(notices(seller, ticketId)).isEmpty();
        assertThat(notices(foreignAdmin, ticketId)).isEmpty();
        assertThat(admin.postWith(ADMIN_FEEDBACK, "feedback-notice-reply", reply).status()).isEqualTo(409);
        assertThat(notices(submitter, ticketId)).hasSize(1);

        var close = command(ticketId, "RESOLVED", "私密结案结论");
        jdbc.execute("""
                CREATE TRIGGER fail_feedback_notice BEFORE INSERT ON notification FOR EACH ROW
                BEGIN
                    IF NEW.kind = 'SECONDHAND_FEEDBACK_UPDATE' THEN
                        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Test notification insert failure';
                    END IF;
                END
                """);
        try {
            assertThat(admin.postWith(ADMIN_FEEDBACK, "feedback-notice-close", close).status())
                    .isBetween(500, 599);
            assertThat(admin.get(ADMIN_FEEDBACK + "/" + ticketId).body().path("state").asText())
                    .isEqualTo("HANDLING");
            assertThat(notices(submitter, ticketId)).hasSize(1);
        } finally {
            jdbc.execute("DROP TRIGGER fail_feedback_notice");
        }

        assertThat(admin.postWith(ADMIN_FEEDBACK, "feedback-notice-close", close).status()).isEqualTo(200);
        assertThat(admin.postWith(ADMIN_FEEDBACK, "feedback-notice-close", close).status()).isEqualTo(409);
        assertThat(notices(submitter, ticketId)).hasSize(2).allSatisfy(notice -> {
            assertThat(notice.path("route").asText()).isEqualTo(ROUTE);
            assertThat(notice.toString()).doesNotContain("私密工单正文", "私密客服回复", "私密结案结论");
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE kind = ? AND target_id = UUID_TO_BIN(?)",
                Integer.class, NOTICE_KIND, ticketId)).isEqualTo(2);

        var ordinary = submitter.post("/api/v2/feedback", body().put("category", "OTHER").put("body", "普通反馈"));
        assertThat(ordinary.status()).isEqualTo(201);
        String ordinaryId = ordinary.body().required("id").asText();
        assertThat(admin.post(ADMIN_FEEDBACK, command(ordinaryId, "RESOLVED", "完成处理")).status()).isEqualTo(200);
        assertThat(notices(submitter, ordinaryId)).isEmpty();

        Session otherAdmin = registerAndLoginAdmin(SCHOOL_A);
        var legacy = submitter.post("/api/v2/feedback/secondhand", linkedRequest);
        assertThat(legacy.status()).isEqualTo(201);
        String legacyId = legacy.body().required("id").asText();
        assertThat(jdbc.update("UPDATE feedback_ticket SET state = 'HANDLING', handler_id = UUID_TO_BIN(?), "
                        + "response_deadline = NULL, resolution_deadline = NULL WHERE tenant_id = ? AND id = UUID_TO_BIN(?)",
                admin.accountId, SCHOOL_A, legacyId)).isEqualTo(1);
        String legacyHandling = ADMIN_FEEDBACK + "/" + legacyId + "/handling";
        var legacyHandlingView = admin.get(legacyHandling);
        assertThat(legacyHandlingView.status()).isEqualTo(200);
        assertThat(legacyHandlingView.body().required("overdue").asBoolean()).isFalse();
        var firstReply = command(legacyId, "IN_PROGRESS", "历史工单首次回复");
        assertThat(otherAdmin.post(ADMIN_FEEDBACK, firstReply).status()).isEqualTo(409);
        assertThat(otherAdmin.post(legacyHandling, body().put("action", "TAKE_OVER").put("expectedVersion", 1)
                .put("reason", "接管历史客服工单")).status()).isEqualTo(200);
        var legacyReply = otherAdmin.post(ADMIN_FEEDBACK, firstReply);
        var legacyClose = otherAdmin.post(ADMIN_FEEDBACK, command(legacyId, "RESOLVED", "历史工单已结案"));
        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(legacyReply.status()).as("first reply to a handling ticket").isEqualTo(200);
            soft.assertThat(legacyReply.body().path("state").asText()).isEqualTo("HANDLING");
            soft.assertThat(legacyReply.body().path("repliedAt").isTextual()).isTrue();
            soft.assertThat(legacyClose.status()).isEqualTo(200);
            soft.assertThat(notices(submitter, legacyId)).as("legacy linked ticket inbox").hasSize(2);
        });

        var assignable = submitter.post("/api/v2/feedback/secondhand", linkedRequest);
        assertThat(assignable.status()).isEqualTo(201);
        String assignableId = assignable.body().required("id").asText();
        String handling = ADMIN_FEEDBACK + "/" + assignableId + "/handling";
        assertThat(admin.get(handling).status()).isEqualTo(200);
        var candidates = admin.get(ADMIN_FEEDBACK + "/assignees");
        assertThat(candidates.status()).isEqualTo(200);
        assertThat(candidates.body().path("items").valueStream().map(item -> item.path("id").asText()))
                .contains(admin.accountId).doesNotContain(foreignAdmin.accountId, seller.accountId);
        var assign = body().put("action", "ASSIGN").put("assigneeId", admin.accountId)
                .put("expectedVersion", 1).put("reason", "安排同校客服处理");
        assertThat(foreignAdmin.post(handling, assign).status()).isEqualTo(404);
        assertThat(seller.post(handling, assign).status()).isEqualTo(403);
        assertThat(admin.post(handling, assign.deepCopy().put("assigneeId", foreignAdmin.accountId)).status())
                .isEqualTo(400);
        assertThat(admin.post(ADMIN_FEEDBACK + "/" + ordinaryId + "/handling", assign).status()).isEqualTo(404);
        assertThat(admin.post(handling, assign.deepCopy().put("action", "ESCALATE")).status()).isEqualTo(409);
        var assigned = admin.post(handling, assign);
        assertThat(assigned.status()).as("%s", assigned.body()).isEqualTo(200);
        assertThat(assigned.body().path("assigneeId").asText()).isEqualTo(admin.accountId);
        assertThat(admin.post(handling, assign).status()).isEqualTo(409);

        assertThat(otherAdmin.post(ADMIN_FEEDBACK, command(assignableId, "RESOLVED", "处理结束")).status())
                .isEqualTo(409);
        var takeOver = otherAdmin.post(handling, body().put("action", "TAKE_OVER").put("expectedVersion", 2)
                .put("reason", "接管当前工单"));
        assertThat(takeOver.status()).as("%s", takeOver.body()).isEqualTo(200);
        assertThat(takeOver.body().path("assigneeId").asText()).isEqualTo(otherAdmin.accountId);
        assertThat(jdbc.update("UPDATE feedback_ticket SET response_deadline = UTC_TIMESTAMP(6) - INTERVAL 1 MINUTE "
                + "WHERE tenant_id = ? AND id = UUID_TO_BIN(?)", SCHOOL_A, assignableId)).isEqualTo(1);
        var escalated = otherAdmin.post(handling, assign.deepCopy().put("action", "ESCALATE").put("expectedVersion", 3));
        assertThat(escalated.status()).as("%s", escalated.body()).isEqualTo(200);
        assertThat(escalated.body().path("assigneeId").asText()).isEqualTo(admin.accountId);
        assertThat(admin.post(ADMIN_FEEDBACK, command(assignableId, "RESOLVED", "处理结束")).status()).isEqualTo(200);
        assertThat(admin.post(handling, assign.deepCopy().put("expectedVersion", 5)).status()).isEqualTo(409);
        assertThat(jdbc.queryForList("""
                SELECT action FROM operation_audit WHERE tenant_id = ? AND target_id = ?
                AND action IN ('FEEDBACK_ASSIGN', 'FEEDBACK_TAKE_OVER', 'FEEDBACK_ESCALATE')
                """, String.class, SCHOOL_A, assignableId)).containsExactlyInAnyOrder(
                "FEEDBACK_ASSIGN", "FEEDBACK_TAKE_OVER", "FEEDBACK_ESCALATE");

        var concurrent = submitter.post("/api/v2/feedback/secondhand", linkedRequest);
        assertThat(concurrent.status()).isEqualTo(201);
        String concurrentId = concurrent.body().required("id").asText();
        String concurrentHandling = ADMIN_FEEDBACK + "/" + concurrentId + "/handling";
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return admin.post(concurrentHandling, assign).status();
            });
            var second = executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return otherAdmin.post(concurrentHandling, assign.deepCopy().put("assigneeId", otherAdmin.accountId)).status();
            });
            start.countDown();
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(admin.get(concurrentHandling).body().path("version").asLong()).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM operation_audit WHERE tenant_id = ? AND target_id = ?
                AND action = 'FEEDBACK_ASSIGN'
                """, Integer.class, SCHOOL_A, concurrentId)).isEqualTo(1);
    }

    @Test
    void replaysOriginalAssignmentReceiptAndRejectsChangedRequests() {
        seedSchool(SCHOOL_C, "客服幂等测试学校");
        Session admin = registerAndLoginAdmin(SCHOOL_C);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_C, "OFF", "客服幂等集成测试", codes);
        Session seller = registerAndLogin(SCHOOL_C);
        submitAndApproveVerification(seller, admin, codes);
        var listing = seller.post("/api/v2/secondhand/listings", body().put("title", "工单幂等测试商品")
                .put("description", "仅在集成测试中使用").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 1300).put("currency", "CNY"));
        assertThat(listing.status()).as("%s", listing.body()).isEqualTo(201);
        var linked = body().put("category", "OTHER").put("body", "咨询本校二手商品");
        linked.putObject("source").put("type", "SECONDHAND_LISTING").put("id", listing.body().required("id").asText());
        var ticket = seller.post("/api/v2/feedback/secondhand", linked);
        assertThat(ticket.status()).as("%s", ticket.body()).isEqualTo(201);
        String id = ticket.body().required("id").asText();
        String handling = ADMIN_FEEDBACK + "/" + id + "/handling";
        var assign = body().put("action", "ASSIGN").put("assigneeId", admin.accountId)
                .put("expectedVersion", 1).put("reason", "安排同校客服处理");
        String key = "feedback-assign-once";
        var assigned = admin.postWith(handling, key, assign);
        assertThat(assigned.status()).as("%s", assigned.body()).isEqualTo(200);
        var replay = admin.postWith(handling, key, assign);
        assertThat(replay.status()).as("%s", replay.body()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(assigned.body());
        var reused = admin.postWith(handling, key, assign.deepCopy().put("reason", "新的分派理由"));
        assertThat(reused.status()).isEqualTo(409);
        assertThat(reused.body().path("code").asText()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        var stale = admin.post(handling, assign);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.body().path("code").asText()).isEqualTo("CONFLICT");

        assertThat(admin.post(ADMIN_FEEDBACK, command(id, "RESOLVED", "处理结束")).status()).isEqualTo(200);
        var replayAfterClosure = admin.postWith(handling, key, assign);
        assertThat(replayAfterClosure.status()).isEqualTo(200);
        assertThat(replayAfterClosure.body()).isEqualTo(assigned.body());
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM operation_audit WHERE tenant_id = ? AND target_id = ?
                AND action = 'FEEDBACK_ASSIGN'
                """, Integer.class, SCHOOL_C, id)).isEqualTo(1);
    }

    private ObjectNode command(String ticketId, String state, String reply) {
        return body().put("feedbackId", ticketId).put("state", state).put("reply", reply);
    }

    private List<JsonNode> notices(Session reader, String ticketId) {
        var result = reader.get(INBOX);
        assertThat(result.status()).as("%s", result.body()).isEqualTo(200);
        return result.body().path("items").valueStream().filter(item -> ticketId.equals(item.path("targetId").asText())).toList();
    }
}
