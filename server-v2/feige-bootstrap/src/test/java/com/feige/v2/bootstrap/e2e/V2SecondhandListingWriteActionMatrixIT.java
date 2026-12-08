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

/** Real HTTP/MySQL action matrix for secondhand listing writes. */
class V2SecondhandListingWriteActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7661L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11k-secondhand-listing-write-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11k-secondhand-listing-write-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11k restore previous access policy");
    }

    @Test
    void publishUsesIndependentIdentityColumnsAndDenialHasNoRows() {
        Actors actors = actors();
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("DENY", "ALLOW")));
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> publishRequest(actors.unverifiedSeller, "task11k-denied-unverified"),
                "secondhand.listing.publish");
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        String verifiedListing = publish(actors.verifiedSeller, "task11k-allowed-verified");
        assertThat(listingCount(actors.verifiedSeller.accountId)).isEqualTo(1);
        assertThat(stockCount(verifiedListing)).isEqualTo(1);

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "DENY")));
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> publishRequest(actors.verifiedSeller, "task11k-denied-verified"),
                "secondhand.listing.publish");
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        String unverifiedListing = publish(actors.unverifiedSeller, "task11k-allowed-unverified");
        assertThat(listingCount(actors.unverifiedSeller.accountId)).isEqualTo(1);
        assertThat(stockCount(unverifiedListing)).isEqualTo(1);
    }

    @Test
    void editDenialDoesNotAdvanceObjectAndAllowRespectsIdentityColumns() {
        Actors actors = actors();
        allowPublish();
        String unverifiedListing = publish(actors.unverifiedSeller, "task11k-edit-unverified");
        String verifiedListing = publish(actors.verifiedSeller, "task11k-edit-verified");

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_EDIT, new Columns("DENY", "ALLOW")));
        ObjectState unverifiedBefore = objectState(unverifiedListing);
        Facts beforeDeny = facts();
        assertActionDenied(() -> patchListing(actors.unverifiedSeller, unverifiedListing, "blocked edit"),
                "secondhand.listing.edit");
        assertThat(objectState(unverifiedListing)).isEqualTo(unverifiedBefore);
        assertThat(facts()).isEqualTo(beforeDeny);
        ObjectState verifiedBeforeAllow = objectState(verifiedListing);
        Response verifiedAllowed = patchListing(actors.verifiedSeller, verifiedListing, "allowed verified edit");
        assertThat(verifiedAllowed.status()).as("verified edit: %s", verifiedAllowed.body()).isEqualTo(200);
        assertThat(verifiedAllowed.body().path("title").asText()).isEqualTo("allowed verified edit");
        assertThat(objectState(verifiedListing)).isEqualTo(new ObjectState(verifiedBeforeAllow.state(), "allowed verified edit",
                verifiedBeforeAllow.version() + 1));

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_EDIT, new Columns("ALLOW", "DENY")));
        ObjectState verifiedBefore = objectState(verifiedListing);
        assertActionDenied(() -> patchListing(actors.verifiedSeller, verifiedListing, "blocked verified edit"),
                "secondhand.listing.edit");
        assertThat(objectState(verifiedListing)).isEqualTo(verifiedBefore);
        Response unverifiedAllowed = patchListing(actors.unverifiedSeller, unverifiedListing, "allowed unverified edit");
        assertThat(unverifiedAllowed.status()).as("unverified edit: %s", unverifiedAllowed.body()).isEqualTo(200);
        assertThat(unverifiedAllowed.body().path("title").asText()).isEqualTo("allowed unverified edit");
        assertThat(objectState(unverifiedListing)).isEqualTo(new ObjectState(unverifiedBefore.state(), "allowed unverified edit",
                unverifiedBefore.version() + 1));
    }

    @Test
    void relistDenialKeepsRemovedStateAndAllowRestoresListing() {
        Actors actors = actors();
        allowPublish();
        String unverifiedListing = publish(actors.unverifiedSeller, "task11k-relist-unverified");
        String verifiedListing = publish(actors.verifiedSeller, "task11k-relist-verified");
        remove(actors.unverifiedSeller, unverifiedListing);
        remove(actors.verifiedSeller, verifiedListing);

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_RELIST, new Columns("DENY", "ALLOW")));
        ObjectState unverifiedBefore = objectState(unverifiedListing);
        Facts beforeDeny = facts();
        assertActionDenied(() -> relist(actors.unverifiedSeller, unverifiedListing), "secondhand.listing.relist");
        assertThat(objectState(unverifiedListing)).isEqualTo(unverifiedBefore);
        assertThat(facts()).isEqualTo(beforeDeny);
        Response verifiedAllowed = relist(actors.verifiedSeller, verifiedListing);
        assertThat(verifiedAllowed.status()).as("verified relist: %s", verifiedAllowed.body()).isEqualTo(200);
        assertThat(verifiedAllowed.body().path("state").asText()).isIn("ON_SALE", "REVIEWING");
        assertThat(objectState(verifiedListing).state()).isIn("ON_SALE", "REVIEWING");

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_RELIST, new Columns("ALLOW", "DENY")));
        ObjectState verifiedBefore = objectState(verifiedListing);
        assertActionDenied(() -> relist(actors.verifiedSeller, verifiedListing), "secondhand.listing.relist");
        assertThat(objectState(verifiedListing)).isEqualTo(verifiedBefore);
        Response unverifiedAllowed = relist(actors.unverifiedSeller, unverifiedListing);
        assertThat(unverifiedAllowed.status()).as("unverified relist: %s", unverifiedAllowed.body()).isEqualTo(200);
        assertThat(unverifiedAllowed.body().path("state").asText()).isIn("ON_SALE", "REVIEWING");
        assertThat(objectState(unverifiedListing).state()).isIn("ON_SALE", "REVIEWING");
    }

    @Test
    void offlineSaleHasIndependentVerifiedAndUnverifiedPolicyColumns() {
        Actors actors = actors();
        allowPublish();
        String unverifiedListing = publish(actors.unverifiedSeller, "offline-policy-unverified");
        String verifiedListing = publish(actors.verifiedSeller, "offline-policy-verified");
        var action = BusinessAction.fromKey("secondhand.listing.sold_offline");
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_EDIT, new Columns("ALLOW", "DENY"),
                action, new Columns("DENY", "ALLOW")));

        ObjectState original = objectState(unverifiedListing);
        assertActionDenied(() -> actors.unverifiedSeller.post(
                "/api/v2/secondhand/listings/" + unverifiedListing + "/sold-offline",
                body().put("listingVersion", original.version())), action.key);
        assertThat(objectState(unverifiedListing)).isEqualTo(original);

        Response accepted = actors.verifiedSeller.post(
                "/api/v2/secondhand/listings/" + verifiedListing + "/sold-offline",
                body().put("listingVersion", objectState(verifiedListing).version()));
        assertThat(accepted.status()).as("verified seller: %s", accepted.body()).isEqualTo(200);
        assertThat(accepted.body().path("soldOfflineAt").asText()).isNotBlank();
        assertThat(objectState(verifiedListing).state()).isEqualTo("SOLD");
    }

    private Actors actors() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11k enable listing write matrix", policyCodes);
        Session unverifiedSeller = registerAndLogin(SCHOOL);
        Session verifiedSeller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedSeller, policyAdmin, policyCodes);
        return new Actors(unverifiedSeller, verifiedSeller);
    }

    private void allowPublish() {
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW")));
    }

    private String publish(Session seller, String title) {
        Response response = publishRequest(seller, title);
        assertThat(response.status()).as("publish listing %s: %s", title, response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private Response publishRequest(Session seller, String title) {
        return seller.post("/api/v2/secondhand/listings", body().put("title", title)
                .put("description", "Task 11k listing write action matrix")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
    }

    private Response patchListing(Session seller, String listingId, String title) {
        return send("PATCH", "/api/v2/secondhand/listings/" + listingId, seller.accessToken,
                "task11k-edit-" + randomHex(7), body().put("title", title), CLIENT_VERSION);
    }

    private void remove(Session seller, String listingId) {
        Response removed = seller.post("/api/v2/secondhand/listings/" + listingId + "/remove", body());
        assertThat(removed.status()).as("remove listing %s: %s", listingId, removed.body()).isEqualTo(200);
        assertThat(objectState(listingId).state()).isEqualTo("REMOVED");
    }

    private Response relist(Session seller, String listingId) {
        return seller.post("/api/v2/secondhand/listings/" + listingId + "/relist", body());
    }

    private long listingCount(String sellerId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing WHERE tenant_id=? AND seller_id=UUID_TO_BIN(?) "
                + "AND deleted_at IS NULL", Long.class, SCHOOL, sellerId);
    }

    private long stockCount(String listingId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_stock WHERE listing_id=UUID_TO_BIN(?)",
                Long.class, listingId);
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private Facts facts() {
        return new Facts(countTenant("secondhand_listing"), countTenant("secondhand_listing_stock"),
                countTenant("notification"), countTenant("outbox_event"));
    }

    private ObjectState objectState(String listingId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT state, title, version FROM secondhand_listing "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, listingId);
        return new ObjectState((String) row.get("state"), (String) row.get("title"),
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
        publishProposal(proposal, "Task11k listing write action update", version, draftVersion, loaded.body());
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

    private record Actors(Session unverifiedSeller, Session verifiedSeller) { }
    private record Columns(String unverified, String verified) { }
    private record Facts(long listings, long stock, long notifications, long outbox) { }
    private record ObjectState(String state, String title, long version) { }
}
