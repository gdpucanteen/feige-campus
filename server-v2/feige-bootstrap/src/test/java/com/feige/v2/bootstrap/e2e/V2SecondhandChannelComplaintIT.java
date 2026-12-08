package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

class V2SecondhandChannelComplaintIT extends V2EndToEndFixture {
    private static final String BASE = "/api/v2/admin/secondhand/channel-complaints";

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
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
    void assignsReassignsAndEscalatesOnlyToEligibleSchoolMembers() {
        long school = 27801L;
        long foreignSchool = 27802L;
        seedSchool(school, "投诉受理学校");
        seedSchool(foreignSchool, "外校受理学校");
        Session manager = registerAndLoginAdmin(school);
        Session assignee = registerAndLoginAdmin(school);
        Session student = registerAndLogin(school);
        Session foreignManager = registerAndLoginAdmin(foreignSchool);
        var candidates = manager.get(BASE + "/assignees");
        assertThat(candidates.status()).as("eligible school handlers: %s", candidates.body()).isEqualTo(200);
        assertThat(candidates.body().path("items").toString()).contains(manager.accountId, assignee.accountId)
                .doesNotContain(student.accountId, foreignManager.accountId);
        assertThat(student.get(BASE + "/assignees").status()).isEqualTo(403);

        var registered = manager.postWith(BASE, "complaint-register-278", body().put("channel", "WECHAT")
                .put("merchantRef", "merchant-278").put("complaintRef", "case-278")
                .put("reason", "登记待分派投诉"));
        assertThat(registered.status()).isEqualTo(200);
        String id = registered.body().required("id").asText();
        String path = BASE + "/" + id;
        String deadline = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
        assertThat(manager.put(path, handling(1, foreignManager.accountId, deadline, false)).status()).isEqualTo(404);
        assertThat(manager.put(path, handling(1, student.accountId, deadline, false)).status()).isEqualTo(404);
        assertThat(manager.put(path, handling(1, assignee.accountId, deadline, true)).status()).isEqualTo(409);

        var assigned = manager.put(path, handling(1, assignee.accountId, deadline, false));
        assertThat(assigned.status()).as("assign: %s", assigned.body()).isEqualTo(200);
        assertThat(assigned.body().path("handling").path("assigneeId").asText()).isEqualTo(assignee.accountId);
        assertThat(assigned.body().path("handling").path("overdue").asBoolean()).isFalse();
        assertThat(manager.put(path, handling(1, manager.accountId, deadline, false)).status()).isEqualTo(409);

        jdbc.update("""
                UPDATE secondhand_channel_complaint SET response_due_at=UTC_TIMESTAMP(6)-INTERVAL 1 MINUTE
                WHERE id=UUID_TO_BIN(?)
                """, id);
        assertThat(manager.get(path).body().path("handling").path("overdue").asBoolean()).isTrue();
        assertThat(manager.get(BASE + "?overdueOnly=true").body().path("items").toString()).contains(id);
        assertThat(foreignManager.get(BASE + "?overdueOnly=true").body().path("items").isEmpty()).isTrue();
        var reassigned = manager.put(path, handling(2, manager.accountId, deadline, false));
        assertThat(reassigned.status()).as("reassign: %s", reassigned.body()).isEqualTo(200);
        assertThat(reassigned.body().path("handling").path("assigneeId").asText()).isEqualTo(manager.accountId);
        var update = handling(3, assignee.accountId, deadline, true);
        jdbc.execute("ALTER TABLE operation_audit ADD CONSTRAINT fail_sh_escalate_audit "
                + "CHECK (tenant_id <> " + school + " OR action <> 'SECONDHAND_CHANNEL_COMPLAINT_ESCALATE')");
        try {
            assertThat(put(path, manager.accessToken, "complaint-escalate-278", update).status()).isEqualTo(500);
            var retained = manager.get(path).body();
            assertThat(retained.path("version").asLong()).isEqualTo(3);
            assertThat(retained.path("handling").path("assigneeId").asText()).isEqualTo(manager.accountId);
        } finally {
            jdbc.execute("ALTER TABLE operation_audit DROP CHECK fail_sh_escalate_audit");
        }
        var escalated = put(path, manager.accessToken, "complaint-escalate-278", update);
        assertThat(escalated.status()).as("escalate: %s", escalated.body()).isEqualTo(200);
        assertThat(escalated.body().path("handling").path("escalatedBy").asText()).isEqualTo(manager.accountId);
        assertThat(escalated.body().path("handling").path("escalatedAt").asText()).isNotBlank();
        assertThat(put(path, manager.accessToken, "complaint-escalate-278", update).status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM operation_audit WHERE tenant_id=? AND target_type='secondhand_channel_complaint'
                  AND target_id=? AND action='SECONDHAND_CHANNEL_COMPLAINT_ESCALATE'
                """, Integer.class, school, id)).isEqualTo(1);
        var closed = manager.put(path, body().put("expectedVersion", 4).put("localStatus", "CLOSED")
                .put("reason", "处理完成后关闭投诉"));
        assertThat(closed.status()).isEqualTo(200);
        assertThat(closed.body().path("handling").path("assigneeId").asText()).isEqualTo(assignee.accountId);
        assertThat(closed.body().path("handling").path("overdue").asBoolean()).isFalse();
        assertThat(manager.put(path, handling(5, manager.accountId, deadline, true)).status()).isEqualTo(409);
        assertThat(foreignManager.get(path).status()).isEqualTo(404);
    }

    @Test
    void freezesTheEffectiveDeadlineAndUsesTheCurrentDefaultEscalationAssignee() {
        long school = 28401L;
        long foreignSchool = 28402L;
        seedSchool(school, "投诉策略学校");
        seedSchool(foreignSchool, "外校投诉策略学校");
        Session manager = registerAndLoginAdmin(school);
        Session escalation = registerAndLoginAdmin(school);
        Session foreignManager = registerAndLoginAdmin(foreignSchool);
        Session student = registerAndLogin(school);
        String policy = BASE + "/policy";

        assertThat(student.get(policy).status()).isEqualTo(403);
        var initialPolicy = manager.get(policy);
        assertThat(initialPolicy.status()).isEqualTo(200);
        for (var field : java.util.List.of("channel", "merchantRef", "responseMinutes", "escalationAssignee")) {
            assertThat(initialPolicy.body().has(field)).as("required nullable policy field %s", field).isTrue();
            assertThat(initialPolicy.body().path(field).isNull()).isTrue();
        }
        var schoolPolicy = body().put("enabled", true).put("responseMinutes", 90)
                .put("escalationAssignee", escalation.accountId).put("expectedVersion", 0)
                .put("reason", "设置学校级投诉处理期限");
        var saved = manager.put(policy, schoolPolicy);
        assertThat(saved.status()).as("school policy: %s", saved.body()).isEqualTo(200);
        assertThat(saved.body().has("channel")).isTrue();
        assertThat(saved.body().path("channel").isNull()).isTrue();
        assertThat(saved.body().has("merchantRef")).isTrue();
        assertThat(saved.body().path("merchantRef").isNull()).isTrue();
        assertThat(saved.body().path("version").asLong()).isEqualTo(1);
        assertThat(manager.put(policy, schoolPolicy).status()).isEqualTo(409);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM operation_audit WHERE tenant_id=?
                  AND action='SECONDHAND_CHANNEL_COMPLAINT_POLICY_UPDATE'
                  AND target_type='secondhand_complaint_policy'
                """, Integer.class, school)).isEqualTo(1);

        var inherited = manager.get(policy + "?channel=WECHAT&merchantRef=merchant-284");
        assertThat(inherited.status()).isEqualTo(200);
        assertThat(inherited.body().path("version").asLong()).isZero();
        assertThat(inherited.body().path("effective").path("enabled").asBoolean()).isTrue();
        assertThat(inherited.body().path("effective").path("responseAfter").asText()).isEqualTo("PT1H30M");
        assertThat(inherited.body().path("effective").path("escalationAssignee").asText()).isEqualTo(escalation.accountId);
        assertThat(foreignManager.get(policy + "?channel=WECHAT&merchantRef=merchant-284")
                .body().path("effective").path("enabled").asBoolean()).isFalse();

        var channelPolicy = schoolPolicy.deepCopy().put("channel", "WECHAT").put("responseMinutes", 45);
        assertThat(manager.put(policy, channelPolicy).status()).isEqualTo(200);
        var registered = manager.post(BASE, body().put("channel", "WECHAT").put("merchantRef", "merchant-284")
                .put("complaintRef", "case-284").put("reason", "登记并冻结投诉响应期限"));
        assertThat(registered.status()).as("register: %s", registered.body()).isEqualTo(200);
        String path = BASE + "/" + registered.body().required("id").asText();
        var persisted = manager.get(path).body();
        String deadline = persisted.path("handling").path("responseDueAt").asText();
        assertThat(deadline).isNotBlank();
        assertThat(Instant.parse(deadline)).isEqualTo(Instant.parse(persisted.path("createdAt").asText()).plusSeconds(2_700));
        assertThat(persisted.path("handling").path("assigneeId").asText("")).isEmpty();

        var merchantPolicy = channelPolicy.deepCopy().put("merchantRef", "merchant-284").put("responseMinutes", 15);
        assertThat(manager.put(policy, merchantPolicy).status()).isEqualTo(200);
        assertThat(manager.get(policy + "?channel=WECHAT&merchantRef=merchant-284").body()
                .path("effective").path("sourceMerchantRef").asText()).isEqualTo("merchant-284");
        assertThat(manager.get(path).body().path("handling").path("responseDueAt").asText()).isEqualTo(deadline);
        assertThat(manager.put(path, handling(1, manager.accountId, deadline, false)).status()).isEqualTo(200);
        var escalated = manager.put(path, handling(2, null, deadline, true));
        assertThat(escalated.status()).as("default escalation: %s", escalated.body()).isEqualTo(200);
        assertThat(escalated.body().path("handling").path("assigneeId").asText()).isEqualTo(escalation.accountId);

        var disabled = body().put("channel", "WECHAT").put("merchantRef", "merchant-284").put("enabled", false)
                .put("expectedVersion", 1).put("reason", "关闭当前商户的投诉默认期限");
        assertThat(manager.put(policy, disabled).status()).isEqualTo(200);
        var later = manager.post(BASE, body().put("channel", "WECHAT").put("merchantRef", "merchant-284")
                .put("complaintRef", "case-284-disabled").put("reason", "登记未启用默认期限的投诉"));
        assertThat(later.status()).isEqualTo(200);
        assertThat(manager.get(BASE + "/" + later.body().required("id").asText()).body().hasNonNull("handling")).isFalse();
    }

    private tools.jackson.databind.node.ObjectNode handling(long version, String assignee, String dueAt, boolean escalate) {
        var request = body().put("expectedVersion", version).put("localStatus", "IN_PROGRESS")
                .put("reason", "更新校内投诉受理安排");
        request.putObject("handling").put("assigneeId", assignee).put("responseDueAt", dueAt).put("escalate", escalate);
        return request;
    }

    @Test
    void registersUnmatchedComplaintsMatchesLocalOrderTracksIndependentStatusesAndAudits() {
        seedSchool(SCHOOL_A, "投诉登记学校");
        seedSchool(SCHOOL_B, "另一所学校");
        Session owner = registerAndLoginAdmin(SCHOOL_A);
        Session otherOwner = registerAndLoginAdmin(SCHOOL_B);
        Session operator = registerAndLogin(SCHOOL_A);
        Session foreignOperator = registerAndLogin(SCHOOL_B);
        String role = PublicId.random().value();
        jdbc.update("""
                INSERT INTO admin_role(id, tenant_id, name, created_by, created_at, updated_at)
                VALUES (UUID_TO_BIN(?), ?, '投诉处理', UUID_TO_BIN(?), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, role, SCHOOL_A, owner.accountId);
        jdbc.update("INSERT INTO admin_role_permission(role_id, permission_key) VALUES (UUID_TO_BIN(?), 'secondhand.complaints')", role);
        jdbc.update("""
                INSERT INTO admin_account_role(id, tenant_id, account_id, role_id, assigned_by, assigned_at)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), UUID_TO_BIN(?), UUID_TO_BIN(?), UTC_TIMESTAMP(6))
                """, PublicId.random().value(), SCHOOL_A, operator.accountId, role, owner.accountId);
        operator = login(operator.phone, SCHOOL_A);

        String orderId = PublicId.random().value();
        jdbc.update("""
                INSERT INTO secondhand_order(id, tenant_id, order_no, listing_id, item_title, buyer_id, seller_id,
                    amount_minor, currency, order_state, payment_state, shipping_state, escrow_state, settlement_state,
                    paid_minor, refunded_minor, version, created_at, updated_at)
                VALUES (UUID_TO_BIN(?), ?, 'SH-COMPLAINT-1001', UUID_TO_BIN(?), '复核账单教材订单', UUID_TO_BIN(?),
                    UUID_TO_BIN(?), 2500, 'CNY', 'CREATED', 'UNPAID', 'NOT_SHIPPED', 'NONE', 'NOT_SETTLED', 0, 0, 1,
                    UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, orderId, SCHOOL_A, PublicId.random().value(), PublicId.random().value(), PublicId.random().value());

        var registration = operator.postWith(BASE, "complaint-register-01", body().put("channel", "WECHAT")
                .put("merchantRef", "merchant-a").put("complaintRef", "wechat-case-1001")
                .put("reason", "客户热线转交的微信渠道投诉"));
        assertThat(registration.status()).as("register: %s", registration.body()).isEqualTo(200);
        String complaintId = registration.body().required("id").asText();
        assertThat(registration.body().path("linkedOrder").isMissingNode()).isTrue();
        assertThat(registration.body().path("channelObservation").isMissingNode()).isTrue();

        var duplicate = otherOwner.postWith(BASE, "complaint-register-02", body().put("channel", "WECHAT")
                .put("merchantRef", "merchant-a").put("complaintRef", "wechat-case-1001")
                .put("reason", "另一所学校重复提交测试"));
        assertThat(duplicate.status()).as("duplicate external key: %s", duplicate.body()).isEqualTo(409);
        assertThat(duplicate.body().toString()).doesNotContain(complaintId);

        var update = body().put("expectedVersion", 1)
                .put("localStatus", "IN_PROGRESS").put("orderNo", "SH-COMPLAINT-1001")
                .put("reason", "人工核对后关联本校订单");
        update.set("channelVerification", body().put("status", "RECEIVED").put("sourceRef", "wx-support-77"));
        var linked = operator.put(BASE + "/" + complaintId, update);
        assertThat(linked.status()).as("link and verify: %s", linked.body()).isEqualTo(200);
        assertThat(linked.body().required("linkedOrder").required("orderNo").asText()).isEqualTo("SH-COMPLAINT-1001");
        assertThat(linked.body().required("channelObservation").required("status").asText()).isEqualTo("RECEIVED");
        assertThat(linked.body().required("channelObservation").required("verifiedBy").asText()).isEqualTo(operator.accountId);
        assertThat(linked.body().required("version").asLong()).isEqualTo(2);

        var invalid = operator.put(BASE + "/" + complaintId, body().put("expectedVersion", 2)
                .put("localStatus", "CLOSED").put("orderNo", "SH-FOREIGN-9000").put("reason", "不得关联外校订单"));
        assertThat(invalid.status()).as("cross-school order: %s", invalid.body()).isIn(404, 400);
        var stale = operator.put(BASE + "/" + complaintId, body().put("expectedVersion", 1)
                .put("localStatus", "CLOSED").put("reason", "不得覆盖并发更新"));
        assertThat(stale.status()).isEqualTo(409);
        assertThat(otherOwner.get(BASE + "/" + complaintId).status()).isEqualTo(404);
        assertThat(operator.get(BASE + "/" + complaintId).body().required("version").asLong()).isEqualTo(2);

        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM operation_audit WHERE tenant_id=? AND target_type='secondhand_channel_complaint'
                  AND target_id=? AND action IN ('SECONDHAND_CHANNEL_COMPLAINT_REGISTER','SECONDHAND_CHANNEL_COMPLAINT_UPDATE')
                """, Integer.class, SCHOOL_A, complaintId)).isEqualTo(2);
        assertThat(otherOwner.get(BASE).body().required("items").size()).isZero();

        String deadline = Instant.now().plusSeconds(3600).toString();
        var assigned = owner.put(BASE + "/" + complaintId, handling(2, operator.accountId, deadline, false));
        assertThat(assigned.status()).as("assign to custom role: %s", assigned.body()).isEqualTo(200);
        assertThat(assigned.body().path("linkedOrder").path("orderNo").asText()).isEqualTo("SH-COMPLAINT-1001");
        assertThat(assigned.body().path("channelObservation").path("verifiedAt").asText())
                .isEqualTo(linked.body().path("channelObservation").path("verifiedAt").asText());
        var unlink = owner.put(BASE + "/" + complaintId,
                handling(3, operator.accountId, deadline, false).put("orderNo", ""));
        assertThat(unlink.status()).isEqualTo(200);
        assertThat(unlink.body().path("linkedOrder").isMissingNode()).isTrue();
    }
}
