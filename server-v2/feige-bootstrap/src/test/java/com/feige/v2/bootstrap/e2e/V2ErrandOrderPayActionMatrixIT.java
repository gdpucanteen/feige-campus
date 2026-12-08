package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Supplier;

import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Real HTTP/MySQL identity matrix for errand payment-intent admission. */
class V2ErrandOrderPayActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7669L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;
    @Autowired ErrandFulfillmentConfigService configs;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11t-errand-order-pay-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11t-errand-order-pay-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11t restore previous access policy");
    }

    @Test
    void paymentIntentUsesIndependentIdentityColumnsWithoutChargingOrChangingOrder() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11t enable errand payment action matrix", policyCodes);
        publishFulfillmentConfig();
        Session unverifiedRequester = registerAndLoginWithWechatPayer(SCHOOL);
        Session verifiedRequester = registerAndLoginWithWechatPayer(SCHOOL);
        submitAndApproveVerification(verifiedRequester, policyAdmin, policyCodes);

        setActions(Map.of(BusinessAction.ERRAND_ORDER_PLACE, new Columns("ALLOW", "ALLOW")));
        String deniedUnverifiedOrder = placeOrder(unverifiedRequester, "task11t-denied-unverified");
        String allowedVerifiedOrder = placeOrder(verifiedRequester, "task11t-allowed-verified");
        String deniedVerifiedOrder = placeOrder(verifiedRequester, "task11t-denied-verified");
        String allowedUnverifiedOrder = placeOrder(unverifiedRequester, "task11t-allowed-unverified");

        setActions(Map.of(BusinessAction.ERRAND_ORDER_PAY, new Columns("DENY", "ALLOW")));
        OrderState unverifiedBefore = orderState(deniedUnverifiedOrder);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> pay(unverifiedRequester, deniedUnverifiedOrder), "errand.order.pay");
        assertThat(orderState(deniedUnverifiedOrder)).isEqualTo(unverifiedBefore);
        assertThat(paymentCount(deniedUnverifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        OrderState verifiedBeforePay = orderState(allowedVerifiedOrder);
        assertCreatedPaymentIntent(pay(verifiedRequester, allowedVerifiedOrder), allowedVerifiedOrder, verifiedBeforePay);

        setActions(Map.of(BusinessAction.ERRAND_ORDER_PAY, new Columns("ALLOW", "DENY")));
        OrderState verifiedBefore = orderState(deniedVerifiedOrder);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> pay(verifiedRequester, deniedVerifiedOrder), "errand.order.pay");
        assertThat(orderState(deniedVerifiedOrder)).isEqualTo(verifiedBefore);
        assertThat(paymentCount(deniedVerifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        OrderState unverifiedBeforePay = orderState(allowedUnverifiedOrder);
        assertCreatedPaymentIntent(pay(unverifiedRequester, allowedUnverifiedOrder), allowedUnverifiedOrder,
                unverifiedBeforePay);
    }

    private void publishFulfillmentConfig() {
        var payload = new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3, 30, 48, 5, 180, 7,
                false, 200, 100000, 300, 100, 30);
        PublicId author = PublicId.parse(registerAndLoginAdmin(SCHOOL).accountId);
        PublicId reviewer = PublicId.parse(registerAndLoginAdmin(SCHOOL).accountId);
        var draft = configs.draft(SCHOOL, payload, "Task11t errand payment fixture", author, "task-11t");
        configs.publish(SCHOOL, draft.id(), reviewer, null, "task-11t");
    }

    private String placeOrder(Session requester, String suffix) {
        var now = Instant.now();
        var request = body().put("pickUpPoint", "library").put("deliverToPoint", "dorm")
                .put("itemType", "DOCUMENT").put("currency", "CNY").put("feeAmountMinor", 500)
                .put("serviceWindowStart", now.plusSeconds(3600).toString())
                .put("serviceWindowEnd", now.plusSeconds(7200).toString());
        Response placed = requester.postWith("/api/v2/errand/orders", newKey(suffix), request);
        assertThat(placed.status()).as("place errand payment fixture order: %s", placed.body()).isEqualTo(201);
        String orderId = placed.body().required("id").asText();
        assertThat(orderState(orderId)).isEqualTo(new OrderState("UNPAID", "UNPAID", 1));
        return orderId;
    }

    private Response pay(Session requester, String orderId) {
        return requester.postWith("/api/v2/errand/orders/" + orderId + "/pay", newKey("task11t-pay"), body());
    }

    private void assertCreatedPaymentIntent(Response response, String orderId, OrderState before) {
        assertThat(response.status()).as("create errand payment intent: %s", response.body()).isEqualTo(201);
        assertThat(response.body().required("status").asText()).isEqualTo("PAYING");
        String paymentId = response.body().required("id").asText();
        assertThat(paymentCount(orderId)).isEqualTo(1);
        Map<String, Object> payment = jdbc.queryForMap("SELECT state, biz_type, amount_minor FROM payment_order "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, paymentId);
        assertThat(payment.get("state")).isEqualTo("CREATED");
        assertThat(payment.get("biz_type")).isEqualTo("ERRAND");
        assertThat(((Number) payment.get("amount_minor")).longValue()).isEqualTo(500);
        assertThat(orderState(orderId)).isEqualTo(before);
        assertThat(before.orderState()).isEqualTo("UNPAID");
        assertThat(before.paymentState()).isEqualTo("UNPAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE source_type='PAYMENT' "
                + "AND source_id=UUID_TO_BIN(?)", Long.class, paymentId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM durable_job WHERE job_type='CHANNEL_CREATE_PAYMENT' "
                + "AND business_key=?", Long.class, "CHANNEL_CREATE_PAYMENT:" + paymentId)).isEqualTo(1);
    }

    private long paymentCount(String orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payment_order WHERE tenant_id=? "
                + "AND biz_type='ERRAND' AND biz_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId);
    }

    private Facts facts() {
        return new Facts(countTenant("errand_order"), countTenant("payment_order"), countTenant("wallet_account"),
                countTenant("money_ledger_entry"), countTenant("outbox_event"), countTenant("durable_job"),
                jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record", Long.class));
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private OrderState orderState(String orderId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT order_state, payment_state, version FROM errand_order "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, orderId);
        return new OrderState((String) row.get("order_state"), (String) row.get("payment_state"),
                ((Number) row.get("version")).longValue());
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
        publishProposal(proposal, "Task11t errand pay action update", version, draftVersion, loaded.body());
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
    private record Facts(long orders, long payments, long wallets, long ledgerEntries, long outbox,
            long durableJobs, long idempotency) { }
    private record OrderState(String orderState, String paymentState, long version) { }
}
