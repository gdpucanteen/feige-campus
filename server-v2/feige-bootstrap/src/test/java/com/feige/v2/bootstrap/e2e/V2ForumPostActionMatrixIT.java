package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.infrastructure.storage.S3BlobStorageAdapter;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 即时及预约发布动作的真实 HTTP、媒体流与 MySQL 持久事实矩阵。 */
class V2ForumPostActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7621L;
    private static final List<BusinessAction> POST_ACTIONS = List.of(
            BusinessAction.FORUM_POST_NORMAL,
            BusinessAction.FORUM_POST_ATTACHMENT,
            BusinessAction.FORUM_POST_HELP,
            BusinessAction.FORUM_POST_VENT,
            BusinessAction.FORUM_POST_ANONYMOUS,
            BusinessAction.FORUM_POST_POLL,
            BusinessAction.FORUM_POST_PARTY,
            BusinessAction.FORUM_POST_LOST_FOUND,
            BusinessAction.FORUM_POST_REPOST,
            BusinessAction.FORUM_POST_SCHEDULE);

    @org.springframework.beans.factory.annotation.Autowired
    private S3BlobStorageAdapter storage;

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("minio/minio:RELEASE.2025-09-07T16-13-09Z")
            .withCommand("server /data").withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/live"))
            .withLabel("feige.forum.owner", "task-11f-post-action-matrix");
    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11f-post-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11f-post-action-matrix");
    @Container
    static final GenericContainer<?> CLAMAV = new GenericContainer<>("clamav/clamav:1.4")
            .withExposedPorts(3310).waitingFor(Wait.forListeningPort())
            .withLabel("feige.forum.owner", "task-11f-post-action-matrix");

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MINIO, MYSQL, REDIS, CLAMAV).join();
        registerMiddleware(props, Map.of("feige.v2.storage.enabled", true, "feige.v2.storage.bucket", "forum-media",
                "feige.v2.storage.access-key", "minioadmin", "feige.v2.storage.secret-key", "minioadmin",
                "feige.v2.security.anon.persona-secret", "task-11f-test-persona-secret-with-at-least-32-bytes"));
        props.add("feige.v2.storage.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        props.add("feige.v2.virus-scan.enabled", () -> true);
        props.add("feige.v2.virus-scan.host", CLAMAV::getHost);
        props.add("feige.v2.virus-scan.port", CLAMAV::getFirstMappedPort);
        props.add("feige.v2.virus-scan.connect-timeout", () -> "PT2S");
        props.add("feige.v2.virus-scan.read-timeout", () -> "PT10S");
        props.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8");
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Test
    void eachPostActionControlsItsHttpWriteForVerifiedAndUnverifiedStudents() throws Exception {
        storage.ensureBucket();
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        publishPolicy(admin, codes, null, "ALLOW", "ALLOW");

        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        assertThat(unverified.me().path("verification").asText()).isEqualTo("UNVERIFIED");
        assertThat(verified.me().path("verification").asText()).isEqualTo("VERIFIED");

        String marker = "matrixpost" + randomHex(6).toLowerCase(java.util.Locale.ROOT);
        String sourceId = publishApprovedText(unverified, admin, marker + " source", "PUBLIC");
        String unverifiedMedia = uploadAndApproveForumImage(unverified, admin, marker + "-u.png");
        String verifiedMedia = uploadAndApproveForumImage(verified, admin, marker + "-v.png");

        for (BusinessAction action : POST_ACTIONS) {
            publishPolicyWithFreshAdmin(null, "ALLOW", "ALLOW");
            assertAllowed(action, unverified, unverifiedMedia, sourceId, marker + "-u");
            assertAllowed(action, verified, verifiedMedia, sourceId, marker + "-v");

            publishPolicyWithFreshAdmin(action, "DENY", "ALLOW");
            assertDenied(action, unverified, unverifiedMedia, sourceId, marker + "-u");
            assertAllowed(action, verified, verifiedMedia, sourceId, marker + "-v-allowed");

            publishPolicyWithFreshAdmin(action, "ALLOW", "DENY");
            assertAllowed(action, unverified, unverifiedMedia, sourceId, marker + "-u-allowed");
            assertDenied(action, verified, verifiedMedia, sourceId, marker + "-v");
        }
    }

    private void publishPolicyWithFreshAdmin(BusinessAction denied, String unverifiedOutcome, String verifiedOutcome) {
        Session admin = registerAndLoginAdmin(SCHOOL);
        publishPolicy(admin, bindTotp(admin), denied, unverifiedOutcome, verifiedOutcome);
    }

    private void publishPolicy(Session admin, TotpCodes codes, BusinessAction denied,
                               String unverifiedOutcome, String verifiedOutcome) {
        String path = "/api/v2/admin/schools/" + admin.tenantId + "/access-policy/workspace";
        Response loaded = admin.get(path);
        assertThat(loaded.status()).as("load school action workspace: %s", loaded.body()).isEqualTo(200);
        long policyVersion = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        ObjectNode actions = body();
        for (BusinessAction action : BusinessAction.values()) {
            if (action.wiring == BusinessAction.Wiring.CONFIGURABLE) {
                ObjectNode outcomes = actions.putObject(action.key);
                outcomes.put("unverified", action == denied ? unverifiedOutcome : "ALLOW");
                outcomes.put("verified", action == denied ? verifiedOutcome : "ALLOW");
            }
        }
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", policyVersion)
                .put("expectedDraftVersion", draftVersion).put("reason", "Task11f " + (denied == null ? "baseline" : denied.key))
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", actions);
        Response saved = admin.post(path, save);
        assertThat(saved.status()).as("save action matrix: %s", saved.body()).isEqualTo(200);
        Response published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", policyVersion)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", "Task11f publish") .put("otpCode", codes.next()));
        assertThat(published.status()).as("publish action matrix: %s", published.body()).isEqualTo(200);
        Response effective = admin.get(path);
        assertThat(effective.status()).as("read effective published workspace: %s", effective.body()).isEqualTo(200);
        long publishedVersion = published.body().required("policyVersion").asLong();
        assertThat(effective.body().path("policyVersion").asLong()).isEqualTo(publishedVersion);
        assertThat(effective.body().path("current").path("version").asLong()).isEqualTo(publishedVersion);
        JsonNode effectiveRows = effective.body().path("actions");
        assertThat(effectiveRows.size()).as("effective workspace includes every action row: %s", effective.body())
                .isEqualTo(BusinessAction.values().length);
        for (BusinessAction action : BusinessAction.values()) {
            if (action.wiring != BusinessAction.Wiring.CONFIGURABLE) continue;
            JsonNode effectiveRule = null;
            int matchingRows = 0;
            for (JsonNode row : effectiveRows) {
                if (action.key.equals(row.path("key").asText())) {
                    effectiveRule = row;
                    matchingRows++;
                }
            }
            assertThat(matchingRows).as("exactly one effective row for %s", action.key).isEqualTo(1);
            assertThat(effectiveRule.path("unverified").path("outcome").asText())
                    .as("effective unverified policy for %s", action.key)
                    .isEqualTo(expectedOutcome(action, denied, unverifiedOutcome));
            assertThat(effectiveRule.path("verified").path("outcome").asText())
                    .as("effective verified policy for %s", action.key)
                    .isEqualTo(expectedOutcome(action, denied, verifiedOutcome));
        }
    }

    private String expectedOutcome(BusinessAction action, BusinessAction denied, String deniedOutcome) {
        return action == denied && "DENY".equals(deniedOutcome) ? "DENIED" : "CONTINUE";
    }

    private void assertAllowed(BusinessAction action, Session author, String mediaId, String sourceId, String marker) {
        ObjectNode command = commandFor(action, mediaId, sourceId, marker);
        Response created = author.post("/api/v2/contents" + (action == BusinessAction.FORUM_POST_REPOST
                ? "/" + sourceId + "/repost" : ""), command);
        assertThat(created.status()).as("%s ALLOW create: %s", action.key, created.body()).isEqualTo(201);
        String contentId = created.body().required("id").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content WHERE id=UUID_TO_BIN(?) AND tenant_id=?",
                Integer.class, contentId, SCHOOL)).isEqualTo(1);
        if (action == BusinessAction.FORUM_POST_ATTACHMENT) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_media WHERE content_id=UUID_TO_BIN(?) AND media_id=UUID_TO_BIN(?)",
                    Integer.class, contentId, mediaId)).isEqualTo(1);
        }
        if (action == BusinessAction.FORUM_POST_POLL) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_option WHERE content_id=UUID_TO_BIN(?)",
                    Integer.class, contentId)).isEqualTo(2);
        }
        if (action == BusinessAction.FORUM_POST_PARTY) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party WHERE content_id=UUID_TO_BIN(?) AND capacity=4",
                    Integer.class, contentId)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE content_id=UUID_TO_BIN(?)",
                    Integer.class, contentId)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE content_id=UUID_TO_BIN(?)",
                    Integer.class, contentId)).isZero();
        }
        if (action == BusinessAction.FORUM_POST_LOST_FOUND) {
            assertThat(jdbc.queryForObject("SELECT lost_found_orientation FROM content WHERE id=UUID_TO_BIN(?)",
                    String.class, contentId)).isEqualTo("FOUND");
        }
        if (action == BusinessAction.FORUM_POST_SCHEDULE) {
            java.time.LocalDateTime scheduledAt = jdbc.queryForObject(
                    "SELECT scheduled_at FROM content WHERE id=UUID_TO_BIN(?)", java.time.LocalDateTime.class,
                    contentId);
            assertThat(scheduledAt).as("scheduled publication is persisted for %s", contentId).isNotNull();
            assertThat(scheduledAt.toInstant(java.time.ZoneOffset.UTC)).isAfter(Instant.now());
        }
        if (action == BusinessAction.FORUM_POST_REPOST) {
            assertThat(created.body().path("repostOf").asText()).isEqualTo(sourceId);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content WHERE id=UUID_TO_BIN(?) AND repost_of=UUID_TO_BIN(?)",
                    Integer.class, contentId, sourceId)).isEqualTo(1);
        }
        Response detail = author.get("/api/v2/contents/" + contentId);
        assertThat(detail.status()).as("authorized detail read for %s: %s", action.key, detail.body()).isEqualTo(200);
        assertThat(detail.body().path("id").asText()).isEqualTo(contentId);
        assertThat(detail.body().path("kind").asText()).as("persisted detail kind for %s", action.key)
                .isEqualTo(expectedKind(action));
        if (action == BusinessAction.FORUM_POST_ANONYMOUS) {
            assertThat(detail.body().toString()).doesNotContain(author.accountId);
            assertThat(detail.body().path("author").path("anonymous").asBoolean()).isTrue();
            assertThat(detail.body().path("author").path("masked").asBoolean()).isTrue();
            assertThat(detail.body().path("author").path("authorId").asText()).isNotEqualTo(author.accountId);
            assertThat(jdbc.queryForObject("SELECT anonymous FROM content WHERE id=UUID_TO_BIN(?)", Integer.class,
                    contentId)).isEqualTo(1);
        }
    }

    private void assertDenied(BusinessAction action, Session author, String mediaId, String sourceId, String marker) {
        Map<String, Integer> before = domainFactCounts();
        Response rejected = author.post("/api/v2/contents" + (action == BusinessAction.FORUM_POST_REPOST
                ? "/" + sourceId + "/repost" : ""), commandFor(action, mediaId, sourceId, marker));
        assertThat(rejected.status()).as("%s DENY: %s", action.key, rejected.body()).isEqualTo(403);
        assertThat(rejected.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(rejected.body().path("details").path("action").asText()).isEqualTo(action.key);
        assertThat(rejected.body().toString()).doesNotContain(marker, mediaId, sourceId, author.accountId);
        assertThat(domainFactCounts()).as("no content, media link, poll, party, lost/found, repost or notification facts on %s denial", action.key)
                .isEqualTo(before);
    }

    private ObjectNode commandFor(BusinessAction action, String mediaId, String sourceId, String marker) {
        if (action == BusinessAction.FORUM_POST_REPOST) {
            return body().put("rootContentId", sourceId).put("comment", marker + " repost note").put("visibility", "PUBLIC");
        }
        String kind = switch (action) {
            case FORUM_POST_HELP -> "QUESTION";
            case FORUM_POST_VENT -> "VENT";
            case FORUM_POST_POLL -> "POLL";
            case FORUM_POST_PARTY -> "PARTY";
            case FORUM_POST_LOST_FOUND -> "LOST_AND_FOUND";
            case FORUM_POST_ATTACHMENT -> "PHOTO";
            default -> "POST";
        };
        ObjectNode command = body().put("kind", kind).put("body", marker + " " + action.key).put("visibility", "PUBLIC");
        if (action == BusinessAction.FORUM_POST_SCHEDULE) {
            command.put("scheduledAt", Instant.now().plusSeconds(86_400).toString());
        }
        if (action == BusinessAction.FORUM_POST_ANONYMOUS) command.put("anonymous", true);
        if (action == BusinessAction.FORUM_POST_ATTACHMENT) command.putArray("mediaIds").add(mediaId);
        if (action == BusinessAction.FORUM_POST_POLL) command.putArray("pollOptions").add("Option A").add("Option B");
        if (action == BusinessAction.FORUM_POST_PARTY) {
            Instant start = Instant.now().plusSeconds(3600);
            command.putObject("party").put("partyAt", start.toString()).put("signupDeadlineAt", start.minusSeconds(600).toString())
                    .put("location", "图书馆南门").put("capacity", 4);
        }
        if (action == BusinessAction.FORUM_POST_LOST_FOUND) {
            command.putObject("lostAndFound").put("orientation", "FOUND").put("itemCategory", "校园卡")
                    .put("occurredAt", Instant.now().minusSeconds(3600).toString());
        }
        return command;
    }

    private String expectedKind(BusinessAction action) {
        return switch (action) {
            case FORUM_POST_HELP -> "QUESTION";
            case FORUM_POST_VENT -> "VENT";
            case FORUM_POST_POLL -> "POLL";
            case FORUM_POST_PARTY -> "PARTY";
            case FORUM_POST_LOST_FOUND -> "LOST_AND_FOUND";
            case FORUM_POST_ATTACHMENT -> "PHOTO";
            case FORUM_POST_REPOST -> "REPOST";
            default -> "POST";
        };
    }

    private String uploadAndApproveForumImage(Session owner, Session admin, String fileName) throws Exception {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(2, 2,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        int color = fileName.hashCode() & 0x00ffffff;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, color ^ (x * 0x00010101) ^ (y * 0x00010001));
            }
        }
        ByteArrayOutputStream pngBytes = new ByteArrayOutputStream();
        assertThat(javax.imageio.ImageIO.write(image, "png", pngBytes)).isTrue();
        byte[] png = pngBytes.toByteArray();
        String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png));
        ObjectNode request = body().put("fileName", fileName).put("mimeType", "image/png").put("sizeBytes", png.length)
                .put("checksumSha256", checksum).put("purpose", "FORUM_IMAGE");
        Response prepared = owner.post("/api/v2/media", request);
        assertThat(prepared.status()).as("sign real forum media upload: %s", prepared.body()).isEqualTo(201);
        String mediaId = prepared.body().required("id").asText();
        HttpRequest upload = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort
                        + "/api/v2/media/" + mediaId + "/bytes"))
                .header("Authorization", "Bearer " + owner.accessToken)
                .header("X-Client-Version", CLIENT_VERSION)
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(png)).build();
        HttpResponse<String> stored = client.send(upload, HttpResponse.BodyHandlers.ofString());
        assertThat(stored.statusCode()).as("put media bytes to MinIO: %s", stored.body()).isEqualTo(200);
        Response completed = owner.post("/api/v2/media/" + mediaId + "/complete", body());
        assertThat(completed.status()).as("complete uploaded media: %s", completed.body()).isEqualTo(200);
        assertThat(completed.body().path("state").asText()).isEqualTo("UPLOADED");
        assertThat(completed.body().path("moderationVerdict").asText()).isEqualTo("PENDING");
        Response approved = admin.post("/api/v2/admin/media/" + mediaId + "/moderation",
                body().put("decision", "APPROVE").put("reason", "Task11f 有效图片审核通过"));
        assertThat(approved.status()).as("manual media moderation: %s", approved.body()).isEqualTo(200);
        assertThat(approved.body().path("moderationState").asText()).isEqualTo("APPROVED");
        assertThat(owner.get("/api/v2/media/" + mediaId + "/status").body().path("state").asText())
                .isEqualTo("AVAILABLE");
        return mediaId;
    }

    private Map<String, Integer> domainFactCounts() {
        return Map.of(
                "content", jdbc.queryForObject("SELECT COUNT(*) FROM content WHERE tenant_id=?", Integer.class, SCHOOL),
                "content_media", jdbc.queryForObject("SELECT COUNT(*) FROM content_media WHERE tenant_id=?", Integer.class, SCHOOL),
                "poll_options", jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_option WHERE tenant_id=?", Integer.class, SCHOOL),
                "party", jdbc.queryForObject("SELECT COUNT(*) FROM content_party WHERE tenant_id=?", Integer.class, SCHOOL),
                "party_members", jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=?", Integer.class, SCHOOL),
                "notifications", jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL),
                "content_mirrors", jdbc.queryForObject("SELECT COUNT(*) FROM content_notification_mirror WHERE tenant_id=?", Integer.class, SCHOOL),
                "outbox", jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=?", Integer.class, SCHOOL));
    }
}
