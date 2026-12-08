package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.testutil.V2TestSchemas;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

class V2SecondhandSellerTermsIT extends V2EndToEndFixture {
    private static final String LISTINGS = "/api/v2/secondhand/listings";
    private static final String ORDERS = "/api/v2/secondhand/orders";
    private static final String POLICY = "/api/v2/secondhand/publish-policy";
    private static final String SETTINGS = "/api/v2/admin/agreements/actions/SECONDHAND_LISTING_PUBLISH";

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @Autowired
    AgreementService agreements;

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Test
    void bindsSellerAcceptanceAtomicallyAcrossPublicationActionsAndKeepsOldListingsTradable() {
        seedSchool(SCHOOL_A, "卖家条款学校");
        seedSchool(SCHOOL_B, "无权查看学校");
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginPlatformAdmin(SCHOOL_A);
        var codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "卖家条款验收", codes);
        var seller = registerAndLogin(SCHOOL_A);
        var buyer = registerAndLogin(SCHOOL_A);
        var outsider = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);

        var listing = body().put("title", "旧版高等数学教材").put("description", "无划线").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 100).put("currency", "CNY");
        var disabled = seller.get(POLICY);
        assertThat(disabled.body().path("sellerTerms").path("terms").isEmpty()).isTrue();
        var old = seller.post(LISTINGS, listing);
        assertThat(old.status()).as("publish with default disabled: %s", old.body()).isEqualTo(201);
        String oldId = old.body().required("id").asText();
        jdbc.update("DELETE FROM secondhand_listing_publication WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?)", SCHOOL_A, oldId);
        var anonymous = seller.post(LISTINGS, listing);
        assertThat(anonymous.status()).isEqualTo(201);
        String anonymousId = anonymous.body().required("id").asText();
        assertThat(seller.post(LISTINGS + "/" + anonymousId + "/remove", body()).status()).isEqualTo(200);
        jdbc.update("UPDATE secondhand_listing SET anonymous=TRUE WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL_A, anonymousId);

        var draft = agreements.createArticle("教材发布条款", "<p>原版教材条款</p>", "v1", operator.accountId);
        var first = agreements.publish(draft.docKey(), draft.editRevision(), operator.accountId);
        var config = body().put("editRevision", 0).put("reason", "开启出版教材卖家确认");
        config.putArray("clauses").addObject().put("docKey", draft.docKey()).put("explicitConsentRequired", true);
        assertThat(admin.putWith(SETTINGS, "seller-policy-denied", config).status()).isEqualTo(403);
        var configured = operator.putWith(SETTINGS, "seller-policy-enable", config);
        assertThat(configured.status()).as("enable policy: %s", configured.body()).isEqualTo(200);
        var policy = seller.get(POLICY).body().required("sellerTerms");
        long policyRevision = policy.required("policyRevision").asLong();
        String firstRevision = policy.required("terms").required(0).required("revisionId").asText();

        assertThat(buyer.get(LISTINGS + "/" + oldId).status()).isEqualTo(200);
        String historicalOrder = place(buyer, oldId);
        var oldEvidence = buyer.get(ORDERS + "/" + historicalOrder + "/terms").body().required("sellerPublication");
        assertThat(oldEvidence.required("recorded").asBoolean()).isFalse();
        assertThat(oldEvidence.required("terms").isEmpty()).isTrue();

        var denied = seller.postWith(LISTINGS, "seller-listing-request", listing);
        assertThat(denied.status()).isEqualTo(409);
        var noConsent = listing.deepCopy();
        noConsent.set("sellerTerms", confirmation(policyRevision, firstRevision, false));
        assertThat(seller.postWith(LISTINGS, "seller-listing-request", noConsent).status()).isEqualTo(409);
        var checked = listing.deepCopy();
        checked.set("sellerTerms", confirmation(policyRevision, firstRevision, true));
        jdbc.execute("ALTER TABLE secondhand_listing_publication_agreement ADD CONSTRAINT test_seller_agreement_fail CHECK (consent_required=0)");
        try {
            assertThat(seller.postWith(LISTINGS, "seller-listing-request", checked).status()).isEqualTo(500);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_publication_agreement", Integer.class)).isZero();
        } finally {
            jdbc.execute("ALTER TABLE secondhand_listing_publication_agreement DROP CHECK test_seller_agreement_fail");
        }
        var published = seller.postWith(LISTINGS, "seller-listing-request", checked);
        assertThat(published.status()).as("publish with consent: %s", published.body()).isEqualTo(201);
        String listingId = published.body().required("id").asText();
        String order = place(buyer, listingId);
        String evidencePath = ORDERS + "/" + order + "/terms";
        assertThat(outsider.get(evidencePath).status()).isIn(403, 404);
        var evidence = seller.get(evidencePath).body().required("sellerPublication").required("terms").required(0);
        assertThat(evidence.required("revisionId").asText()).isEqualTo(firstRevision);
        assertThat(evidence.required("sellerConsentedAt").asText()).isNotBlank();

        var revised = agreements.update(draft.docKey(), "教材发布条款", "<p>新版教材条款</p>", "v2",
                first.editRevision(), operator.accountId);
        agreements.publish(draft.docKey(), revised.editRevision(), operator.accountId);
        assertThat(seller.postWith(LISTINGS, "seller-listing-request", checked).body().required("id").asText()).isEqualTo(listingId);
        assertThat(seller.postWith(LISTINGS, "seller-new-stale-terms", checked).status()).isEqualTo(409);
        assertThat(buyer.get(evidencePath).body().required("sellerPublication").required("terms").required(0)).isEqualTo(evidence);
        String currentRevision = seller.get(POLICY).body().required("sellerTerms").required("terms").required(0)
                .required("revisionId").asText();
        assertThat(currentRevision).isNotEqualTo(firstRevision);

        var anonymousRequest = body().put("consentToPublicIdentity", true);
        anonymousRequest.set("sellerTerms", confirmation(policyRevision, currentRevision, true));
        assertThat(seller.post(LISTINGS + "/" + anonymousId + "/relist", body().put("consentToPublicIdentity", true)).status())
                .isEqualTo(409);
        var republished = seller.postWith(LISTINGS + "/" + anonymousId + "/relist", "seller-terms-republish", anonymousRequest);
        assertThat(republished.status()).as("identified republication: %s", republished.body()).isEqualTo(200);
        String republishedId = republished.body().required("id").asText();
        assertThat(republishedId).isNotEqualTo(anonymousId);
        assertThat(seller.post(LISTINGS + "/" + republishedId + "/remove", body()).status()).isEqualTo(200);
        assertThat(seller.post(LISTINGS + "/" + republishedId + "/relist", body()).status()).isEqualTo(409);
        var relist = body();
        relist.set("sellerTerms", confirmation(policyRevision, currentRevision, true));
        assertThat(seller.post(LISTINGS + "/" + republishedId + "/relist", relist).status()).isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT action_key FROM secondhand_listing_publication WHERE tenant_id=? "
                        + "AND listing_id=UUID_TO_BIN(?) ORDER BY listing_version", String.class, SCHOOL_A, republishedId))
                .containsExactly("LEGACY_REPUBLISH", "RELIST");
        var clear = body().put("editRevision", policyRevision).put("reason", "停用卖家发布条款");
        clear.putArray("clauses");
        assertThat(operator.putWith(SETTINGS, "seller-policy-disable", clear).status()).isEqualTo(200);
        assertThat(seller.get(POLICY).body().required("sellerTerms").required("terms").isEmpty()).isTrue();
    }

    private tools.jackson.databind.node.ObjectNode confirmation(long policy, String revision, boolean accepted) {
        var confirmation = body().put("policyRevision", policy);
        confirmation.putArray("reviewedRevisionIds").add(revision);
        var consented = confirmation.putArray("consentedRevisionIds");
        if (accepted) consented.add(revision);
        return confirmation;
    }

    private String place(Session buyer, String listingId) {
        var order = buyer.post(ORDERS, body().put("listingId", listingId).put("amountMinor", 100).put("currency", "CNY"));
        assertThat(order.status()).as("buy listing: %s", order.body()).isEqualTo(201);
        return order.body().required("id").asText();
    }
}
