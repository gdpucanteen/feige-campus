package com.feige.v2.bootstrap.e2e;

import java.time.Instant;
import java.util.Map;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;

class V2SchoolSanctionAppealsHttpIT extends V2EndToEndFixture {
    private static final String QUEUE = "/api/v2/admin/sanction-appeals";

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reviewFromOpenQueueUpdatesOnlyThisReceipt(boolean uphold) {
        Session owner = registerAndLogin(SCHOOL_A);
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session otherSchoolAdmin = registerAndLoginAdmin(SCHOOL_B);
        TotpCodes otp = bindTotp(admin);
        var create = body().put("sourceType", "ADMIN_USER_DIRECTORY").put("sourceId", owner.accountId)
                .put("sourceRole", "SUBJECT").put("startsAt", Instant.now().minusSeconds(2).toString())
                .put("publicReason", "限制普通发帖").put("internalEvidence", "internal fixture evidence")
                .put("caseReference", "private-fixture-reference").put("otpCode", otp.next());
        create.putArray("actions").add("dm.message.send");
        Response created = admin.post("/api/v2/admin/users/" + owner.accountId + "/sanctions", create);
        assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
        String id = created.body().required("sanctionId").asText();
        Response submitted = owner.post("/api/v2/me/sanctions/" + id + "/appeals", body().put("reason", "请复核"));
        assertThat(submitted.status()).as("%s", submitted.body()).isEqualTo(201);
        assertThat(owner.get("/api/v2/me/sanctions").body().required("items").required(0)
                .required("appealStatus").asText()).isEqualTo("OPEN");
        assertThat(owner.get(QUEUE).status()).isEqualTo(403);
        assertThat(openCase(otherSchoolAdmin, id)).isNull();
        JsonNode item = openCase(admin, id);
        assertThat(item).isNotNull();
        assertThat(item.required("reason").asText()).isEqualTo("请复核");
        assertThat(item.required("actionLabels").required(0).required("label").asText()).isNotBlank();
        assertThat(item.toString()).doesNotContain("internalEvidence", "internal fixture evidence",
                "caseReference", "private-fixture-reference");
        String path = QUEUE + "/" + item.required("appealId").asText() + "/decision";
        long appealVersion = item.required("appealVersion").asLong();
        long sanctionVersion = item.required("sanctionVersion").asLong();
        String reason = uphold ? "已采纳本人说明" : "维持原处分";
        var decision = body().put("expectedAppealVersion", appealVersion)
                .put("expectedSanctionVersion", sanctionVersion).put("uphold", uphold).put("reviewReason", reason);
        assertThat(owner.post(path, decision).status()).isEqualTo(403);
        assertThat(otherSchoolAdmin.post(path, decision).status()).isEqualTo(404);
        Response missingMfa = admin.post(path, decision);
        assertThat(missingMfa.code()).as("%s", missingMfa.body()).isEqualTo("AUTH_MFA_REQUIRED");
        var staleAppeal = decision.deepCopy().put("expectedAppealVersion", appealVersion + 1).put("otpCode", otp.next());
        assertThat(admin.post(path, staleAppeal).code()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        var staleSanction = decision.deepCopy().put("expectedSanctionVersion", sanctionVersion + 1).put("otpCode", otp.next());
        assertThat(admin.post(path, staleSanction).code()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        assertThat(openCase(admin, id).required("appealVersion").asLong()).isEqualTo(appealVersion);
        decision.put("otpCode", otp.next());
        String requestKey = newKey("appeal-decision");
        Response result = admin.postWith(path, requestKey, decision);
        String expectedStatus = uphold ? "UPHELD" : "REJECTED";
        assertThat(result.status()).as("%s", result.body()).isEqualTo(200);
        assertThat(result.body().required("status").asText()).isEqualTo(expectedStatus);
        assertThat(result.body().required("appealVersion").asLong()).isEqualTo(appealVersion + 1);
        assertThat(result.body().required("sanctionVersion").asLong()).isEqualTo(sanctionVersion + (uphold ? 1 : 0));
        Response replay = admin.postWith(path, requestKey, decision);
        assertThat(replay.status()).as("%s", replay.body()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(result.body());
        assertThat(admin.postWith(path, requestKey, decision.deepCopy().put("uphold", !uphold)).code())
                .isEqualTo("IDEMPOTENT_KEY_REUSED");
        assertThat(openCase(admin, id)).isNull();
        JsonNode receipt = owner.get("/api/v2/me/sanctions").body().required("items").required(0);
        assertThat(receipt.required("appealStatus").asText()).isEqualTo(expectedStatus);
        assertThat(receipt.required("appealReviewReason").asText()).isEqualTo(reason);
        assertThat(receipt.required("appealReviewedAt").asText()).isNotBlank();
        assertThat(receipt.required("active").asBoolean()).isEqualTo(!uphold);
        assertThat(receipt.toString()).doesNotContain("internalEvidence", "internal fixture evidence",
                "caseReference", "private-fixture-reference");
    }

    @org.junit.jupiter.api.Test
    void queueFiltersUnassignedActionsBeforeLimitAndDeniesTheirDecision() {
        Session owner = registerAndLogin(SCHOOL_A);
        Session creator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(creator);
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        String roleId = PublicId.random().value();
        jdbc.update("INSERT INTO admin_role(id,tenant_id,name,created_by,created_at,updated_at) " +
                "VALUES(UUID_TO_BIN(?),?,'forum-only-review',UUID_TO_BIN(?),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
                roleId, SCHOOL_A, admin.accountId);
        jdbc.update("INSERT INTO admin_role_permission VALUES(UUID_TO_BIN(?),?)", roleId, "users.sanctions.read");
        jdbc.update("INSERT INTO admin_role_permission VALUES(UUID_TO_BIN(?),?)", roleId, "users.sanctions.manage");
        jdbc.update("INSERT INTO admin_role_permission VALUES(UUID_TO_BIN(?),?)", roleId,
                "users.sanction.forum.post.normal");
        jdbc.update("INSERT INTO admin_account_role VALUES(UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?)," +
                        "UUID_TO_BIN(?),UTC_TIMESTAMP(6))",
                PublicId.random().value(), SCHOOL_A, admin.accountId, roleId, admin.accountId);

        String dmSanction = createSanction(creator, owner, otp, "dm.message.send");
        owner.post("/api/v2/me/sanctions/" + dmSanction + "/appeals", body().put("reason", "DM 权限范围申诉"));
        String forumSanction = createSanction(creator, owner, otp, "forum.post.normal");
        owner.post("/api/v2/me/sanctions/" + forumSanction + "/appeals", body().put("reason", "论坛动作申诉"));
        String hiddenAppealId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM school_user_sanction_appeal " +
                "WHERE tenant_id=? AND sanction_id=UUID_TO_BIN(?)", String.class, SCHOOL_A, dmSanction);

        Response page = admin.get(QUEUE + "?limit=1");

        assertThat(page.status()).as("%s", page.body()).isEqualTo(200);
        assertThat(page.body().required("items").size()).isEqualTo(1);
        assertThat(page.body().required("items").required(0).required("sanctionId").asText())
                .isEqualTo(forumSanction);
        assertThat(page.body().required("hasMore").asBoolean()).isFalse();
        Response denied = admin.post(QUEUE + "/" + hiddenAppealId + "/decision", body()
                .put("expectedAppealVersion", 1).put("expectedSanctionVersion", 1)
                .put("uphold", false).put("reviewReason", "越权裁决尝试"));
        assertThat(denied.status()).as("%s", denied.body()).isEqualTo(403);
        assertThat(denied.code()).isEqualTo("ACCESS_DENIED");
    }

    private String createSanction(Session admin, Session owner, TotpCodes otp, String action) {
        var create = body().put("sourceType", "ADMIN_USER_DIRECTORY").put("sourceId", owner.accountId)
                .put("sourceRole", "SUBJECT").put("startsAt", Instant.now().minusSeconds(2).toString())
                .put("publicReason", "限制" + action).put("internalEvidence", "private role fixture")
                .put("caseReference", "private-role-fixture").put("otpCode", otp.next());
        create.putArray("actions").add(action);
        Response result = admin.post("/api/v2/admin/users/" + owner.accountId + "/sanctions", create);
        assertThat(result.status()).as("%s", result.body()).isEqualTo(201);
        return result.body().required("sanctionId").asText();
    }

    private JsonNode openCase(Session admin, String sanctionId) {
        Response response = admin.get(QUEUE + "?limit=100");
        assertThat(response.status()).as("%s", response.body()).isEqualTo(200);
        for (JsonNode item : response.body().required("items")) {
            if (item.required("sanctionId").asText().equals(sanctionId)) return item;
        }
        return null;
    }
}
