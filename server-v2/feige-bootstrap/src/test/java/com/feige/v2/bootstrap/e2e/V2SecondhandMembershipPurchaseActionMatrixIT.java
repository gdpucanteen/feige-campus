package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Real HTTP/MySQL identity matrix for secondhand membership purchase admission. */
class V2SecondhandMembershipPurchaseActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7667L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11q-secondhand-membership-purchase-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11q-secondhand-membership-purchase-action-matrix");

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of(
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", Long.toString(SCHOOL),
                "feige.v2.payment.wechat.tenant-merchants[" + SCHOOL + "]", MERCHANT_ID));
        props.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8");
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @BeforeEach
    void capturePolicyBaseline() {
        policyAdmin = registerAndLoginAdmin(SCHOOL);
        policyCodes = bindTotp(policyAdmin);
        Response workspace = policyAdmin.get(workspacePath());
        assertThat(workspace.status()).as("read current policy: %s", workspace.body()).isEqualTo(200);
        policyBaseline = workspace.body().path("current").path("proposal").deepCopy();
    }

    @AfterEach
    void restorePolicyBaseline() {
        if (policyBaseline == null) return;
        Response current = policyAdmin.get(workspacePath());
        if (current.status() != 200 || current.body().path("current").path("proposal").equals(policyBaseline)) return;
        publishProposal(policyBaseline.deepCopy(), "Task11q restore previous access policy");
    }

    @Test
    void membershipPurchaseUsesIndependentIdentityColumnsAndCreatesOnlyAllowedIntent() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11q enable membership action matrix", policyCodes);
        Session unverifiedBuyer = registerAndLoginWithWechatPayer(SCHOOL);
        Session verifiedBuyer = registerAndLoginWithWechatPayer(SCHOOL);
        submitAndApproveVerification(verifiedBuyer, policyAdmin, policyCodes);

        setActions(Map.of(BusinessAction.SECONDHAND_MEMBERSHIP_PURCHASE, new Columns("DENY", "ALLOW")));
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> purchase(unverifiedBuyer, "task11q-unverified-denied"),
                "secondhand.membership.purchase");
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        Response verifiedAllowed = purchase(verifiedBuyer, "task11q-verified-allowed");
        assertThat(verifiedAllowed.status()).as("purchase membership: %s", verifiedAllowed.body()).isEqualTo(201);
        assertCreatedVipPayment(verifiedAllowed.body().required("id").asText(), verifiedBuyer);

        setActions(Map.of(BusinessAction.SECONDHAND_MEMBERSHIP_PURCHASE, new Columns("ALLOW", "DENY")));
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> purchase(verifiedBuyer, "task11q-verified-denied"),
                "secondhand.membership.purchase");
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        Response unverifiedAllowed = purchase(unverifiedBuyer, "task11q-unverified-allowed");
        assertThat(unverifiedAllowed.status()).as("configured ALLOW permits the unverified identity: %s",
                unverifiedAllowed.body()).isEqualTo(201);
        assertCreatedVipPayment(unverifiedAllowed.body().required("id").asText(), unverifiedBuyer);
    }

    private Response purchase(Session buyer, String idempotencyKey) {
        return buyer.postWith("/api/v2/secondhand/membership/orders", idempotencyKey,
                body().put("planCode", "MONTHLY"));
    }

    private void assertCreatedVipPayment(String paymentId, Session buyer) {
        Response response = buyer.get("/api/v2/payments/" + paymentId);
        assertThat(response.status()).as("read VIP payment intent: %s", response.body()).isEqualTo(200);
        assertThat(response.body().required("id").asText()).isEqualTo(paymentId);
        assertThat(response.body().required("bizType").asText()).isEqualTo("VIP");
        assertThat(response.body().required("amountMinor").asLong()).isEqualTo(800);
        assertThat(response.body().required("status").asText()).isEqualTo("PAYING");
        String entitlementId = response.body().required("bizId").asText();
        Map<String, Object> entitlement = jdbc.queryForMap("SELECT status, plan_code, price_minor, "
                + "BIN_TO_UUID(payment_order_id) AS payment_order_id FROM secondhand_membership_entitlement "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?) AND user_id=UUID_TO_BIN(?)",
                SCHOOL, entitlementId, buyer.accountId);
        assertThat(entitlement.get("status")).isEqualTo("PENDING");
        assertThat(entitlement.get("plan_code")).isEqualTo("MONTHLY");
        assertThat(((Number) entitlement.get("price_minor")).longValue()).isEqualTo(800);
        assertThat(entitlement.get("payment_order_id")).isEqualTo(paymentId);
        Map<String, Object> payment = jdbc.queryForMap("SELECT state, biz_type, amount_minor FROM payment_order "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, paymentId);
        assertThat(payment.get("state")).isEqualTo("CREATED");
        assertThat(payment.get("biz_type")).isEqualTo("VIP");
        assertThat(((Number) payment.get("amount_minor")).longValue()).isEqualTo(800);
        assertThat(entitlementCount(buyer)).isEqualTo(1);
    }

    private long entitlementCount(Session buyer) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_membership_entitlement "
                + "WHERE tenant_id=? AND user_id=UUID_TO_BIN(?)", Long.class, SCHOOL, buyer.accountId);
    }

    private Facts facts() {
        return new Facts(countTenant("secondhand_membership_entitlement"), countTenant("payment_order"),
                countTenant("wallet_account"), countTenant("money_ledger_entry"), countTenant("outbox_event"),
                jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record", Long.class));
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private void setActions(Map<BusinessAction, Columns> changes) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        JsonNode priorActions = loaded.body().path("current").path("proposal").path("actions");
        ObjectNode actions = priorActions.isObject() ? (ObjectNode) priorActions.deepCopy() : body();
        changes.forEach((action, columns) -> {
            ObjectNode row = actions.path(action.key).isObject() ? (ObjectNode) actions.path(action.key).deepCopy() : body();
            row.put("unverified", columns.unverified()).put("verified", columns.verified());
            actions.set(action.key, row);
        });
        ObjectNode proposal = (ObjectNode) loaded.body().path("current").path("proposal").deepCopy();
        proposal.put("mode", "OFF").put("studentVerificationEnabled", true).set("actions", actions);
        publishProposal(proposal, "Task11q membership purchase action update", version, draftVersion, loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        publishProposal(proposal, reason, loaded.body().required("policyVersion").asLong(),
                loaded.body().path("draft").path("version").asLong(0), loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason, long version, long draftVersion, JsonNode previous) {
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", reason)
                .put("mode", proposal.path("mode").asText("OFF"))
                .put("studentVerificationEnabled", proposal.path("studentVerificationEnabled").asBoolean(true));
        save.set("actions", proposal.path("actions").deepCopy());
        Response saved = policyAdmin.post(workspacePath(), save);
        assertThat(saved.status()).as("save policy: %s", saved.body()).isEqualTo(200);
        Response published = policyAdmin.post(workspacePath(), body().put("operation", "PUBLISH")
                .put("expectedVersion", version).put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", reason).put("otpCode", policyCodes.next()));
        assertThat(published.status()).as("publish policy: %s", published.body()).isEqualTo(200);
        Response effective = policyAdmin.get(workspacePath());
        assertThat(effective.status()).isEqualTo(200);
        assertThat(effective.body().required("policyVersion").asLong())
                .isEqualTo(published.body().path("policyVersion").asLong());
        assertThat(effective.body().path("current").path("proposal").path("actions"))
                .isEqualTo(proposal.path("actions"));
        var expected = Arrays.stream(BusinessAction.values()).map(action -> action.key)
                .collect(java.util.stream.Collectors.toSet());
        var actual = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) actual.add(row.path("key").asText());
        assertThat(effective.body().path("actions")).hasSize(BusinessAction.values().length);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        for (BusinessAction action : Arrays.stream(BusinessAction.values()).filter(candidate ->
                !previous.path("current").path("proposal").path("actions").path(candidate.key)
                        .equals(proposal.path("actions").path(candidate.key))).toList()) {
            JsonNode row = findAction(effective.body().path("actions"), action.key);
            assertThat(row.path("unverified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("unverified").asText())
                            ? "DENIED" : "CONTINUE");
            assertThat(row.path("verified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("verified").asText())
                            ? "DENIED" : "CONTINUE");
        }
    }

    private void assertActionDenied(Supplier<Response> request, String action) {
        Response response = request.get();
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private JsonNode findAction(JsonNode rows, String key) {
        for (JsonNode row : rows) if (key.equals(row.path("key").asText())) return row;
        throw new AssertionError("missing action " + key);
    }

    private String workspacePath() { return "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace"; }

    private record Columns(String unverified, String verified) { }
    private record Facts(long entitlements, long payments, long wallets, long ledgerEntries, long outbox, long idempotency) { }
}
