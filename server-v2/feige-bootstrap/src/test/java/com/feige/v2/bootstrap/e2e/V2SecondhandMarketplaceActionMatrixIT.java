package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.TimeUnit;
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

/** Real HTTP/MySQL matrix for public secondhand marketplace actions. */
class V2SecondhandMarketplaceActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7658L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11j-secondhand-marketplace-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11j-secondhand-marketplace-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11j restore previous access policy");
    }

    @Test
    void browseDetailAndSellerReadUseIndependentIdentityColumns() {
        Actors actors = actors();
        allowListingPublish();
        String listing = publish(actors.verifiedSeller, "matrix-browse-detail-seller");
        String deniedListing = publish(actors.verifiedSeller, "matrix-denied-detail");
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_BROWSE, new Columns("DENY", "ALLOW"),
                BusinessAction.SECONDHAND_LISTING_DETAIL, new Columns("DENY", "ALLOW"),
                BusinessAction.SECONDHAND_SELLER_READ, new Columns("DENY", "ALLOW")));

        assertActionDenied(() -> actors.unverifiedBuyer.get("/api/v2/secondhand/listings"),
                "secondhand.listing.browse");
        Response verifiedBrowse = actors.verifiedBuyer.get("/api/v2/secondhand/listings");
        assertThat(verifiedBrowse.status()).as("verified browse: %s", verifiedBrowse.body()).isEqualTo(200);
        assertThat(verifiedBrowse.body().path("items").toString()).contains(listing);
        long historyBeforeDeniedDetail = count("browse_history", "user_id", actors.unverifiedBuyer.accountId);
        assertActionDenied(() -> actors.unverifiedBuyer.get("/api/v2/secondhand/listings/" + listing),
                "secondhand.listing.detail");
        assertThat(count("browse_history", "user_id", actors.unverifiedBuyer.accountId)).isEqualTo(historyBeforeDeniedDetail);
        long historyBeforeAllowedDetail = count("browse_history", "user_id", actors.verifiedBuyer.accountId);
        Response verifiedDetail = actors.verifiedBuyer.get("/api/v2/secondhand/listings/" + listing);
        assertThat(verifiedDetail.status()).isEqualTo(200);
        assertThat(count("browse_history", "user_id", actors.verifiedBuyer.accountId))
                .isGreaterThan(historyBeforeAllowedDetail);
        assertActionDenied(() -> actors.unverifiedBuyer.get("/api/v2/secondhand/sellers/"
                + actors.verifiedSeller.accountId + "/summary"), "secondhand.seller.read");
        assertThat(actors.verifiedBuyer.get("/api/v2/secondhand/sellers/"
                + actors.verifiedSeller.accountId + "/summary").status()).isEqualTo(200);
        assertThat(actors.verifiedBuyer.get("/api/v2/users/" + actors.verifiedSeller.accountId + "/listings").status())
                .isEqualTo(200);

        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_BROWSE, new Columns("ALLOW", "DENY"),
                BusinessAction.SECONDHAND_LISTING_DETAIL, new Columns("ALLOW", "DENY"),
                BusinessAction.SECONDHAND_SELLER_READ, new Columns("ALLOW", "DENY")));
        assertThat(actors.unverifiedBuyer.get("/api/v2/secondhand/listings").status()).isEqualTo(200);
        assertActionDenied(() -> actors.verifiedBuyer.get("/api/v2/secondhand/listings"),
                "secondhand.listing.browse");
        assertThat(actors.unverifiedBuyer.get("/api/v2/secondhand/listings/" + listing).status()).isEqualTo(200);
        assertActionDenied(() -> actors.verifiedBuyer.get("/api/v2/secondhand/listings/" + deniedListing),
                "secondhand.listing.detail");
        assertThat(actors.unverifiedBuyer.get("/api/v2/secondhand/sellers/"
                + actors.verifiedSeller.accountId + "/summary").status()).isEqualTo(200);
        assertThat(actors.unverifiedBuyer.get("/api/v2/users/" + actors.verifiedSeller.accountId + "/listings").status())
                .isEqualTo(200);
        assertActionDenied(() -> actors.verifiedBuyer.get("/api/v2/secondhand/sellers/"
                + actors.verifiedSeller.accountId + "/summary"), "secondhand.seller.read");
        assertActionDenied(() -> actors.verifiedBuyer.get("/api/v2/users/" + actors.verifiedSeller.accountId + "/listings"),
                "secondhand.seller.read");

        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_BROWSE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_LISTING_DETAIL, new Columns("ALLOW", "ALLOW")));
        Session foreignSeller = registerAndLogin(SCHOOL + 1);
        String foreignListing = publish(foreignSeller, "matrix-cross-school-object");
        Response crossSchoolDetail = actors.unverifiedBuyer.get("/api/v2/secondhand/listings/" + foreignListing);
        assertThat(crossSchoolDetail.status()).as("cross-school detail must remain hidden under action ALLOW")
                .isIn(403, 404);
        assertThat(actors.unverifiedBuyer.get("/api/v2/secondhand/listings").body().path("items").toString())
                .doesNotContain(foreignListing);

        String removedListing = publish(actors.verifiedSeller, "matrix-removed-object");
        Response removed = actors.verifiedSeller.post("/api/v2/secondhand/listings/" + removedListing + "/remove", body());
        assertThat(removed.status()).as("seller removes listing: %s", removed.body()).isEqualTo(200);
        Response removedDetail = actors.unverifiedBuyer.get("/api/v2/secondhand/listings/" + removedListing);
        assertThat(removedDetail.status()).isEqualTo(403);
        assertThat(removedDetail.code()).isEqualTo("ACCESS_DENIED");
        Response publicBrowse = actors.unverifiedBuyer.get("/api/v2/secondhand/listings");
        assertThat(publicBrowse.body().path("items").toString()).doesNotContain(removedListing);
    }

    @Test
    void searchRestrictionIsScopedToGoodsAndIdentityColumn() {
        Actors actors = actors();
        allowListingPublish();
        publish(actors.verifiedSeller, "unique-marketplace-search-token");
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_SEARCH, new Columns("DENY", "ALLOW")));
        Response unverifiedDenied = actors.unverifiedBuyer.get("/api/v2/search?q=unique-marketplace-search-token");
        assertThat(unverifiedDenied.status()).as("goods search DENY is a domain restriction: %s", unverifiedDenied.body())
                .isEqualTo(200);
        assertThat(unverifiedDenied.body().path("restrictions").path("goods").path("action").asText())
                .isEqualTo("secondhand.listing.search");
        assertThat(unverifiedDenied.body().path("goods").toString()).doesNotContain("unique-marketplace-search-token");
        Response verifiedAllowed = actors.verifiedBuyer.get("/api/v2/search?q=unique-marketplace-search-token");
        assertThat(verifiedAllowed.status()).isEqualTo(200);
        assertThat(verifiedAllowed.body().path("goods").toString()).contains("unique-marketplace-search-token");

        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_SEARCH, new Columns("ALLOW", "DENY")));
        Response unverifiedAllowed = actors.unverifiedBuyer.get("/api/v2/search?q=unique-marketplace-search-token");
        assertThat(unverifiedAllowed.status()).isEqualTo(200);
        assertThat(unverifiedAllowed.body().path("goods").toString()).contains("unique-marketplace-search-token");
        Response verifiedDenied = actors.verifiedBuyer.get("/api/v2/search?q=unique-marketplace-search-token");
        assertThat(verifiedDenied.status()).isEqualTo(200);
        assertThat(verifiedDenied.body().path("restrictions").path("goods").path("action").asText())
                .isEqualTo("secondhand.listing.search");
        assertThat(verifiedDenied.body().path("goods").toString()).doesNotContain("unique-marketplace-search-token");
    }

    @Test
    void wantFollowAndCommentActionsRejectWithoutWritesAndAllowBothColumns() {
        Actors actors = actors();
        allowListingPublish();
        String listing = publish(actors.verifiedSeller, "marketplace-interactions");
        String wantPath = "/api/v2/secondhand/listings/" + listing + "/want";
        String followPath = "/api/v2/secondhand/sellers/" + actors.verifiedSeller.accountId + "/follow";
        String commentPath = "/api/v2/secondhand/listings/" + listing + "/comments";
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_WANT, new Columns("DENY", "ALLOW"),
                BusinessAction.SECONDHAND_SELLER_FOLLOW, new Columns("DENY", "ALLOW"),
                BusinessAction.SECONDHAND_COMMENT_CREATE, new Columns("DENY", "ALLOW")));

        long wantsBefore = count("secondhand_listing_want", "user_id", actors.unverifiedBuyer.accountId);
        long followsBefore = count("seller_follow", "follower_id", actors.unverifiedBuyer.accountId);
        long commentsBefore = count("secondhand_listing_comment", "author_id", actors.unverifiedBuyer.accountId);
        long notificationsBeforeUnverifiedDeny = countTenant("notification");
        long outboxBeforeUnverifiedDeny = countTenant("outbox_event");
        assertActionDenied(() -> actors.unverifiedBuyer.post(wantPath, body()), "secondhand.listing.want");
        assertActionDenied(() -> actors.unverifiedBuyer.post(followPath, body()), "secondhand.seller.follow");
        assertActionDenied(() -> actors.unverifiedBuyer.post(commentPath, body().put("body", "denied comment")),
                "secondhand.comment.create");
        assertThat(count("secondhand_listing_want", "user_id", actors.unverifiedBuyer.accountId)).isEqualTo(wantsBefore);
        assertThat(count("seller_follow", "follower_id", actors.unverifiedBuyer.accountId)).isEqualTo(followsBefore);
        assertThat(count("secondhand_listing_comment", "author_id", actors.unverifiedBuyer.accountId)).isEqualTo(commentsBefore);
        assertThat(countTenant("notification")).isEqualTo(notificationsBeforeUnverifiedDeny);
        assertThat(countTenant("outbox_event")).isEqualTo(outboxBeforeUnverifiedDeny);

        assertThat(actors.verifiedBuyer.post(wantPath, body()).status()).isEqualTo(200);
        assertThat(actors.verifiedBuyer.post(followPath, body()).status()).isEqualTo(200);
        Response verifiedCommentAllowed = actors.verifiedBuyer.post(commentPath, body().put("body", "allowed verified comment"));
        assertThat(verifiedCommentAllowed.status()).as("verified comment ALLOW: %s", verifiedCommentAllowed.body()).isEqualTo(201);
        assertThat(verifiedCommentAllowed.body().path("body").asText()).isEqualTo("allowed verified comment");

        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_WANT, new Columns("ALLOW", "DENY"),
                BusinessAction.SECONDHAND_SELLER_FOLLOW, new Columns("ALLOW", "DENY"),
                BusinessAction.SECONDHAND_COMMENT_CREATE, new Columns("ALLOW", "DENY")));
        long verifiedWants = count("secondhand_listing_want", "user_id", actors.verifiedBuyer.accountId);
        long verifiedFollows = count("seller_follow", "follower_id", actors.verifiedBuyer.accountId);
        long verifiedComments = count("secondhand_listing_comment", "author_id", actors.verifiedBuyer.accountId);
        long notificationsBeforeVerifiedDeny = countTenant("notification");
        long outboxBeforeVerifiedDeny = countTenant("outbox_event");
        assertActionDenied(() -> actors.verifiedBuyer.post(wantPath, body()), "secondhand.listing.want");
        assertActionDenied(() -> actors.verifiedBuyer.post(followPath, body()), "secondhand.seller.follow");
        assertActionDenied(() -> actors.verifiedBuyer.post(commentPath, body().put("body", "verified denied comment")),
                "secondhand.comment.create");
        assertThat(count("secondhand_listing_want", "user_id", actors.verifiedBuyer.accountId)).isEqualTo(verifiedWants);
        assertThat(count("seller_follow", "follower_id", actors.verifiedBuyer.accountId)).isEqualTo(verifiedFollows);
        assertThat(count("secondhand_listing_comment", "author_id", actors.verifiedBuyer.accountId)).isEqualTo(verifiedComments);
        assertThat(countTenant("notification")).isEqualTo(notificationsBeforeVerifiedDeny);
        assertThat(countTenant("outbox_event")).isEqualTo(outboxBeforeVerifiedDeny);

        String wantKey = "task11j-want-" + randomHex(7);
        Response wantFirst = actors.unverifiedBuyer.postWith(wantPath, wantKey, body());
        Response wantReplay = actors.unverifiedBuyer.postWith(wantPath, wantKey, body());
        assertThat(wantFirst.status()).isEqualTo(200);
        assertThat(wantReplay.status()).isEqualTo(200);
        assertThat(wantReplay.body().path("wanted").asBoolean()).isTrue();
        assertThat(count("secondhand_listing_want", "user_id", actors.unverifiedBuyer.accountId)).isEqualTo(1);
        String followKey = "task11j-follow-" + randomHex(7);
        Response followFirst = actors.unverifiedBuyer.postWith(followPath, followKey, body());
        Response followReplay = actors.unverifiedBuyer.postWith(followPath, followKey, body());
        assertThat(followFirst.status()).isEqualTo(200);
        assertThat(followReplay.status()).isEqualTo(200);
        assertThat(followReplay.body().path("followed").asBoolean()).isTrue();
        assertThat(count("seller_follow", "follower_id", actors.unverifiedBuyer.accountId)).isEqualTo(1);
        Response unverifiedComment = actors.unverifiedBuyer.post(commentPath, body().put("body", "allowed unverified comment"));
        assertThat(unverifiedComment.status()).as("unverified comment ALLOW: %s", unverifiedComment.body()).isEqualTo(201);
        assertThat(unverifiedComment.body().path("body").asText()).isEqualTo("allowed unverified comment");
        String commentId = unverifiedComment.body().path("id").asText();
        assertThat(countById("secondhand_listing_comment", commentId)).isEqualTo(1);
        Response comments = actors.verifiedBuyer.get(commentPath);
        assertThat(comments.status()).isEqualTo(200);
        assertThat(comments.body().toString()).contains("allowed unverified comment");
        Response nonAuthorDelete = actors.verifiedSeller.delete("/api/v2/secondhand/listing-comments/" + commentId);
        assertThat(nonAuthorDelete.status()).isEqualTo(403);
        assertThat(countById("secondhand_listing_comment", commentId)).isEqualTo(1);

        assertThat(actors.verifiedBuyer.delete("/api/v2/secondhand/listing-comments/"
                + verifiedCommentAllowed.body().path("id").asText()).status()).isEqualTo(204);

        assertThat(actors.unverifiedBuyer.delete(wantPath).status()).isEqualTo(200);
        assertThat(actors.unverifiedBuyer.delete(followPath).status()).isEqualTo(200);
        assertThat(actors.unverifiedBuyer.delete("/api/v2/secondhand/listing-comments/" + commentId).status()).isEqualTo(204);
        assertThat(countById("secondhand_listing_comment", commentId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM secondhand_listing_comment WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                String.class, SCHOOL, commentId)).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM secondhand_listing_comment WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                java.sql.Timestamp.class, SCHOOL, commentId)).isNotNull();
        assertThat(actors.verifiedSeller.get(commentPath).body().toString()).doesNotContain("allowed unverified comment");
    }

    private Actors actors() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11j enable marketplace matrix", policyCodes);
        Session unverifiedBuyer = registerAndLogin(SCHOOL);
        Session unverifiedSeller = registerAndLogin(SCHOOL);
        Session verifiedBuyer = registerAndLogin(SCHOOL);
        Session verifiedSeller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedBuyer, policyAdmin, policyCodes);
        submitAndApproveVerification(verifiedSeller, policyAdmin, policyCodes);
        return new Actors(unverifiedBuyer, unverifiedSeller, verifiedBuyer, verifiedSeller);
    }

    private void allowListingPublish() {
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW")));
    }

    private String publish(Session seller, String marker) {
        Response response = seller.post("/api/v2/secondhand/listings", body().put("title", marker)
                .put("description", "Task 11j marketplace action matrix")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(response.status()).as("publish listing %s: %s", marker, response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private long count(String table, String column, String accountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=? AND " + column + "=UUID_TO_BIN(?)",
                Long.class, SCHOOL, accountId);
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private long countById(String table, String id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                Long.class, SCHOOL, id);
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
        publishProposal(proposal, "Task11j marketplace action update", version, draftVersion, loaded.body());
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
        assertThat(effective.body().required("policyVersion").asLong()).isEqualTo(published.body().path("policyVersion").asLong());
        assertThat(effective.body().path("current").path("proposal").path("actions")).isEqualTo(proposal.path("actions"));
        var expected = Arrays.stream(BusinessAction.values()).map(action -> action.key).collect(java.util.stream.Collectors.toSet());
        var actual = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) actual.add(row.path("key").asText());
        assertThat(effective.body().path("actions")).hasSize(BusinessAction.values().length);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        for (BusinessAction action : Arrays.stream(BusinessAction.values()).filter(candidate ->
                !previous.path("current").path("proposal").path("actions").path(candidate.key)
                        .equals(proposal.path("actions").path(candidate.key))).toList()) {
            JsonNode row = findAction(effective.body().path("actions"), action.key);
            assertThat(row.path("unverified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("unverified").asText()) ? "DENIED" : "CONTINUE");
            assertThat(row.path("verified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("verified").asText()) ? "DENIED" : "CONTINUE");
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
    private record Actors(Session unverifiedBuyer, Session unverifiedSeller, Session verifiedBuyer, Session verifiedSeller) { }
}
