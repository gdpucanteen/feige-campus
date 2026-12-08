package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** HTTP/MySQL 两列动作矩阵，使用真实目录、内容与关系事实驱动各读取出口。 */
class V2ForumReadActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7611L;
    private static final long OTHER_SCHOOL = 7612L;
    private static final List<BusinessAction> ACTIONS = List.of(
            BusinessAction.FORUM_LIST, BusinessAction.FORUM_HOT, BusinessAction.FORUM_DETAIL,
            BusinessAction.FORUM_COMMENTS_READ, BusinessAction.FORUM_REPLIES_READ,
            BusinessAction.FORUM_SEARCH, BusinessAction.DISCOVERY_SEARCH,
            BusinessAction.DISCOVERY_SUGGEST, BusinessAction.DIRECTORY_SEARCH,
            BusinessAction.FORUM_BOARD_READ, BusinessAction.FORUM_TOPIC_READ,
            BusinessAction.PROFILE_PUBLIC_READ);

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=0")
            .withLabel("feige.forum.owner", "task-11e-read-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379).withLabel("feige.forum.owner", "task-11e-read-action-matrix");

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

    @org.junit.jupiter.api.Test
    void eachActionDescriptorControlsItsHttpReadForVerifiedAndUnverifiedStudents() {
        Session baselineAdmin = registerAndLoginAdmin(SCHOOL);
        TotpCodes baselineCodes = bindTotp(baselineAdmin);
        publish(baselineAdmin, baselineCodes, null, "all read actions allow");
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        Session author = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, baselineAdmin, baselineCodes);
        assertThat(unverified.get("/api/v2/auth/me").body().path("verification").asText()).isEqualTo("UNVERIFIED");
        assertThat(verified.get("/api/v2/auth/me").body().path("verification").asText()).isEqualTo("VERIFIED");

        String marker = "matrixread" + randomHex(6).toLowerCase(java.util.Locale.ROOT);
        String contentId = publishApprovedText(author, baselineAdmin, marker, "PUBLIC");
        String commentsPath = "/api/v2/contents/" + contentId + "/comments";
        Response root = author.post(commentsPath, body().put("body", marker + " root"));
        assertThat(root.status()).as("create persistent comment: %s", root.body()).isEqualTo(201);
        String rootId = root.body().required("id").asText();
        Response reply = unverified.post("/api/v2/comments/" + rootId + "/replies",
                body().put("body", marker + " reply"));
        assertThat(reply.status()).as("create persistent reply: %s", reply.body()).isEqualTo(201);
        seedBoardAndTopic(marker);

        for (BusinessAction action : ACTIONS) {
            assertAllowed(action, unverified, author, contentId, rootId, marker);
            assertAllowed(action, verified, author, contentId, rootId, marker);
        }
        for (BusinessAction action : ACTIONS) {
            Session actionAdmin = registerAndLoginAdmin(SCHOOL);
            TotpCodes actionCodes = bindTotp(actionAdmin);
            publish(actionAdmin, actionCodes, action, "deny " + action.key + " for both reader classes");
            assertDenied(action, unverified, author, contentId, rootId, marker);
            assertDenied(action, verified, author, contentId, rootId, marker);
        }

        Session otherAdmin = registerAndLoginAdmin(OTHER_SCHOOL);
        TotpCodes otherCodes = bindTotp(otherAdmin);
        publish(otherAdmin, otherCodes, null, "other school read actions allow");
        seedSchool(OTHER_SCHOOL, "肥哥示范大学" + OTHER_SCHOOL);
        Session sameAccountInA = registerAndLogin(SCHOOL);
        byte[] accountBytes = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                java.util.UUID.fromString(sameAccountInA.accountId));
        jdbc.update("INSERT INTO tenant_membership(id, tenant_id, account_id, role, tenant_version, status, "
                        + "platform_wide, granted_at, version) VALUES(?, ?, ?, 'STUDENT', 1, 'ACTIVE', 0, ?, 1)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(PublicId.random().value())),
                OTHER_SCHOOL, accountBytes, Timestamp.from(Instant.now()));
        assertThat(sameAccountInA.me().path("tenantId").asText()).isEqualTo(String.valueOf(SCHOOL));
        Response switchedToB = sameAccountInA.post("/api/v2/auth/schools/switch",
                body().put("targetTenantId", String.valueOf(OTHER_SCHOOL)));
        assertThat(switchedToB.status()).as("switch into the persisted B-school membership: %s", switchedToB.body())
                .isEqualTo(200);
        assertThat(switchedToB.body().path("tenantId").asText()).isEqualTo(String.valueOf(OTHER_SCHOOL));
        Session sameAccountInB = new Session(sameAccountInA.phone, sameAccountInA.deviceId,
                switchedToB.body(), OTHER_SCHOOL);
        assertThat(sameAccountInB.me().path("tenantId").asText()).isEqualTo(String.valueOf(OTHER_SCHOOL));
        assertThat(sameAccountInB.accountId).isEqualTo(sameAccountInA.accountId);
        Session authorInB = registerAndLogin(OTHER_SCHOOL);
        assertAnonymousReadRequiresTenant(List.of(
                "/api/v2/feed",
                "/api/v2/contents/" + contentId,
                "/api/v2/contents/" + contentId + "/comments",
                "/api/v2/comments/" + rootId + "/replies",
                "/api/v2/search/contents?q=" + marker,
                "/api/v2/search?q=" + marker,
                "/api/v2/search/hot",
                "/api/v2/users?query=E2E",
                "/api/v2/boards",
                "/api/v2/topics",
                "/api/v2/users/" + author.accountId + "/profile"),
                contentId, rootId, marker, author.accountId);
        Response profileInB = sameAccountInB.get("/api/v2/users/" + authorInB.accountId + "/profile");
        assertThat(profileInB.status())
                .as("same account sees the same configurable action under the other school's ALLOW policy: %s",
                        profileInB.body())
                .isEqualTo(200);
        Response switchedBackToA = sameAccountInB.post("/api/v2/auth/schools/switch",
                body().put("targetTenantId", String.valueOf(SCHOOL)));
        assertThat(switchedBackToA.status()).as("switch back to A: %s", switchedBackToA.body()).isEqualTo(200);
        Session sameAccountBackInA = new Session(sameAccountInA.phone, sameAccountInA.deviceId,
                switchedBackToA.body(), SCHOOL);
        assertThat(sameAccountBackInA.me().path("tenantId").asText()).isEqualTo(String.valueOf(SCHOOL));
        assertDenied(BusinessAction.PROFILE_PUBLIC_READ, sameAccountBackInA, author, contentId, rootId, marker);
    }

    private void publish(Session admin, TotpCodes codes, BusinessAction denied, String reason) {
        String path = "/api/v2/admin/schools/" + admin.tenantId + "/access-policy/workspace";
        Response loaded = admin.get(path);
        assertThat(loaded.status()).as("load school action workspace: %s", loaded.body()).isEqualTo(200);
        JsonNode workspace = loaded.body();
        long version = workspace.required("policyVersion").asLong();
        long draftVersion = workspace.path("draft").path("version").asLong(0);
        ObjectNode actions = body();
        for (BusinessAction action : BusinessAction.values()) {
            if (action.wiring == BusinessAction.Wiring.CONFIGURABLE) {
                String outcome = action == denied ? "DENY" : "ALLOW";
                actions.putObject(action.key).put("unverified", outcome).put("verified", outcome);
            }
        }
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", reason)
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", actions);
        Response saved = admin.post(path, save);
        assertThat(saved.status()).as("save action matrix: %s", saved.body()).isEqualTo(200);
        Response published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", reason).put("otpCode", codes.next()));
        assertThat(published.status()).as("publish action matrix: %s", published.body()).isEqualTo(200);
    }

    private void assertAllowed(BusinessAction action, Session reader, Session author,
                               String contentId, String rootId, String marker) {
        if (action == BusinessAction.DISCOVERY_SUGGEST) {
            assertThat(reader.get("/api/v2/search?q=" + marker).status()).isEqualTo(200);
        }
        Response response = request(action, reader, author, contentId, rootId, marker);
        assertThat(response.status()).as("%s allow: %s", action.key, response.body()).isEqualTo(200);
        JsonNode body = response.body();
        switch (action) {
            case FORUM_LIST, FORUM_HOT, FORUM_SEARCH ->
                    assertThat(body.path("items").toString()).as(action.key).contains(contentId);
            case FORUM_DETAIL -> {
                assertThat(body.path("accessGranted").asBoolean()).isTrue();
                assertThat(body.toString()).contains(marker);
            }
            case FORUM_COMMENTS_READ -> assertThat(body.path("items").toString()).contains(rootId, marker + " root");
            case FORUM_REPLIES_READ -> assertThat(body.path("items").toString()).contains(marker + " reply");
            case DISCOVERY_SEARCH -> assertThat(body.path("contents").path("items").toString()).contains(contentId);
            case DISCOVERY_SUGGEST -> assertThat(body.path("items").toString()).contains(marker);
            case DIRECTORY_SEARCH -> assertThat(body.path("items").toString()).contains(author.accountId);
            case FORUM_BOARD_READ -> assertThat(body.path("items").toString()).contains(marker + " board");
            case FORUM_TOPIC_READ -> assertThat(body.path("items").toString()).contains(marker + " topic");
            case PROFILE_PUBLIC_READ -> assertThat(body.path("userId").asText()).isEqualTo(author.accountId);
            default -> throw new AssertionError("unmapped action " + action.key);
        }
    }

    private void assertDenied(BusinessAction action, Session reader, Session author,
                              String contentId, String rootId, String marker) {
        Response response = request(action, reader, author, contentId, rootId, marker);
        assertThat(response.status()).as("%s denied: %s", action.key, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action.key);
        assertThat(response.body().toString()).doesNotContain(contentId, rootId, marker, author.accountId);
    }

    private void assertAnonymousReadRequiresTenant(List<String> paths, String contentId, String rootId,
                                                  String marker, String authorId) {
        for (String path : paths) {
            Response response = get(path, null);
            assertThat(response.status()).as("anonymous request follows bearerAuth contract %s: %s",
                    path, response.body()).isEqualTo(401);
            assertThat(response.body().toString()).as("anonymous error does not expose read targets %s", path)
                    .doesNotContain(contentId, rootId, marker, authorId);
        }
    }

    private Response request(BusinessAction action, Session reader, Session author,
                             String contentId, String rootId, String marker) {
        return switch (action) {
            case FORUM_LIST -> reader.get("/api/v2/feed");
            case FORUM_HOT -> reader.get("/api/v2/feed?tab=HOT");
            case FORUM_DETAIL -> reader.get("/api/v2/contents/" + contentId);
            case FORUM_COMMENTS_READ -> reader.get("/api/v2/contents/" + contentId + "/comments");
            case FORUM_REPLIES_READ -> reader.get("/api/v2/comments/" + rootId + "/replies");
            case FORUM_SEARCH -> reader.get("/api/v2/search/contents?q=" + marker);
            case DISCOVERY_SEARCH -> reader.get("/api/v2/search?q=" + marker);
            case DISCOVERY_SUGGEST -> reader.get("/api/v2/search/hot");
            case DIRECTORY_SEARCH -> reader.get("/api/v2/users?query=E2E");
            case FORUM_BOARD_READ -> reader.get("/api/v2/boards");
            case FORUM_TOPIC_READ -> reader.get("/api/v2/topics");
            case PROFILE_PUBLIC_READ -> reader.get("/api/v2/users/" + author.accountId + "/profile");
            default -> throw new AssertionError("unmapped action " + action.key);
        };
    }

    private void seedBoardAndTopic(String marker) {
        PublicId boardId = PublicId.random();
        PublicId topicId = PublicId.random();
        jdbc.update("INSERT INTO board(id, tenant_id, code, name, kind, verified_only, sort_order, active, version) "
                        + "VALUES(?, ?, ?, ?, 'NORMAL', 0, 0, 1, 1)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(boardId.value())),
                SCHOOL, marker + "b", marker + " board");
        jdbc.update("INSERT INTO topic(id, tenant_id, name, state, created_at) VALUES(?, ?, ?, 'ACTIVE', ?)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(topicId.value())),
                SCHOOL, marker + " topic", java.sql.Timestamp.from(Instant.now()));
    }
}
