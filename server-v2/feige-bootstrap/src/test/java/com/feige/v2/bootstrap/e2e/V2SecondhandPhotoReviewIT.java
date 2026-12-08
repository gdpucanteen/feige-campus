package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.node.ObjectNode;

class V2SecondhandPhotoReviewIT extends V2EndToEndFixture {
    private static final String SETTINGS = "/api/v2/admin/secondhand/settings";

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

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
    void exactSetSignalIsScopedAndBoundedAndOnlyVisibleToMediaReviewers() {
        seedSchool(SCHOOL_A, "图片复核学校");
        seedSchool(SCHOOL_B, "另一所学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session foreignAdmin = registerAndLoginAdmin(SCHOOL_B);
        Session delegated = registerAndLoginAdmin(SCHOOL_A);
        Session seller = registerAndLogin(SCHOOL_A);

        String role = PublicId.random().value();
        jdbc.update("""
                INSERT INTO admin_role(id, tenant_id, name, created_by, created_at, updated_at)
                VALUES (UUID_TO_BIN(?), ?, '仅商品审核', UUID_TO_BIN(?), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, role, SCHOOL_A, admin.accountId);
        jdbc.update("INSERT INTO admin_role_permission(role_id, permission_key) VALUES (UUID_TO_BIN(?), 'secondhand.review')", role);
        jdbc.update("""
                INSERT INTO admin_account_role(id, tenant_id, account_id, role_id, assigned_by, assigned_at)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), UUID_TO_BIN(?), UUID_TO_BIN(?), UTC_TIMESTAMP(6))
                """, PublicId.random().value(), SCHOOL_A, delegated.accountId, role, admin.accountId);

        String a = media(SCHOOL_A, seller.accountId, "a".repeat(64), "APPROVED");
        String copyA = media(SCHOOL_A, seller.accountId, "a".repeat(64), "APPROVED");
        String b = media(SCHOOL_A, seller.accountId, "b".repeat(64), "APPROVED");
        String c = media(SCHOOL_A, seller.accountId, "c".repeat(64), "APPROVED");
        String pending = media(SCHOOL_A, seller.accountId, "b".repeat(64), "PENDING");
        String foreign = media(SCHOOL_B, seller.accountId, "a".repeat(64), "APPROVED");
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 102; i++) {
            candidate(rows, SCHOOL_A, seller.accountId, "远期记录", "图书", "", 7200, 1500);
        }
        candidate(rows, SCHOOL_A, seller.accountId, "过期同图", "图书", a + "," + b, 1500, 1500);
        candidate(rows, SCHOOL_A, seller.accountId, "免费领取", "图书", a + "," + b, 40, 0);
        candidate(rows, SCHOOL_B, seller.accountId, "异校不泄露", "图书", a + "," + b, 40, 1500);
        candidate(rows, SCHOOL_A, delegated.accountId, "其他卖家不泄露", "图书", a + "," + b, 40, 1500);
        candidate(rows, SCHOOL_A, seller.accountId, "异类目同图", "其他", a + "," + b, 40, 1500);
        candidate(rows, SCHOOL_A, seller.accountId, "异版书页", "图书", a + "," + c, 30, 1500);
        candidate(rows, SCHOOL_A, seller.accountId, "媒体待审批", "图书", a + "," + pending, 20, 1500);
        candidate(rows, SCHOOL_A, seller.accountId, "图片来自异校", "图书", foreign + "," + b, 20, 1500);
        String rejectedListing = candidate(rows, SCHOOL_A, seller.accountId, "审核驳回商品", "图书", "", 30, 1500);
        String soldListing = candidate(rows, SCHOOL_A, seller.accountId, "已售出的同图商品", "图书", "", 20, 1500);
        String removedListing = candidate(rows, SCHOOL_A, seller.accountId, "主动下架的同图商品", "图书", "", 15, 1500);
        String match = candidate(rows, SCHOOL_A, seller.accountId, "同图但需核对版次", "图书", b + "," + copyA, 10, 1500);
        String lockedMatch = candidate(rows, SCHOOL_A, seller.accountId, "已有订单锁定的同图商品", "图书", a + "," + b, 5, 1500);
        String subject = candidate(rows, SCHOOL_A, seller.accountId, "待处理的图书", "图书", a + "," + b, 0, 1500);
        jdbc.batchUpdate("""
                INSERT INTO secondhand_listing(id, tenant_id, seller_id, title, price_minor, state, category,
                                               media_ids, condition_level, contact_policy, created_at, updated_at)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), ?, ?, 'REVIEWING', ?, ?, 'GOOD', 'DM_ONLY',
                        DATE_SUB(UTC_TIMESTAMP(6), INTERVAL ? MINUTE), UTC_TIMESTAMP(6))
                """, rows);
        jdbc.update("UPDATE secondhand_listing SET state='ON_SALE' WHERE tenant_id=? "
                + "AND seller_id=UUID_TO_BIN(?) AND state='REVIEWING'", SCHOOL_A, seller.accountId);
        jdbc.update("UPDATE secondhand_listing SET state='REJECTED', media_ids=? WHERE id=UUID_TO_BIN(?)",
                a + "," + b, rejectedListing);
        jdbc.update("UPDATE secondhand_listing SET state='SOLD', media_ids=? WHERE id=UUID_TO_BIN(?)",
                a + "," + b, soldListing);
        jdbc.update("UPDATE secondhand_listing SET state='REMOVED', media_ids=? WHERE id=UUID_TO_BIN(?)",
                a + "," + b, removedListing);
        jdbc.update("UPDATE secondhand_listing SET state='LOCKED' WHERE id=UUID_TO_BIN(?)", lockedMatch);
        jdbc.update("UPDATE secondhand_listing SET state='REVIEWING' WHERE id=UUID_TO_BIN(?)", subject);
        jdbc.update("""
                INSERT INTO secondhand_listing_review
                    (id, tenant_id, listing_id, reviewer_id, decision, reason, decision_at)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), UUID_TO_BIN(?), 'REJECT', ?, UTC_TIMESTAMP(6))
                """, PublicId.random().value(), SCHOOL_A, rejectedListing, admin.accountId,
                "请补充商品实拍并说明缺少的配件");

        var ownerDetail = seller.get("/api/v2/secondhand/listings/" + rejectedListing);
        assertThat(ownerDetail.status()).as("owner rejected listing: %s", ownerDetail.body()).isEqualTo(200);
        assertThat(ownerDetail.body().required("moderationReason").asText())
                .isEqualTo("请补充商品实拍并说明缺少的配件");

        String path = "/api/v2/admin/secondhand/listings/" + subject;
        Response opened = admin.get(path);
        assertThat(opened.status()).as("review detail: %s", opened.body()).isEqualTo(200);
        var signal = opened.body().required("duplicatePhotoReview");
        assertThat(signal.required("subjectComparable").asBoolean()).isTrue();
        assertThat(signal.required("examinedCount").asInt()).isEqualTo(100);
        assertThat(signal.required("truncated").asBoolean()).isTrue();
        assertThat(signal.required("unverifiedCount").asInt()).isEqualTo(2);
        assertThat(signal.required("matchedCount").asInt()).isEqualTo(2);
        assertThat(signal.required("matches").toString()).contains(match, lockedMatch).doesNotContain(
                rejectedListing, soldListing, removedListing);
        assertThat(signal.toString()).doesNotContain("a".repeat(64), "b".repeat(64), "图片来自异校");
        assertThat(opened.body().required("listing").required("state").asText()).isEqualTo("REVIEWING");
        Response restricted = delegated.get(path);
        assertThat(restricted.status()).as("restricted review detail: %s", restricted.body()).isEqualTo(200);
        assertThat(restricted.body().has("duplicatePhotoReview")).isFalse();
        assertThat(restricted.body().has("moderationReason")).isFalse();
        assertThat(foreignAdmin.get(path).status()).isEqualTo(404);
        assertThat(admin.get(path + "?cursor=" + PublicId.random().value()).body().has("duplicatePhotoReview")).isFalse();

        ObjectNode changed = settingsUpdate(admin);
        ObjectNode moderation = (ObjectNode) changed.required("moderation");
        ObjectNode photoReview = (ObjectNode) moderation.required("photoReview");
        ((ObjectNode) photoReview.required("defaults")).put("enabled", false);
        Response saved = admin.putWith(SETTINGS, newKey("photo-review-settings"), changed);
        assertThat(saved.status()).as("save school rule: %s", saved.body()).isEqualTo(200);
        assertThat(admin.get(path).body().has("duplicatePhotoReview")).isFalse();
        assertThat(foreignAdmin.get(SETTINGS).body().required("moderation").required("photoReview")
                .required("defaults").required("enabled").asBoolean()).isTrue();
        assertThat(admin.putWith(SETTINGS, newKey("photo-review-stale"), changed).status()).isEqualTo(409);

        ObjectNode override = settingsUpdate(admin);
        var books = ((ObjectNode) override.required("moderation").required("photoReview"))
                .putArray("categoryOverrides").addObject().put("categoryCode", "BOOKS");
        books.putObject("rule").put("enabled", true).put("windowHours", 2).put("sampleLimit", 20);
        assertThat(admin.putWith(SETTINGS, newKey("photo-review-override"), override).status()).isEqualTo(200);
        var scoped = admin.get(path).body().required("duplicatePhotoReview");
        assertThat(scoped.required("windowHours").asInt()).isEqualTo(2);
        assertThat(scoped.required("sampleLimit").asInt()).isEqualTo(20);
        assertThat(scoped.required("examinedCount").asInt()).isEqualTo(20);
        assertThat(scoped.required("truncated").asBoolean()).isTrue();
        assertThat(scoped.required("matchedCount").asInt()).isEqualTo(2);
        assertThat(scoped.required("matches").toString()).contains(match, lockedMatch);

        ObjectNode legacy = settingsUpdate(admin);
        ((ObjectNode) legacy.required("moderation")).remove("photoReview");
        Response legacySaved = admin.putWith(SETTINGS, newKey("photo-review-legacy"), legacy);
        assertThat(legacySaved.status()).isEqualTo(200);
        assertThat(legacySaved.body().required("moderation").required("photoReview")
                .required("categoryOverrides").required(0).required("categoryCode").asText()).isEqualTo("BOOKS");

        String plan = jdbc.queryForObject("""
                EXPLAIN FORMAT=JSON SELECT id FROM secondhand_listing FORCE INDEX (idx_sh_photo_review_school_seller)
                WHERE tenant_id = ? AND seller_id = UUID_TO_BIN(?) ORDER BY id DESC LIMIT 21
                """, String.class, SCHOOL_A, seller.accountId);
        assertThat(plan).contains("idx_sh_photo_review_school_seller").doesNotContain("\"using_filesort\": true");
    }

    private ObjectNode settingsUpdate(Session admin) {
        return secondhandSettingsUpdate(admin, "调整同图组复核规则");
    }

    private String media(long school, String owner, String digest, String moderation) {
        String id = PublicId.random().value();
        String key = "photo-review-fixture/" + id;
        jdbc.update("""
                INSERT INTO media_object(id, tenant_id, owner_id, object_key, mime_type, byte_size, sha256,
                                         magic_sniffed, moderation_state, created_at, dedupe_key, upload_purpose)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), ?, 'image/png', 10, ?, 'image/png', ?, UTC_TIMESTAMP(6), ?, 'LISTING_IMAGE')
                """, id, school, owner, key, digest, moderation, key);
        return id;
    }

    private static String candidate(List<Object[]> rows, long school, String seller, String title,
                                    String category, String media, int ageMinutes, long price) {
        String id = PublicId.random().value();
        rows.add(new Object[] { id, school, seller, title, price, category, media, ageMinutes });
        return id;
    }
}
