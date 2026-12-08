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

/** Real HTTP/MySQL identity matrix for completed secondhand-order ratings. */
class V2SecondhandRatingCreateActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7665L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11o-secondhand-rating-create-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11o-secondhand-rating-create-action-matrix");

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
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
        publishProposal(policyBaseline.deepCopy(), "Task11o restore previous access policy");
    }

    @Test
    void ratingCreationUsesIndependentIdentityColumnsAndPersistsOnlyAllowedRatings() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11o enable rating action matrix", policyCodes);
        Session unverifiedBuyer = registerAndLogin(SCHOOL);
        Session verifiedBuyer = registerAndLogin(SCHOOL);
        Session seller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedBuyer, policyAdmin, policyCodes);
        submitAndApproveVerification(seller, policyAdmin, policyCodes);

        String deniedUnverifiedOrder = completedOrder(unverifiedBuyer, seller, "task11o-denied-unverified");
        String allowedVerifiedOrder = completedOrder(verifiedBuyer, seller, "task11o-allowed-verified");
        String deniedVerifiedOrder = completedOrder(verifiedBuyer, seller, "task11o-denied-verified");
        String allowedUnverifiedOrder = completedOrder(unverifiedBuyer, seller, "task11o-allowed-unverified");

        setActions(Map.of(BusinessAction.SECONDHAND_RATING_CREATE, new Columns("DENY", "ALLOW")));
        OrderState unverifiedBefore = orderState(deniedUnverifiedOrder);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> rate(unverifiedBuyer, deniedUnverifiedOrder), "secondhand.rating.create");
        assertThat(orderState(deniedUnverifiedOrder)).isEqualTo(unverifiedBefore);
        assertThat(ratingCount(deniedUnverifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        assertCreatedRating(rate(verifiedBuyer, allowedVerifiedOrder), verifiedBuyer, seller, allowedVerifiedOrder);

        setActions(Map.of(BusinessAction.SECONDHAND_RATING_CREATE, new Columns("ALLOW", "DENY")));
        OrderState verifiedBefore = orderState(deniedVerifiedOrder);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> rate(verifiedBuyer, deniedVerifiedOrder), "secondhand.rating.create");
        assertThat(orderState(deniedVerifiedOrder)).isEqualTo(verifiedBefore);
        assertThat(ratingCount(deniedVerifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        assertCreatedRating(rate(unverifiedBuyer, allowedUnverifiedOrder), unverifiedBuyer, seller, allowedUnverifiedOrder);
    }

    private void assertCreatedRating(Response response, Session buyer, Session seller, String orderId) {
        assertThat(response.status()).as("create rating: %s", response.body()).isEqualTo(201);
        assertThat(response.body().required("orderId").asText()).isEqualTo(orderId);
        assertThat(response.body().required("raterId").asText()).isEqualTo(buyer.accountId);
        assertThat(response.body().required("rateeId").asText()).isEqualTo(seller.accountId);
        assertThat(response.body().required("side").asText()).isEqualTo("BUYER");
        assertThat(response.body().required("score").asInt()).isEqualTo(93);
        assertThat(response.body().required("comment").asText()).isEqualTo("matrix rating");
        assertThat(ratingCount(orderId)).isEqualTo(1);
        Map<String, Object> rating = jdbc.queryForMap("SELECT rated_side, score, communication, item_accuracy, handoff, "
                + "comment_text, comment_ciphertext FROM secondhand_transaction_rating "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(rating.get("rated_side")).isEqualTo("BUYER");
        assertThat(((Number) rating.get("score")).intValue()).isEqualTo(93);
        assertThat(((Number) rating.get("communication")).intValue()).isEqualTo(90);
        assertThat(((Number) rating.get("item_accuracy")).intValue()).isEqualTo(95);
        assertThat(((Number) rating.get("handoff")).intValue()).isEqualTo(94);
        assertThat(rating.get("comment_text")).isNull();
        assertThat((byte[]) rating.get("comment_ciphertext")).isNotEmpty();
        assertThat(orderState(orderId).orderState()).isEqualTo("COMPLETED");
    }

    private Response rate(Session buyer, String orderId) {
        return buyer.post("/api/v2/secondhand/orders/" + orderId + "/rating", body()
                .put("score", 93).put("communication", 90).put("itemAccuracy", 95).put("handoff", 94)
                .put("comment", "matrix rating"));
    }

    private String completedOrder(Session buyer, Session seller, String orderNo) {
        String orderId = com.feige.v2.kernel.id.PublicId.random().value();
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, item_title, listing_id, buyer_id, seller_id, "
                        + "amount_minor, currency, paid_minor, refunded_minor, order_state, payment_state, shipping_state, "
                        + "escrow_state, settlement_state, paid_at, received_at, completed_at, version, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, ?, 'Task 11o completed rating fixture', UUID_TO_BIN(?), "
                        + "UUID_TO_BIN(?), UUID_TO_BIN(?), 1200, 'CNY', 1200, 0, 'COMPLETED', 'PAID', 'RECEIVED', "
                        + "'RELEASED', 'SETTLED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 1, "
                        + "UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                orderId, SCHOOL, orderNo + "-" + orderId.substring(24), com.feige.v2.kernel.id.PublicId.random().value(),
                buyer.accountId, seller.accountId);
        assertThat(orderState(orderId).orderState()).isEqualTo("COMPLETED");
        assertThat(ratingCount(orderId)).isZero();
        return orderId;
    }

    private long ratingCount(String orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_transaction_rating "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId);
    }

    private Facts facts() {
        return new Facts(countTenant("secondhand_transaction_rating"), countTenant("outbox_event"));
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private OrderState orderState(String orderId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT order_state, payment_state, shipping_state, escrow_state, "
                + "settlement_state, version FROM secondhand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, orderId);
        return new OrderState((String) row.get("order_state"), (String) row.get("payment_state"),
                (String) row.get("shipping_state"), (String) row.get("escrow_state"),
                (String) row.get("settlement_state"), ((Number) row.get("version")).longValue());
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
        publishProposal(proposal, "Task11o secondhand rating action update", version, draftVersion, loaded.body());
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
    private record Facts(long ratings, long outbox) { }
    private record OrderState(String orderState, String paymentState, String shippingState, String escrowState,
            String settlementState, long version) { }
}
