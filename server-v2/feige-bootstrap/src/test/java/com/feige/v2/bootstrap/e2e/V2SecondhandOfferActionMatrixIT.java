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

/** Real HTTP/MySQL action matrix for secondhand offer creation and seller acceptance. */
class V2SecondhandOfferActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7662L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11l-secondhand-offer-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11l-secondhand-offer-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11l restore previous access policy");
    }

    @Test
    void createAndAcceptUseIndependentIdentityColumnsWithNoDeniedWrites() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11l enable offer matrix", policyCodes);
        Session unverifiedBuyer = registerAndLogin(SCHOOL);
        Session verifiedBuyer = registerAndLogin(SCHOOL);
        Session unverifiedSeller = registerAndLogin(SCHOOL);
        Session verifiedSeller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedBuyer, policyAdmin, policyCodes);
        submitAndApproveVerification(verifiedSeller, policyAdmin, policyCodes);

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW")));
        String unverifiedSellerListing = publish(unverifiedSeller, "task11l-unverified-seller");
        String verifiedSellerListing = publish(verifiedSeller, "task11l-verified-seller");

        setActions(Map.of(BusinessAction.SECONDHAND_OFFER_CREATE, new Columns("DENY", "ALLOW")));
        Facts beforeUnverifiedCreateDeny = facts();
        assertActionDenied(() -> makeOffer(unverifiedBuyer, verifiedSellerListing, "create-denied-u"),
                "secondhand.offer.create");
        assertThat(facts()).isEqualTo(beforeUnverifiedCreateDeny);
        String verifiedOffer = offerId(makeOffer(verifiedBuyer, verifiedSellerListing, "create-verified"));
        assertThat(offerState(verifiedOffer)).isEqualTo(new OfferState("PENDING", 1));

        setActions(Map.of(BusinessAction.SECONDHAND_OFFER_CREATE, new Columns("ALLOW", "DENY")));
        Facts beforeVerifiedCreateDeny = facts();
        assertActionDenied(() -> makeOffer(verifiedBuyer, unverifiedSellerListing, "create-denied-v"),
                "secondhand.offer.create");
        assertThat(facts()).isEqualTo(beforeVerifiedCreateDeny);
        String unverifiedOffer = offerId(makeOffer(unverifiedBuyer, verifiedSellerListing, "create-unverified"));
        assertThat(offerState(unverifiedOffer)).isEqualTo(new OfferState("PENDING", 1));

        setActions(Map.of(BusinessAction.SECONDHAND_OFFER_CREATE, new Columns("ALLOW", "ALLOW")));
        String verifiedToUnverifiedSeller = offerId(makeOffer(verifiedBuyer, unverifiedSellerListing,
                "task11l-accept-unverified-verified-buyer"));
        String unverifiedToUnverifiedSeller = offerId(makeOffer(unverifiedBuyer, unverifiedSellerListing,
                "task11l-accept-unverified-unverified-buyer"));

        setActions(Map.of(BusinessAction.SECONDHAND_OFFER_ACCEPT, new Columns("DENY", "ALLOW")));
        Facts beforeUnverifiedAcceptDeny = facts();
        OfferState unverifiedPending = offerState(verifiedToUnverifiedSeller);
        assertActionDenied(() -> accept(unverifiedSeller, verifiedToUnverifiedSeller), "secondhand.offer.accept");
        assertThat(offerState(verifiedToUnverifiedSeller)).isEqualTo(unverifiedPending);
        assertThat(facts()).isEqualTo(beforeUnverifiedAcceptDeny);
        OfferState verifiedOfferBeforeAccept = offerState(verifiedOffer);
        Response verifiedAllowed = accept(verifiedSeller, verifiedOffer);
        assertThat(verifiedAllowed.status()).as("verified seller accept: %s", verifiedAllowed.body()).isEqualTo(200);
        assertThat(offerState(verifiedOffer)).isEqualTo(new OfferState("ACCEPTED",
                verifiedOfferBeforeAccept.version() + 1));

        setActions(Map.of(BusinessAction.SECONDHAND_OFFER_ACCEPT, new Columns("ALLOW", "DENY")));
        Facts beforeVerifiedAcceptDeny = facts();
        OfferState verifiedPending = offerState(unverifiedOffer);
        assertActionDenied(() -> accept(verifiedSeller, unverifiedOffer), "secondhand.offer.accept");
        assertThat(offerState(unverifiedOffer)).isEqualTo(verifiedPending);
        assertThat(facts()).isEqualTo(beforeVerifiedAcceptDeny);
        OfferState unverifiedOfferBeforeAccept = offerState(unverifiedToUnverifiedSeller);
        Response unverifiedAllowed = accept(unverifiedSeller, unverifiedToUnverifiedSeller);
        assertThat(unverifiedAllowed.status()).as("unverified seller accept: %s", unverifiedAllowed.body()).isEqualTo(200);
        assertThat(unverifiedAllowed.body().path("state").asText()).isEqualTo("ACCEPTED");
        assertThat(offerState(unverifiedToUnverifiedSeller)).isEqualTo(new OfferState("ACCEPTED",
                unverifiedOfferBeforeAccept.version() + 1));
    }

    @Test
    void editedListingRequiresFreshOfferFromBuyer() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "offer disclosure test", policyCodes);
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_LISTING_EDIT, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_ORDER_PLACE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_OFFER_CREATE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_OFFER_ACCEPT, new Columns("ALLOW", "ALLOW")));
        Session seller = registerAndLogin(SCHOOL);
        Session buyer = registerAndLogin(SCHOOL);
        String listing = publish(seller, "offer disclosure");
        String path = "/api/v2/secondhand/listings/" + listing;
        long firstVersion = buyer.get(path).body().required("version").asLong();
        var oldClient = buyer.post(path + "/offers", body().put("amountMinor", 900));
        assertThat(oldClient.status()).isEqualTo(426);
        assertThat(oldClient.code()).isEqualTo("CLIENT_UPGRADE_REQUIRED");
        String prior = offerId(makeOffer(buyer, listing, "reviewed-first"));
        var edit = send("PATCH", path, seller.accessToken, newKey("change-condition"),
                body().put("description", "新披露：内页存在铅笔批注"), CLIENT_VERSION);
        assertThat(edit.status()).as("edit listing: %s", edit.body()).isEqualTo(200);
        assertThat(accept(seller, prior).status()).isEqualTo(409);
        assertThat(buyer.post(path + "/offers", body().put("amountMinor", 900)
                .put("listingVersion", firstVersion)).status()).isEqualTo(409);
        String renewed = offerId(makeOffer(buyer, listing, "reviewed-new"));
        assertThat(accept(seller, renewed).status()).isEqualTo(200);
        var updated = send("PATCH", path, seller.accessToken, newKey("after-accept"),
                body().put("description", "加披露：封面有折痕"), CLIENT_VERSION);
        assertThat(updated.status()).isEqualTo(200);
        long versionNow = buyer.get(path).body().required("version").asLong();
        String ordersPath = "/api/v2/secondhand/orders";
        var quote = buyer.get(ordersPath + "/quote?listingId=" + listing + "&offerId=" + renewed);
        assertThat(quote.body().path("code").asText()).as("quote %s", quote.body()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        assertThat(quote.status()).isEqualTo(409);
        var place = buyer.post(ordersPath, body().put("listingId", listing).put("listingVersion", versionNow)
                .put("offerId", renewed).put("amountMinor", 900).put("currency", "CNY"));
        assertThat(place.body().path("code").asText()).as("place %s", place.body()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        assertThat(place.status()).isEqualTo(409);
        assertThat(offerState(renewed).state()).isEqualTo("ACCEPTED");

    }

    private String publish(Session seller, String title) {
        Response response = seller.post("/api/v2/secondhand/listings", body().put("title", title)
                .put("description", "Task 11l secondhand offer matrix")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(response.status()).as("publish listing %s: %s", title, response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private Response makeOffer(Session buyer, String listingId, String marker) {
        return buyer.post("/api/v2/secondhand/listings/" + listingId + "/offers",
                body().put("amountMinor", 900).put("currency", "CNY").put("message", "Task 11l " + marker)
                        .put("listingVersion", buyer.get("/api/v2/secondhand/listings/" + listingId)
                                .body().required("version").asLong()));
    }

    private Response accept(Session seller, String offerId) {
        return seller.post("/api/v2/secondhand/offers/" + offerId + "/accept", body());
    }

    private String offerId(Response response) {
        assertThat(response.status()).as("create offer: %s", response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private Facts facts() {
        return new Facts(countTenant("secondhand_offer"),
                jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record", Long.class),
                countTenant("notification"), countTenant("outbox_event"));
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private OfferState offerState(String offerId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT state, version FROM secondhand_offer "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, offerId);
        return new OfferState((String) row.get("state"), ((Number) row.get("version")).longValue());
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
        publishProposal(proposal, "Task11l secondhand offer action update", version, draftVersion, loaded.body());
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
    private record Facts(long offers, long idempotency, long notifications, long outbox) { }
    private record OfferState(String state, long version) { }
}
