package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;

/** Docker-backed HTTP proof for converting one own-school DM report into one audited support case. */
class V2DirectMessageReportSupportTicketIT extends V2EndToEndFixture {
    private static final String SUPPORT = "/api/v2/reports/";
    private static final String FEEDBACK = "/api/v2/feedback";

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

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
    @DisplayName("本人私信举报仅建一张工单并只向授权客服暴露单条消息")
    void ownDirectMessageReportCreatesOneTicketWithCaseBoundAuditedEvidence() throws Exception {
        seedSchool(SCHOOL_A, "私信举报工单学校");
        seedSchool(SCHOOL_B, "私信举报工单外校");
        Session sender = registerAndLogin(SCHOOL_A);
        Session reporter = registerAndLogin(SCHOOL_A);
        Session sameSchoolOther = registerAndLogin(SCHOOL_A);
        Session crossSchoolOther = registerAndLogin(SCHOOL_B);

        Response opened = sender.post("/api/v2/dm/conversations",
                body().put("peerUserId", reporter.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).as("open direct-message conversation: %s", opened.body()).isEqualTo(201);
        String conversationId = opened.body().path("id").asText();
        String privateBody = "私信正文-" + randomHex(8);
        Response sent = sender.post("/api/v2/dm/conversations/" + conversationId + "/messages",
                body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                        .put("kind", "TEXT").put("body", privateBody));
        assertThat(sent.status()).as("send private message: %s", sent.body()).isEqualTo(201);
        String messageId = sent.body().path("id").asText();

        Response filed = reporter.post("/api/v2/dm/messages/" + messageId + "/reports",
                body().put("reason", "HARASSMENT").put("detail", "请客服跟进该条私信"));
        assertThat(filed.status()).as("file report for an incoming same-school message: %s", filed.body())
                .isEqualTo(201);
        String reportId = filed.body().path("reportId").asText();

        Response otherOwnerDenied = sameSchoolOther.post(SUPPORT + reportId + "/feedback", body());
        assertThat(otherOwnerDenied.status()).as("same-school non-reporter cannot create support ticket: %s",
                otherOwnerDenied.body()).isEqualTo(404);
        Response crossSchoolDenied = crossSchoolOther.post(SUPPORT + reportId + "/feedback", body());
        assertThat(crossSchoolDenied.status()).as("cross-school account cannot create support ticket: %s",
                crossSchoolDenied.body()).isEqualTo(404);

        Response nonMessageFiled = reporter.post("/api/v2/users/" + sender.accountId + "/reports",
                body().put("reason", "OTHER").put("detail", "非私信举报不能转成此类工单"));
        assertThat(nonMessageFiled.status()).as("file non-message report: %s", nonMessageFiled.body())
                .isEqualTo(201);
        String userReportId = nonMessageFiled.body().path("reportId").asText();
        Response nonMessageDenied = reporter.post(SUPPORT + userReportId + "/feedback", body());
        assertThat(nonMessageDenied.status()).as("non-message report cannot create DM evidence ticket: %s",
                nonMessageDenied.body()).isEqualTo(404);

        Response created = reporter.post(SUPPORT + reportId + "/feedback", body());
        assertThat(created.status()).as("create support ticket: %s", created.body()).isEqualTo(201);
        String feedbackId = created.body().path("feedbackId").asText();
        assertThat(created.body().path("reportId").asText()).isEqualTo(reportId);
        assertThat(created.body().path("state").asText()).isEqualTo("OPEN");

        Response replay = reporter.post(SUPPORT + reportId + "/feedback", body());
        assertThat(replay.status()).as("replay with another HTTP idempotency key: %s", replay.body()).isEqualTo(201);
        assertThat(replay.body().path("feedbackId").asText()).isEqualTo(feedbackId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket_dm_report_link "
                        + "WHERE tenant_id=? AND feedback_ticket_id=UUID_TO_BIN(?) AND report_id=UUID_TO_BIN(?)",
                Long.class, SCHOOL_A, feedbackId, reportId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket_dm_report_link "
                        + "WHERE tenant_id=? AND report_id=UUID_TO_BIN(?)",
                Long.class, SCHOOL_A, reportId)).isEqualTo(1L);

        String concurrentPrivateBody = "并发私信正文-" + randomHex(8);
        Response concurrentSent = sender.post("/api/v2/dm/conversations/" + conversationId + "/messages",
                body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                        .put("kind", "TEXT").put("body", concurrentPrivateBody));
        assertThat(concurrentSent.status()).as("send a second private message: %s", concurrentSent.body())
                .isEqualTo(201);
        String concurrentMessageId = concurrentSent.body().path("id").asText();
        Response concurrentFiled = reporter.post("/api/v2/dm/messages/" + concurrentMessageId + "/reports",
                body().put("reason", "HARASSMENT").put("detail", "并发客服跟进回归"));
        assertThat(concurrentFiled.status()).as("file the concurrent report: %s", concurrentFiled.body())
                .isEqualTo(201);
        String concurrentReportId = concurrentFiled.body().path("reportId").asText();
        long ticketsBeforeConcurrentSubmit = jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket "
                        + "WHERE tenant_id=? AND account_id=UUID_TO_BIN(?) AND kind='ABUSE'",
                Long.class, SCHOOL_A, reporter.accountId);
        List<Response> concurrentResponses = submitSupportRequestsConcurrently(reporter, concurrentReportId, 12);
        assertThat(concurrentResponses).hasSize(12);
        List<String> concurrentTicketIds = new ArrayList<>();
        for (Response response : concurrentResponses) {
            assertThat(response.status()).as("concurrent support request: %s", response.body()).isEqualTo(201);
            concurrentTicketIds.add(response.body().path("feedbackId").asText());
        }
        assertThat(concurrentTicketIds).doesNotContain("").containsOnly(concurrentTicketIds.get(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket "
                        + "WHERE tenant_id=? AND account_id=UUID_TO_BIN(?) AND kind='ABUSE'",
                Long.class, SCHOOL_A, reporter.accountId)).isEqualTo(ticketsBeforeConcurrentSubmit + 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket_dm_report_link "
                        + "WHERE tenant_id=? AND report_id=UUID_TO_BIN(?)",
                Long.class, SCHOOL_A, concurrentReportId)).isEqualTo(1L);

        JsonNode myTickets = reporter.get(FEEDBACK).body();
        JsonNode ticket = findById(myTickets.path("items"), feedbackId);
        String expectedTicketBody = "用户请求客服跟进私信举报，举报编号：" + reportId;
        assertThat(ticket.path("content").asText()).isEqualTo(expectedTicketBody);
        assertThat(ticket.path("content").asText()).doesNotContain(privateBody, messageId);
        assertThat(jdbc.queryForObject("SELECT kind FROM feedback_ticket WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                String.class, SCHOOL_A, feedbackId)).isEqualTo("ABUSE");

        Session roleAdmin = registerAndLoginPlatformAdmin(SCHOOL_A);
        Session admin = registerAndLogin(SCHOOL_A);
        var permissionKeys = body().putArray("permissionKeys");
        permissionKeys.add("feedback.manage").add("users.dm-view");
        Response role = roleAdmin.post("/api/v2/admin/roles", body()
                .put("name", "私信举报工单证据复核")
                .put("description", "仅用于该集成测试的案件级私信证据权限")
                .set("permissionKeys", permissionKeys));
        assertThat(role.status()).as("create least-privilege support role: %s", role.body()).isEqualTo(201);
        Response assigned = roleAdmin.put("/api/v2/admin/users/" + admin.accountId + "/role",
                body().put("roleId", role.body().path("roleId").asText()));
        assertThat(assigned.status()).as("assign support evidence role: %s", assigned.body()).isEqualTo(200);
        Response permissions = admin.get("/api/v2/auth/permissions");
        assertThat(permissions.status()).isEqualTo(200);
        assertThat(permissions.body().path("keys").toString())
                .contains("feedback.manage", "users.dm-view");
        String evidencePath = "/api/v2/admin/feedback/" + feedbackId + "/dm-evidence?reason="
                + java.net.URLEncoder.encode("复核该举报关联的单条私信", java.nio.charset.StandardCharsets.UTF_8);
        long auditBefore = auditCount(feedbackId);
        Response evidence = admin.get(evidencePath);
        assertThat(evidence.status()).as("case-bound evidence read: %s", evidence.body()).isEqualTo(200);
        assertThat(evidence.body().path("sourceMessageId").asText()).isEqualTo(messageId);
        assertThat(evidence.body().path("body").asText()).isEqualTo(privateBody);
        assertThat(evidence.body().path("auditLogId").asText()).isNotBlank();
        assertThat(auditCount(feedbackId)).isEqualTo(auditBefore + 1);
        var audit = jdbc.queryForMap("SELECT action, target_type, target_id, reason FROM operation_audit WHERE id=UUID_TO_BIN(?)",
                evidence.body().path("auditLogId").asText());
        assertThat(audit.get("action")).isEqualTo("DM_CHAT_VIEW");
        assertThat(audit.get("target_type")).isEqualTo("feedback_ticket");
        assertThat(audit.get("target_id")).isEqualTo(feedbackId);
        String storedReason = audit.get("reason").toString();
        assertThat(storedReason).isNotBlank().isEqualTo(storedReason.strip());

        assertThat(sameSchoolOther.get(FEEDBACK).body().path("items").toString()).doesNotContain(feedbackId);
        Session crossSchoolRoleAdmin = registerAndLoginPlatformAdmin(SCHOOL_B);
        var crossSchoolPermissionKeys = body().putArray("permissionKeys");
        crossSchoolPermissionKeys.add("feedback.manage").add("users.dm-view");
        Response crossSchoolRole = crossSchoolRoleAdmin.post("/api/v2/admin/roles", body()
                .put("name", "外校私信证据客服")
                .put("description", "跨校隔离测试的最小证据查看权限")
                .set("permissionKeys", crossSchoolPermissionKeys));
        assertThat(crossSchoolRole.status()).as("create external-school evidence role: %s", crossSchoolRole.body())
                .isEqualTo(201);
        Response crossSchoolRoleAssigned = crossSchoolRoleAdmin.put(
                "/api/v2/admin/users/" + crossSchoolOther.accountId + "/role",
                body().put("roleId", crossSchoolRole.body().path("roleId").asText()));
        assertThat(crossSchoolRoleAssigned.status()).as("assign external-school evidence role: %s",
                crossSchoolRoleAssigned.body()).isEqualTo(200);
        assertThat(crossSchoolOther.get("/api/v2/auth/permissions").body().path("keys").toString())
                .contains("feedback.manage", "users.dm-view");
        assertThat(crossSchoolOther.get("/api/v2/admin/feedback/" + feedbackId + "/dm-evidence?reason=跨校查询")
                .status()).isEqualTo(404);
    }

    private long auditCount(String feedbackId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM operation_audit "
                        + "WHERE tenant_id=? AND action='DM_CHAT_VIEW' AND target_type='feedback_ticket' AND target_id=?",
                Long.class, SCHOOL_A, feedbackId);
    }

    private List<Response> submitSupportRequestsConcurrently(Session reporter, String reportId, int requests)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        CountDownLatch ready = new CountDownLatch(requests);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Response>> pending = new ArrayList<>();
            for (int index = 0; index < requests; index++) {
                pending.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent support requests did not receive start signal");
                    }
                    return reporter.post(SUPPORT + reportId + "/feedback", body());
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("all concurrent clients are ready").isTrue();
            start.countDown();
            List<Response> responses = new ArrayList<>();
            for (Future<Response> request : pending) {
                responses.add(request.get(Duration.ofSeconds(40).toMillis(), TimeUnit.MILLISECONDS));
            }
            return responses;
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).as("concurrent clients terminate").isTrue();
        }
    }

    private static JsonNode findById(JsonNode items, String id) {
        for (JsonNode item : items) {
            if (id.equals(item.path("id").asText())) return item;
        }
        throw new AssertionError("feedback ticket missing from reporter's list: " + id);
    }
}
