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

/** Real HTTP/MySQL identity matrix for secondhand order placement. */
class V2SecondhandOrderPlaceActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7663L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11m-secondhand-order-place-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11m-secondhand-order-place-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11m restore previous access policy");
    }

    @Test
    void orderPlacementUsesIndependentIdentityColumnsAndDenialPreservesListing() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11m enable order matrix", policyCodes);
        Session unverifiedBuyer = registerAndLogin(SCHOOL);
        Session verifiedBuyer = registerAndLogin(SCHOOL);
        Session seller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedBuyer, policyAdmin, policyCodes);
        submitAndApproveVerification(seller, policyAdmin, policyCodes);

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW")));
        String unverifiedDeniedListing = publish(seller, "task11m-denied-unverified");
        String verifiedAllowedListing = publish(seller, "task11m-allowed-verified");
        String verifiedDeniedListing = publish(seller, "task11m-denied-verified");
        String unverifiedAllowedListing = publish(seller, "task11m-allowed-unverified");

        setActions(Map.of(BusinessAction.SECONDHAND_ORDER_PLACE, new Columns("DENY", "ALLOW")));
        ListingState beforeUnverifiedDeny = listingState(unverifiedDeniedListing);
        Facts beforeUnverifiedDenyFacts = facts();
        assertActionDenied(() -> checkoutQuote(unverifiedBuyer, unverifiedDeniedListing), "secondhand.order.place");
        assertActionDenied(() -> placeOrder(unverifiedBuyer, unverifiedDeniedListing), "secondhand.order.place");
        assertThat(listingState(unverifiedDeniedListing)).isEqualTo(beforeUnverifiedDeny);
        assertThat(facts()).isEqualTo(beforeUnverifiedDenyFacts);
        Response quote = checkoutQuote(verifiedBuyer, verifiedAllowedListing);
        assertThat(quote.status()).as("quote checkout: %s", quote.body()).isEqualTo(200);
        assertThat(quote.body().path("buyerTotalMinor").asLong()).isEqualTo(1200);
        assertThat(facts()).isEqualTo(beforeUnverifiedDenyFacts);
        var orderRequest = body().put("listingId", verifiedAllowedListing)
                .put("amountMinor", quote.body().required("itemAmountMinor").asLong())
                .put("currency", quote.body().required("currency").asText())
                .put("listingVersion", quote.body().required("listingVersion").asLong())
                .put("quoteFingerprint", quote.body().required("quoteFingerprint").asText());
        String verifiedOrder = orderId(verifiedBuyer.post("/api/v2/secondhand/orders", orderRequest));
        assertThat(orderCount()).isEqualTo(beforeUnverifiedDenyFacts.orders() + 1);
        assertThat(listingState(verifiedAllowedListing).state()).isEqualTo("LOCKED");

        setActions(Map.of(BusinessAction.SECONDHAND_ORDER_PLACE, new Columns("ALLOW", "DENY")));
        ListingState beforeVerifiedDeny = listingState(verifiedDeniedListing);
        Facts beforeVerifiedDenyFacts = facts();
        assertActionDenied(() -> placeOrder(verifiedBuyer, verifiedDeniedListing), "secondhand.order.place");
        assertThat(listingState(verifiedDeniedListing)).isEqualTo(beforeVerifiedDeny);
        assertThat(facts()).isEqualTo(beforeVerifiedDenyFacts);
        String unverifiedOrder = orderId(placeOrder(unverifiedBuyer, unverifiedAllowedListing));
        assertThat(orderCount()).isEqualTo(beforeVerifiedDenyFacts.orders() + 1);
        assertThat(listingState(unverifiedAllowedListing).state()).isEqualTo("LOCKED");
        assertThat(orderExists(verifiedOrder)).isTrue();
        assertThat(orderExists(unverifiedOrder)).isTrue();
    }

    private Response placeOrder(Session buyer, String listingId) {
        return buyer.post("/api/v2/secondhand/orders", body().put("listingId", listingId)
                .put("amountMinor", 1200).put("currency", "CNY"));
    }

    private Response checkoutQuote(Session buyer, String listingId) {
        return buyer.get("/api/v2/secondhand/orders/quote?listingId=" + listingId);
    }

    private String publish(Session seller, String title) {
        Response response = seller.post("/api/v2/secondhand/listings", body().put("title", title)
                .put("description", "Task 11m secondhand order action matrix")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(response.status()).as("publish listing %s: %s", title, response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private String orderId(Response response) {
        assertThat(response.status()).as("place order: %s", response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private Facts facts() {
        return new Facts(orderCount(), countTenant("secondhand_listing"), countTenant("secondhand_listing_stock"),
                countTenant("notification"), countTenant("outbox_event"));
    }

    private long orderCount() { return countTenant("secondhand_order"); }

    private boolean orderExists(String orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                Long.class, SCHOOL, orderId) == 1;
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private ListingState listingState(String listingId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT state, version FROM secondhand_listing "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, listingId);
        return new ListingState((String) row.get("state"), ((Number) row.get("version")).longValue());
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
        publishProposal(proposal, "Task11m secondhand order action update", version, draftVersion, loaded.body());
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
    private record Facts(long orders, long listings, long stocks, long notifications, long outbox) { }
    private record ListingState(String state, long version) { }
}
