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

/** Real HTTP/MySQL identity matrix for completed errand-order ratings. */
class V2ErrandRatingCreateActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7666L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11p-errand-rating-create-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11p-errand-rating-create-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11p restore previous access policy");
    }

    @Test
    void ratingCreationUsesIndependentIdentityColumnsAndPersistsOnlyAllowedRatings() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11p enable rating action matrix", policyCodes);
        Session unverifiedPoster = registerAndLogin(SCHOOL);
        Session verifiedPoster = registerAndLogin(SCHOOL);
        Session rider = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedPoster, policyAdmin, policyCodes);
        submitAndApproveVerification(rider, policyAdmin, policyCodes);

        String deniedUnverifiedOrder = completedOrder(unverifiedPoster, rider, "task11p-denied-unverified");
        String allowedVerifiedOrder = completedOrder(verifiedPoster, rider, "task11p-allowed-verified");
        String deniedVerifiedOrder = completedOrder(verifiedPoster, rider, "task11p-denied-verified");
        String allowedUnverifiedOrder = completedOrder(unverifiedPoster, rider, "task11p-allowed-unverified");

        setActions(Map.of(BusinessAction.ERRAND_RATING_CREATE, new Columns("DENY", "ALLOW")));
        OrderState unverifiedBefore = orderState(deniedUnverifiedOrder);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> rate(unverifiedPoster, deniedUnverifiedOrder), "errand.rating.create");
        assertThat(orderState(deniedUnverifiedOrder)).isEqualTo(unverifiedBefore);
        assertThat(ratingCount(deniedUnverifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        assertCreatedRating(rate(verifiedPoster, allowedVerifiedOrder), verifiedPoster, rider, allowedVerifiedOrder);

        setActions(Map.of(BusinessAction.ERRAND_RATING_CREATE, new Columns("ALLOW", "DENY")));
        OrderState verifiedBefore = orderState(deniedVerifiedOrder);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> rate(verifiedPoster, deniedVerifiedOrder), "errand.rating.create");
        assertThat(orderState(deniedVerifiedOrder)).isEqualTo(verifiedBefore);
        assertThat(ratingCount(deniedVerifiedOrder)).isZero();
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        assertCreatedRating(rate(unverifiedPoster, allowedUnverifiedOrder), unverifiedPoster, rider, allowedUnverifiedOrder);
    }

    private void assertCreatedRating(Response response, Session poster, Session rider, String orderId) {
        assertThat(response.status()).as("create rating: %s", response.body()).isEqualTo(201);
        assertThat(response.body().required("raterRole").asText()).isEqualTo("POSTER");
        assertThat(response.body().required("stars").asInt()).isEqualTo(5);
        assertThat(response.body().path("tags").toString()).isEqualTo("[\"准时送达\",\"沟通顺畅\"]");
        assertThat(response.body().required("comment").asText()).isEqualTo("matrix rating");
        assertThat(ratingCount(orderId)).isEqualTo(1);
        Map<String, Object> rating = jdbc.queryForMap("SELECT BIN_TO_UUID(rater_account_id) AS rater_account_id, "
                + "BIN_TO_UUID(ratee_account_id) AS ratee_account_id, rater_role, stars, tags, comment "
                + "FROM errand_rating WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(rating.get("rater_account_id")).isEqualTo(poster.accountId);
        assertThat(rating.get("ratee_account_id")).isEqualTo(rider.accountId);
        assertThat(rating.get("rater_role")).isEqualTo("POSTER");
        assertThat(((Number) rating.get("stars")).intValue()).isEqualTo(5);
        assertThat(rating.get("tags")).isEqualTo("准时送达,沟通顺畅");
        assertThat(rating.get("comment")).isEqualTo("matrix rating");
        assertThat(orderState(orderId).orderState()).isEqualTo("COMPLETED_MANUAL");
    }

    private Response rate(Session poster, String orderId) {
        var request = body().put("stars", 5).put("comment", "matrix rating");
        request.putArray("tags").add("准时送达").add("沟通顺畅");
        return poster.post("/api/v2/errand/orders/" + orderId + "/rating", request);
    }

    private String completedOrder(Session poster, Session rider, String orderNo) {
        String orderId = com.feige.v2.kernel.id.PublicId.random().value();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, campus_id, requester_id, rider_id, "
                        + "service_type, fee_minor, paid_minor, refunded_minor, currency, order_state, payment_state, "
                        + "settlement_state, service_window_start, service_window_end, pickup_point, deliver_to_point, "
                        + "completed_at, version, created_at, updated_at) VALUES (UUID_TO_BIN(?), ?, ?, UUID_TO_BIN(?), "
                        + "UUID_TO_BIN(?), UUID_TO_BIN(?), 'DELIVERY', 1200, 1200, 0, 'CNY', 'COMPLETED_MANUAL', 'PAID', "
                        + "'SETTLED', UTC_TIMESTAMP(6), DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1 DAY), 'campus pickup', "
                        + "'campus dropoff', UTC_TIMESTAMP(6), 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                orderId, SCHOOL, orderNo + "-" + orderId.substring(24),
                com.feige.v2.kernel.id.PublicId.random().value(), poster.accountId, rider.accountId);
        assertThat(orderState(orderId).orderState()).isEqualTo("COMPLETED_MANUAL");
        assertThat(ratingCount(orderId)).isZero();
        return orderId;
    }

    private long ratingCount(String orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM errand_rating "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId);
    }

    private Facts facts() {
        return new Facts(countTenant("errand_rating"), countTenant("outbox_event"));
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private OrderState orderState(String orderId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT order_state, payment_state, settlement_state, version "
                + "FROM errand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, orderId);
        return new OrderState((String) row.get("order_state"), (String) row.get("payment_state"),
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
        publishProposal(proposal, "Task11p errand rating action update", version, draftVersion, loaded.body());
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
    private record OrderState(String orderState, String paymentState, String settlementState, long version) { }
}
