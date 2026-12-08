package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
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

/** Real HTTP/MySQL identity matrix for secondhand payment-intent creation. */
class V2SecondhandOrderPayActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7664L;
    @Autowired private TradeApplicationService trades;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11n-secondhand-order-pay-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11n-secondhand-order-pay-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11n restore previous access policy");
    }

    @Test
    void paymentIntentUsesIndependentIdentityColumnsWithoutChargingOrChangingOrder() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11n enable payment action matrix", policyCodes);
        Session unverifiedBuyer = registerAndLoginWithWechatPayer(SCHOOL);
        Session verifiedBuyer = registerAndLoginWithWechatPayer(SCHOOL);
        Session seller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedBuyer, policyAdmin, policyCodes);
        submitAndApproveVerification(seller, policyAdmin, policyCodes);

        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_ORDER_PLACE, new Columns("ALLOW", "ALLOW")));
        String deniedUnverifiedOrder = placeOrder(unverifiedBuyer, publish(seller, "task11n-denied-unverified"));
        String allowedVerifiedOrder = placeOrder(verifiedBuyer, publish(seller, "task11n-allowed-verified"));
        String deniedVerifiedOrder = placeOrder(verifiedBuyer, publish(seller, "task11n-denied-verified"));
        String allowedUnverifiedOrder = placeOrder(unverifiedBuyer, publish(seller, "task11n-allowed-unverified"));

        setActions(Map.of(BusinessAction.SECONDHAND_ORDER_PAY, new Columns("DENY", "ALLOW")));
        OrderState unverifiedBefore = orderState(deniedUnverifiedOrder);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> pay(unverifiedBuyer, deniedUnverifiedOrder), "secondhand.order.pay");
        assertThat(orderState(deniedUnverifiedOrder)).isEqualTo(unverifiedBefore);
        assertThat(paymentCount(deniedUnverifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        OrderState verifiedBeforePay = orderState(allowedVerifiedOrder);
        String verifiedPayment = paymentId(pay(verifiedBuyer, allowedVerifiedOrder));
        assertCreatedPaymentIntent(verifiedPayment, allowedVerifiedOrder, verifiedBeforePay);

        setActions(Map.of(BusinessAction.SECONDHAND_ORDER_PAY, new Columns("ALLOW", "DENY")));
        OrderState verifiedBefore = orderState(deniedVerifiedOrder);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> pay(verifiedBuyer, deniedVerifiedOrder), "secondhand.order.pay");
        assertThat(orderState(deniedVerifiedOrder)).isEqualTo(verifiedBefore);
        assertThat(paymentCount(deniedVerifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        OrderState unverifiedBeforePay = orderState(allowedUnverifiedOrder);
        String unverifiedPayment = paymentId(pay(unverifiedBuyer, allowedUnverifiedOrder));
        assertCreatedPaymentIntent(unverifiedPayment, allowedUnverifiedOrder, unverifiedBeforePay);
    }

    @Test
    void concurrentPaymentIntentAndRepriceFreezeOneConsistentAmount() throws Exception {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Enable payment and reprice race", policyCodes);
        Session buyer = registerAndLoginWithWechatPayer(SCHOOL);
        Session seller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(seller, policyAdmin, policyCodes);
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_ORDER_PLACE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_ORDER_PAY, new Columns("ALLOW", "ALLOW")));
        ActiveTenant sellerActor = ActiveTenant.of(SCHOOL, PublicId.parse(seller.accountId));
        String repricedFirstOrder = placeOrder(buyer, publish(seller, "reprice-before-payment"));
        trades.reprice(new TradeApplicationService.Reprice(SCHOOL, PublicId.parse(repricedFirstOrder),
                Money.ofCnyMinor(900), "reprice-before-payment"), sellerActor);
        paymentId(pay(buyer, repricedFirstOrder));
        long repricedFirstPayment = jdbc.queryForObject("SELECT amount_minor FROM payment_order WHERE tenant_id=? "
                + "AND biz_type='SECONDHAND' AND biz_id=UUID_TO_BIN(?)", Long.class, SCHOOL, repricedFirstOrder);
        assertThat(repricedFirstPayment).isEqualTo(900L);
        String orderId = placeOrder(buyer, publish(seller, "payment-reprice-race"));
        CountDownLatch start = new CountDownLatch(1);
        CompletableFuture<Response> payment = CompletableFuture.supplyAsync(() -> {
            await(start);
            return pay(buyer, orderId);
        });
        CompletableFuture<Object> reprice = CompletableFuture.supplyAsync(() -> {
            await(start);
            try {
                return trades.reprice(new TradeApplicationService.Reprice(SCHOOL, PublicId.parse(orderId),
                        Money.ofCnyMinor(900), "payment-reprice-race"), sellerActor);
            } catch (V2Exception denied) {
                return denied;
            }
        });
        start.countDown();

        Response paid = payment.get(30, TimeUnit.SECONDS);
        Object repriced = reprice.get(30, TimeUnit.SECONDS);
        assertThat(paid.status()).as("payment response: %s", paid.body()).isEqualTo(201);
        assertThat(paymentCount(orderId)).isEqualTo(1);
        long paymentAmount = jdbc.queryForObject("SELECT amount_minor FROM payment_order WHERE tenant_id=? "
                + "AND biz_type='SECONDHAND' AND biz_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId);
        long orderAmount = jdbc.queryForObject("SELECT amount_minor FROM secondhand_order WHERE tenant_id=? "
                + "AND id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId);
        long snapshotAmount = jdbc.queryForObject("SELECT buyer_total_minor FROM secondhand_fee_snapshot "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId);
        assertThat(paymentAmount).isEqualTo(orderAmount).isEqualTo(snapshotAmount);
        if (repriced instanceof V2Exception denied) {
            assertThat(denied.errorCode()).isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED);
            assertThat(paymentAmount).isEqualTo(1200L);
        } else {
            assertThat(repriced).isInstanceOf(TradeApplicationService.RepriceResult.class);
            assertThat(paymentAmount).isEqualTo(900L);
        }
    }

    @Test
    void historicalOrderAmountMismatchCannotCreatePaymentIntent() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Check frozen payment amount", policyCodes);
        Session buyer = registerAndLoginWithWechatPayer(SCHOOL);
        Session seller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(seller, policyAdmin, policyCodes);
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_ORDER_PLACE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_ORDER_PAY, new Columns("ALLOW", "ALLOW")));
        String orderId = placeOrder(buyer, publish(seller, "historical-payment-mismatch"));
        jdbc.update("UPDATE secondhand_order SET amount_minor=900 WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                SCHOOL, orderId);
        Facts before = facts();

        Response denied = pay(buyer, orderId);

        assertThat(denied.status()).as("mismatched order payment: %s", denied.body()).isEqualTo(409);
        assertThat(denied.code()).isEqualTo("CONFLICT");
        assertThat(paymentCount(orderId)).isZero();
        assertThat(facts()).isEqualTo(before);
    }

    private static void await(CountDownLatch start) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("race did not start");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("race interrupted", interrupted);
        }
    }

    private void assertCreatedPaymentIntent(String paymentId, String orderId, OrderState before) {
        assertThat(paymentId).isNotBlank();
        assertThat(paymentCount(orderId)).isEqualTo(1);
        Map<String, Object> payment = jdbc.queryForMap("SELECT state, biz_type, amount_minor FROM payment_order "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, paymentId);
        assertThat(payment.get("state")).isEqualTo("CREATED");
        assertThat(payment.get("biz_type")).isEqualTo("SECONDHAND");
        assertThat(((Number) payment.get("amount_minor")).longValue()).isEqualTo(1200);
        assertThat(orderState(orderId)).isEqualTo(before);
        assertThat(before.orderState()).isEqualTo("RESERVED");
        assertThat(before.paymentState()).isEqualTo("UNPAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE source_type='PAYMENT' "
                + "AND source_id=UUID_TO_BIN(?)", Long.class, paymentId)).isZero();
    }

    private Response pay(Session buyer, String orderId) {
        return buyer.post("/api/v2/secondhand/orders/" + orderId + "/pay", body());
    }

    private String placeOrder(Session buyer, String listingId) {
        Response placed = buyer.post("/api/v2/secondhand/orders", body().put("listingId", listingId)
                .put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(placed.status()).as("place payment fixture order: %s", placed.body()).isEqualTo(201);
        return placed.body().required("id").asText();
    }

    private String publish(Session seller, String title) {
        Response response = seller.post("/api/v2/secondhand/listings", body().put("title", title)
                .put("description", "Task 11n secondhand payment action matrix")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(response.status()).as("publish listing %s: %s", title, response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private String paymentId(Response response) {
        assertThat(response.status()).as("create payment intent: %s", response.body()).isEqualTo(201);
        assertThat(response.body().path("status").asText()).isEqualTo("PAYING");
        return response.body().required("id").asText();
    }

    private Facts facts() {
        return new Facts(countTenant("secondhand_order"), countTenant("payment_order"),
                countTenant("wallet_account"), countTenant("money_ledger_entry"),
                countTenant("outbox_event"), jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record", Long.class));
    }

    private long paymentCount(String orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payment_order WHERE tenant_id=? "
                + "AND biz_type='SECONDHAND' AND biz_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId);
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private OrderState orderState(String orderId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT order_state, payment_state, version FROM secondhand_order "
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
        publishProposal(proposal, "Task11n secondhand pay action update", version, draftVersion, loaded.body());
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
    private record Facts(long orders, long payments, long wallets, long ledgerEntries, long outbox, long idempotency) { }
    private record OrderState(String orderState, String paymentState, long version) { }
}
