package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.testutil.V2TestSchemas;
import tools.jackson.databind.node.ObjectNode;

class V2SecondhandDisclosureIT extends V2EndToEndFixture {
    private static final String SETTINGS = "/api/v2/admin/secondhand/settings";
    private static final String TEMPLATES = "/api/v2/secondhand/category-disclosure-templates";
    private static final String LISTINGS = "/api/v2/secondhand/listings";
    private static final String ORDERS = "/api/v2/secondhand/orders";
    private static final String BUCKET = "secondhand-disclosure";
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jLz8AAAAASUVORK5CYII=");

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("minio/minio:RELEASE.2025-09-07T16-13-09Z")
            .withCommand("server /data").withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/live"));
    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @Autowired
    BlobStorageGateway blobs;

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS, MINIO).join();
        registerMiddleware(props, Map.of("feige.v2.storage.enabled", true, "feige.v2.storage.bucket", BUCKET,
                "feige.v2.storage.access-key", "minioadmin", "feige.v2.storage.secret-key", "minioadmin"));
        props.add("feige.v2.storage.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Test
    void schoolTemplateControlsPublishingAndFreezesAnswersInAnAuthorizedOrder() throws Exception {
        seedSchool(SCHOOL_A, "披露测试学校");
        seedSchool(SCHOOL_B, "另一所测试学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "披露端到端验收", codes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLogin(SCHOOL_A);
        Session outsider = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);

        ObjectNode listing = body().put("title", "高等数学教材").put("description", "封面有折痕")
                .put("category", "图书").put("conditionLevel", "GOOD").put("priceAmountMinor", 2500).put("currency", "CNY");
        Response legacy = seller.post(LISTINGS, listing);
        assertThat(legacy.status()).as("publish before enabling template: %s", legacy.body()).isEqualTo(201);
        String legacyPath = LISTINGS + "/" + legacy.body().required("id").asText();
        Response removed = seller.post(legacyPath + "/remove", body());
        assertThat(removed.status()).as("remove listing: %s", removed.body()).isEqualTo(200);
        Response anonymous = seller.post(LISTINGS, listing);
        assertThat(anonymous.status()).isEqualTo(201);
        String anonymousId = anonymous.body().required("id").asText();
        String anonymousPath = LISTINGS + "/" + anonymousId;
        Response anonymousRemoved = seller.post(anonymousPath + "/remove", body());
        assertThat(anonymousRemoved.status()).isEqualTo(200);
        assertThat(jdbc.update("UPDATE secondhand_listing SET anonymous = TRUE WHERE tenant_id = ? "
                + "AND id = UUID_TO_BIN(?)", SCHOOL_A, anonymousId)).isEqualTo(1);

        ObjectNode update = secondhandSettingsUpdate(admin, "配置教材版次披露");
        ObjectNode templates = update.putObject("categoryDisclosureTemplates");
        ObjectNode template = templates.putArray("categories").addObject().put("categoryCode", "BOOKS").put("enabled", true);
        var fields = template.putArray("fields");
        fields.addObject().put("code", "EDITION").put("label", "教材版次").put("type", "TEXT")
                .put("required", true).put("maxLength", 30).put("requiresPhoto", false).putArray("options");
        fields.addObject().put("code", "DEFECT").put("label", "封面瑕疵").put("type", "TEXT")
                .put("required", false).put("maxLength", 100).put("requiresPhoto", true).putArray("options");
        Response saved = admin.putWith(SETTINGS, newKey("secondhand-disclosure-template"), update);
        assertThat(saved.status()).as("save settings: %s", saved.body()).isEqualTo(200);

        Response available = seller.get(TEMPLATES);
        assertThat(available.status()).as("list templates: %s", available.body()).isEqualTo(200);
        assertThat(seller.get("/api/v2/secondhand/categories").body().required("items").size()).isPositive();
        assertThat(seller.get("/api/v2/secondhand/conditions").body().required("items").size()).isPositive();
        var publishedTemplate = available.body().required("categories").required(0);
        assertThat(publishedTemplate.required("categoryName").asText()).isEqualTo("图书");
        int templateVersion = publishedTemplate.required("version").asInt();
        assertThat(outsider.get(TEMPLATES).body().required("categories").size()).isZero();

        Response relistWithoutAnswers = seller.post(legacyPath + "/relist", body());
        assertThat(relistWithoutAnswers.status()).as("relist without disclosure: %s", relistWithoutAnswers.body())
                .isEqualTo(409);

        Response incomplete = seller.post(LISTINGS, listing);
        assertThat(incomplete.status()).as("missing disclosure: %s", incomplete.body()).isIn(400, 409);
        listing.putObject("disclosure").put("templateVersion", templateVersion).putArray("answers")
                .addObject().put("code", "EDITION").put("value", "第二版").putArray("photoPositions");
        ObjectNode relist = body().put("expectedVersion", removed.body().required("version").asLong());
        relist.set("disclosure", listing.required("disclosure"));
        assertThat(buyer.post(legacyPath + "/relist", relist).status()).isEqualTo(403);
        assertThat(outsider.post(legacyPath + "/relist", relist).status()).isIn(403, 404);
        ObjectNode stale = relist.deepCopy();
        stale.put("expectedVersion", removed.body().required("version").asLong() - 1);
        assertThat(seller.post(legacyPath + "/relist", stale).status()).isEqualTo(409);
        Response restored = seller.postWith(legacyPath + "/relist", "legacy-relist-disclosure-01", relist);
        assertThat(restored.status()).as("relist with new disclosure: %s", restored.body()).isEqualTo(200);
        assertThat(seller.get(legacyPath).body().required("disclosure").required("fields").required(0)
                .required("displayValue").asText()).isEqualTo("第二版");
        assertThat(restored.body().required("stockRemaining").asInt()).isEqualTo(1);
        assertThat(seller.post(legacyPath + "/remove", body()).status()).isEqualTo(200);
        assertThat(seller.postWith(legacyPath + "/relist", "legacy-relist-disclosure-01", relist).body()
                .required("state").asText()).isEqualTo("REMOVED");

        ObjectNode consent = body().put("consentToPublicIdentity", true)
                .put("expectedVersion", anonymousRemoved.body().required("version").asLong());
        assertThat(seller.postWith(anonymousPath + "/relist", "legacy-republish-disclosure-01", consent).status())
                .isEqualTo(409);
        consent.set("disclosure", listing.required("disclosure"));
        Response republished = seller.postWith(anonymousPath + "/relist", "legacy-republish-disclosure-01", consent);
        assertThat(republished.status()).as("republish with disclosure: %s", republished.body()).isEqualTo(200);
        assertThat(republished.body().required("id").asText()).isNotEqualTo(anonymousId);
        assertThat(republished.body().required("anonymous").asBoolean()).isFalse();
        assertThat(republished.body().required("disclosure").required("templateVersion").asInt())
                .isEqualTo(templateVersion);
        assertThat(seller.get(anonymousPath).body().required("anonymous").asBoolean()).isTrue();
        assertThat(seller.postWith(anonymousPath + "/relist", "legacy-republish-disclosure-01", consent).body()
                .required("id").asText()).isEqualTo(republished.body().required("id").asText());
        ObjectNode changedConsent = consent.deepCopy();
        changedConsent.put("expectedVersion", anonymousRemoved.body().required("version").asLong() + 1);
        Response mismatchedReplay = seller.postWith(anonymousPath + "/relist", "legacy-republish-disclosure-01", changedConsent);
        assertThat(mismatchedReplay.status()).isEqualTo(409);
        assertThat(mismatchedReplay.body().required("code").asText()).isEqualTo("IDEMPOTENT_KEY_REUSED");

        assertThat(MINIO.execInContainer("mc", "alias", "set", "test-store", "http://127.0.0.1:9000",
                "minioadmin", "minioadmin").getExitCode()).isZero();
        assertThat(MINIO.execInContainer("mc", "mb", "--ignore-existing", "test-store/" + BUCKET).getExitCode()).isZero();
        List<String> images = List.of(seedImage(seller), seedImage(seller), seedImage(seller));
        var imageIds = listing.putArray("mediaIds");
        images.forEach(imageIds::add);
        listing.required("disclosure").withArray("answers").addObject().put("code", "DEFECT")
                .put("value", "两处折痕").putArray("photoPositions").add(0).add(2);
        Response published = seller.post(LISTINGS, listing);
        assertThat(published.status()).as("publish with disclosure: %s", published.body()).isEqualTo(201);
        String listingId = published.body().required("id").asText();
        String reviewPath = "/api/v2/admin/secondhand/listings/" + listingId;
        Response review = admin.get(reviewPath);
        assertThat(review.status()).as("review listing: %s", review.body()).isEqualTo(200);
        assertThat(review.body().required("disclosure").required("fields").required(0)
                .required("displayValue").asText()).isEqualTo("第二版");
        assertThat(buyer.get(reviewPath).status()).isEqualTo(403);

        Response quote = buyer.get(ORDERS + "/quote?listingId=" + listingId);
        assertThat(quote.status()).as("quote: %s", quote.body()).isEqualTo(200);
        Response order = buyer.post(ORDERS, body().put("listingId", listingId).put("amountMinor", 2500)
                .put("currency", "CNY").put("listingVersion", quote.body().required("listingVersion").asLong())
                .put("quoteFingerprint", quote.body().required("quoteFingerprint").asText()));
        assertThat(order.status()).as("place order: %s", order.body()).isEqualTo(201);
        String orderId = order.body().required("id").asText();
        String imageRetentionPath = "/api/v2/admin/secondhand/order-image-retention";
        Response retentionSettings = admin.get(imageRetentionPath + "/settings");
        assertThat(retentionSettings.status()).as("read order image retention settings: %s", retentionSettings.body())
                .isEqualTo(200);
        assertThat(retentionSettings.body().required("retentionDays").asInt()).isZero();
        assertThat(retentionSettings.body().required("configured").asBoolean()).isFalse();
        Response savedRetention = admin.put(imageRetentionPath + "/settings",
                body().put("retentionDays", 30).put("expectedRevision", 0).put("reason", "启用订单图片保留期限"));
        assertThat(savedRetention.status()).as("save order image retention settings: %s", savedRetention.body())
                .isEqualTo(200);
        String orderHoldPath = imageRetentionPath + "/orders/" + orderId;
        assertThat(buyer.get(orderHoldPath).status()).isEqualTo(403);
        Response held = admin.postWith(orderHoldPath + "/holds", "order-image-legal-hold-01",
                body().put("type", "LEGAL").put("reason", "法务要求保全原图"));
        assertThat(held.status()).as("place legal image hold: %s", held.body()).isEqualTo(200);
        assertThat(held.body().required("holds").size()).isEqualTo(1);
        Response replayedHold = admin.postWith(orderHoldPath + "/holds", "order-image-legal-hold-01",
                body().put("type", "LEGAL").put("reason", "法务要求保全原图"));
        assertThat(replayedHold.status()).as("same hold key replays: %s", replayedHold.body()).isEqualTo(200);
        assertThat(replayedHold.body().required("history").size()).isEqualTo(1);
        Response released = admin.postWith(orderHoldPath + "/holds/release", "order-image-legal-release-01",
                body().put("type", "LEGAL").put("reason", "法务事项已结案"));
        assertThat(released.status()).as("release legal image hold: %s", released.body()).isEqualTo(200);
        assertThat(released.body().required("holds").size()).isZero();
        assertThat(released.body().required("history").size()).isEqualTo(2);
        assertThat(jdbc.update("UPDATE media_object SET quarantine = TRUE WHERE id = UUID_TO_BIN(?)", images.get(1)))
                .isEqualTo(1);
        String archivePath = ORDERS + "/" + orderId + "/terms";
        Response archive = buyer.get(archivePath);
        assertThat(archive.status()).as("open order archive: %s", archive.body()).isEqualTo(200);
        var frozen = archive.body().required("listingSnapshot").required("disclosure").required("fields").required(0);
        assertThat(frozen.required("label").asText()).isEqualTo("教材版次");
        assertThat(frozen.required("displayValue").asText()).isEqualTo("第二版");
        var snapshot = archive.body().required("listingSnapshot");
        assertThat(snapshot.required("imageCount").asInt()).isEqualTo(3);
        var archived = snapshot.required("images");
        assertThat(archived.size()).isEqualTo(3);
        for (int index = 0; index < images.size(); index++) {
            assertThat(archived.required(index).required("position").asInt()).isEqualTo(index);
            assertThat(archived.required(index).required("mediaId").asText()).isEqualTo(images.get(index));
            assertThat(archived.required(index).has("url")).isEqualTo(index != 1);
            if (index != 1) {
                var download = HttpRequest.newBuilder(URI.create(archived.required(index).required("url").asText()))
                        .GET().build();
                var downloaded = client.send(download, BodyHandlers.ofByteArray());
                assertThat(downloaded.statusCode()).isEqualTo(200);
                assertThat(downloaded.body()).isEqualTo(PNG);
            }
        }
        var positions = snapshot.required("disclosure").required("fields").required(1).required("photoPositions");
        assertThat(positions.required(0).asInt()).isZero();
        assertThat(positions.required(1).asInt()).isEqualTo(2);
        assertThat(outsider.get(archivePath).status()).isIn(403, 404);
    }

    private String seedImage(Session owner) throws java.security.NoSuchAlgorithmException {
        String id = PublicId.random().value();
        String key = "synthetic-disclosure/" + id;
        String sha256 = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(PNG));
        blobs.put(key, PNG);
        jdbc.update("""
                INSERT INTO media_object(id, tenant_id, owner_id, object_key, dedupe_key, mime_type, byte_size,
                    sha256, magic_sniffed, moderation_state, created_at, upload_purpose)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), ?, ?, 'image/png', ?, ?,
                    'image/png', 'APPROVED', UTC_TIMESTAMP(6), 'CONTENT_IMAGE')
                """, id, owner.tenantId, owner.accountId, key, key, PNG.length, sha256);
        return id;
    }
}
