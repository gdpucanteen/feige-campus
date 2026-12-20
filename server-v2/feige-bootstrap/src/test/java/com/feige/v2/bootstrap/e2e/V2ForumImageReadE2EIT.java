package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import com.feige.v2.infrastructure.storage.S3BlobStorageAdapter;
import com.feige.v2.infrastructure.search.MySqlMirrorSearchIndexAdapter;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.media.MediaType;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.MediaObjectRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;

class V2ForumImageReadE2EIT extends V2EndToEndFixture {
    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("minio/minio:RELEASE.2025-09-07T16-13-09Z")
            .withCommand("server /data").withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/live"));
    @Container
    static final MySQLContainer<?> MYSQL = com.feige.v2.testutil.V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MINIO, MYSQL, REDIS).join();
        registerMiddleware(props, Map.of("feige.v2.storage.enabled", true, "feige.v2.storage.bucket", "forum-media",
                "feige.v2.storage.access-key", "minioadmin", "feige.v2.storage.secret-key", "minioadmin"));
        props.add("feige.v2.notification.websocket.enabled", () -> true);
        props.add("feige.v2.storage.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        props.add("spring.datasource.url", () -> MYSQL.getJdbcUrl() + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Autowired BlobStorageGateway storage;
    @Autowired SearchIndexPort searchIndex;
    @Autowired MediaObjectRepository media;
    @Autowired org.springframework.core.env.ConfigurableEnvironment environment;
    @Autowired com.feige.v2.platform.port.OutboxRepository outbox;
    @Autowired com.feige.v2.bootstrap.event.SocialNotificationEventHandler notifyHandler;

    @Test
    void delayedFollowNotificationOnOpenSocketUsesCurrentProfileAccess() throws Exception {
        long school = 7406;
        var reader = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        var codes = bindTotp(admin);
        var frames = new java.util.concurrent.LinkedBlockingQueue<String>();
        var socket = client.newWebSocketBuilder().subprotocols(reader.accessToken)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"), new java.net.http.WebSocket.Listener() {
                    private final StringBuilder fragments = new StringBuilder();
                    public java.util.concurrent.CompletionStage<?> onText(java.net.http.WebSocket ws, CharSequence data, boolean last) {
                        fragments.append(data);
                        if (last) { frames.add(fragments.toString()); fragments.setLength(0); }
                        ws.request(1);
                        return null;
                    }
                }).get(10, java.util.concurrent.TimeUnit.SECONDS);
        try {
            for (int round = 0; round < 3; round++) {
                var follower = registerAndLogin(school);
                var followed = follower.post("/api/v2/follows", body().put("targetUserId", reader.accountId).put("follow", true));
                assertThat(followed.status()).as("%s", followed.body()).isEqualTo(200);
                String eventId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?) AND kind='FOLLOW'",
                        String.class, school, reader.accountId, follower.accountId);
                var event = outbox.findByEventId(eventId).orElseThrow();
                if (round > 0) {
                    String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
                    var workspace = admin.get(path).body();
                    long version = workspace.required("policyVersion").asLong();
                    var save = body().put("operation", "SAVE").put("expectedVersion", version)
                            .put("expectedDraftVersion", workspace.path("draft").path("version").asLong(0))
                            .put("mode", "OFF").put("studentVerificationEnabled", true).put("reason", "读者名片权限");
                    save.putObject("actions").putObject("profile.public.read").put("unverified", round == 1 ? "DENY" : "ALLOW").put("verified", "ALLOW");
                    var saved = admin.post(path, save);
                    assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
                    var published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                            .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                            .put("reason", "生效").put("otpCode", codes.next()));
                    assertThat(published.status()).as("%s", published.body()).isEqualTo(200);
                }
                var stored = event.envelope();
                var received = com.feige.v2.contracts.event.DomainEventEnvelope.of(stored.kind(), stored.eventId(),
                        stored.aggregateId(), stored.tenantId(), stored.occurredAt(), stored.traceId(), json.valueToTree(stored.payload()));
                String outcome = notifyHandler.handleNotificationIssued(received);
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
                tools.jackson.databind.JsonNode message;
                do {
                    String frame = frames.poll(Math.max(0, deadline - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS);
                    assertThat(frame).as("notification frame %s", outcome).isNotNull();
                    message = json.readTree(frame).path("message");
                } while (!message.has("notificationId"));
                assertThat(outcome).endsWith(message.required("notificationId").asText());
                assertThat(message.required("masked").asBoolean()).as("round %s", round).isEqualTo(round == 1);
                if (round == 1) {
                    assertThat(message.required("title").asText()).isEqualTo(com.feige.v2.contracts.access.AccessDecision.MASKED_EXCERPT);
                    assertThat(message.toString()).doesNotContain(follower.accountId);
                }
            }
        } finally { socket.abort(); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = com.feige.v2.contracts.access.BusinessAction.class, names = {
            "FORUM_LIST", "FORUM_HOT", "FORUM_DETAIL", "FORUM_COMMENTS_READ", "FORUM_REPLIES_READ", "FORUM_SEARCH",
            "DISCOVERY_SEARCH", "DISCOVERY_SUGGEST", "DIRECTORY_SEARCH", "FORUM_BOARD_READ", "FORUM_TOPIC_READ",
            "PROFILE_PUBLIC_READ", "FORUM_PARTY_JOIN"})
    void oneSchoolActionAppliesAtItsHttpEntry(com.feige.v2.contracts.access.BusinessAction action) {
        long school = 7500 + action.ordinal();
        var student = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var current = admin.get(path).body().required("policyVersion").asLong();
        var save = body().put("operation", "SAVE").put("expectedVersion", current).put("expectedDraftVersion", 0)
                .put("reason", "本校单项验收").put("mode", "OFF").put("studentVerificationEnabled", true);
        save.putObject("actions").putObject(action.key).put("unverified", "DENY").put("verified", "ALLOW");
        var saved = admin.post(path, save);
        assertThat(saved.status()).as("%s %s", action.key, saved.body()).isEqualTo(200);
        java.util.function.Supplier<Response> entry = switch (action) {
            case FORUM_LIST -> () -> student.get("/api/v2/feed");
            case FORUM_HOT -> () -> student.get("/api/v2/feed?tab=HOT");
            case FORUM_SEARCH -> () -> student.get("/api/v2/search/contents?q=Book");
            case DISCOVERY_SEARCH -> () -> student.get("/api/v2/search?q=Book");
            case DISCOVERY_SUGGEST -> () -> student.get("/api/v2/search/hot");
            case DIRECTORY_SEARCH -> () -> student.get("/api/v2/users?query=Book");
            case FORUM_BOARD_READ -> () -> student.get("/api/v2/boards");
            case FORUM_TOPIC_READ -> () -> student.get("/api/v2/topics");
            case PROFILE_PUBLIC_READ -> () -> student.get("/api/v2/users/" + admin.accountId + "/profile");
            case FORUM_DETAIL, FORUM_COMMENTS_READ, FORUM_REPLIES_READ -> {
                var post = student.publishText("共享书目");
                approveAsAdmin(admin, post, "公开讨论");
                String comments = "/api/v2/contents/" + post + "/comments";
                var root = student.post(comments, body().put("body", "书目回复"));
                assertThat(root.status()).as("%s", root.body()).isEqualTo(201);
                yield switch (action) {
                    case FORUM_DETAIL -> () -> student.get("/api/v2/contents/" + post);
                    case FORUM_COMMENTS_READ -> () -> student.get(comments);
                    default -> () -> student.get("/api/v2/comments/" + root.body().required("id").asText() + "/replies");
                };
            }
            case FORUM_PARTY_JOIN -> {
                var organiser = registerAndLogin(school);
                var post = body().put("kind", "PARTY").put("body", "读书会");
                post.putObject("party").put("partyAt", Instant.now().plusSeconds(7200).toString())
                        .put("location", "图书馆").put("capacity", 8);
                var created = organiser.post("/api/v2/contents", post);
                assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
                var id = created.body().required("id").asText();
                approveAsAdmin(admin, id, "读书会通过");
                yield () -> student.post("/api/v2/contents/" + id + "/party/join", body());
            }
            default -> throw new AssertionError(action);
        };
        var before = entry.get();
        assertThat(before.ok()).as("%s %s", action.key, before.body()).isTrue();
        var publish = body().put("operation", "PUBLISH").put("reason", "生效").put("expectedVersion", current)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("otpCode", bindTotp(admin).next());
        assertThat(admin.post(path, publish).status()).isEqualTo(200);
        var after = entry.get();
        assertThat(after.status()).as("%s %s", action.key, after.body()).isEqualTo(403);
        assertThat(after.body().required("details").required("action").asText()).isEqualTo(action.key);
    }

    @Test
    void directoryAndPublicCardsHonorBlocksInEitherDirection() {
        long school = 7404;
        var a = registerAndLogin(school);
        var b = registerAndLogin(school);
        String prefix = "Card" + randomHex(5);
        for (var account : java.util.List.of(a,b)) {
            jdbc.update("UPDATE account SET display_name=? WHERE id=uuid_to_bin(?)", prefix + account.accountId.substring(25), account.accountId);
        }
        String query = "/api/v2/users?query=" + prefix;
        assertThat(a.get(query).body().required("items").size()).isEqualTo(1);
        assertThat(a.get("/api/v2/users/" + b.accountId + "/profile").status()).isEqualTo(200);
        assertThat(b.post("/api/v2/users/blocks", body().put("targetUserId", a.accountId).put("blocked", true)).status()).isEqualTo(200);
        assertThat(a.get(query).body().required("items").size()).isZero();
        assertThat(b.get(query).body().required("items").size()).isZero();
        assertThat(a.get("/api/v2/users/" + b.accountId + "/profile").status()).isEqualTo(404);
        assertThat(b.get("/api/v2/users/" + a.accountId + "/profile").status()).isEqualTo(404);
        assertThat(b.get("/api/v2/users/" + b.accountId + "/profile").status()).isEqualTo(200);
    }

    @Test
    void aggregateSearchPaginatesOnlyDiscoverableAccounts() {
        long school = 7405;
        var reader = registerAndLogin(school);
        var hidden = registerAndLogin(school);
        var blocked = registerAndLogin(school);
        var visible = registerAndLogin(school);
        String prefix = "Find" + randomHex(5);
        for (var account : java.util.List.of(hidden, blocked, visible)) {
            jdbc.update("UPDATE account SET display_name=? WHERE id=uuid_to_bin(?)",
                    prefix + account.accountId.substring(25), account.accountId);
        }
        assertThat(hidden.put("/api/v2/profile-privacy", body().put("allowSearchIndexing", false)).status()).isEqualTo(200);
        assertThat(blocked.post("/api/v2/users/blocks", body().put("targetUserId", reader.accountId)
                .put("blocked", true)).status()).isEqualTo(200);
        var page = reader.get("/api/v2/search?q=" + prefix + "&limit=1");
        assertThat(page.status()).as("%s", page.body()).isEqualTo(200);
        var users = page.body().required("users");
        assertThat(users.required("hasMore").asBoolean()).isFalse();
        assertThat(users.required("items").size()).isOne();
        assertThat(users.required("items").get(0).required("userId").asText()).isEqualTo(visible.accountId);
    }

    @Test
    void sameImageUrlIsCheckedAgainWhenTheSchoolChangesReaderAccess() throws Exception {
        long school = 7403;
        var owner = registerAndLogin(school);
        var reader = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        var codes = bindTotp(admin);
        changeAccessPolicy(admin, school, "OFF", "允许学生申请认证", codes);
        submitAndApproveVerification(owner, admin, codes);

        ((S3BlobStorageAdapter) storage).ensureBucket();
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/lLsAAAAASUVORK5CYII=");
        var id = PublicId.random();
        String key = "approved/" + id.value();
        storage.put(key, png);
        var now = Instant.now();
        assertThat(media.insert(MediaObject.fresh(id, school, PublicId.parse(owner.accountId), key,
                MediaType.IMAGE_PNG, png.length, java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(png)), now).approved(now))).isTrue();
        String path = "/api/v2/media/" + id.value() + "/content";
        assertThat(read(owner, path).body()).isEqualTo(png);
        assertThat(read(reader, path).statusCode()).isEqualTo(403);

        var post = body().put("kind", "PHOTO").put("body", "图片当前权限验收").put("visibility", "PUBLIC");
        post.putArray("mediaIds").add(id.value());
        var created = owner.post("/api/v2/contents", post);
        assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
        String postId = created.body().required("id").asText();
        if (!"PUBLISHED".equals(created.body().path("state").asText())) approveAsAdmin(admin, postId, "公开照片");
        assertThat(reader.get("/api/v2/media/" + id.value() + "/download-url").body().required("url").asText()).isEqualTo(path);
        var allowed = read(reader, path);
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("Cache-Control")).contains("private, no-store");
        assertThat(allowed.body()).isEqualTo(png);
        try (var replica = readerReplica()) {
            int port = replica.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            assertThat(read(reader, path, port).body()).isEqualTo(png);
            changeAccessPolicy(admin, school, "VERIFIED_ONLY", "仅认证读者可看已认证作者", codes);
            assertThat(read(reader, path, port).statusCode()).isEqualTo(403);
            assertThat(read(owner, path, port).body()).isEqualTo(png);
        }
        var restricted = read(reader, path);
        assertThat(restricted.statusCode()).isEqualTo(403);
        assertThat(restricted.headers().firstValue("Content-Type").orElse("")).contains("json");
        assertThat(read(owner, path).body()).isEqualTo(png);
    }

    @Test
    void oldPresignedImageUrlRemainsReadableAfterForumDetailIsDenied() throws Exception {
        long school = 7410;
        var owner = registerAndLogin(school);
        var reader = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        var codes = bindTotp(admin);
        changeAccessPolicy(admin, school, "VERIFIED_ONLY", "开启直链轮换测试认证", codes);
        submitAndApproveVerification(owner, admin, codes);
        ((S3BlobStorageAdapter) storage).ensureBucket();
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/lLsAAAAASUVORK5CYII=");
        var id = PublicId.random();
        String key = "approved/old-direct-url/" + id.value();
        storage.put(key, png);
        var now = Instant.now();
        assertThat(media.insert(MediaObject.fresh(id, school, PublicId.parse(owner.accountId), key,
                MediaType.IMAGE_PNG, png.length, java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(png)), now).approved(now))).isTrue();
        var postBody = body().put("kind", "PHOTO").put("body", "撤权后旧 S3 直链").put("visibility", "PUBLIC");
        postBody.putArray("mediaIds").add(id.value());
        var post = owner.post("/api/v2/contents", postBody);
        assertThat(post.status()).as("%s", post.body()).isEqualTo(201);
        if (!"PUBLISHED".equals(post.body().path("state").asText())) {
            approveAsAdmin(admin, post.body().required("id").asText(), "直链回归图片");
        }
        String oldAccessKey = "forum-old-" + randomHex(5);
        String oldSecretKey = "old-secret-" + randomHex(12);
        String newAccessKey = "forum-new-" + randomHex(5);
        String newSecretKey = "new-secret-" + randomHex(12);
        configureMinioUser(oldAccessKey, oldSecretKey, "readwrite");
        configureMinioUser(newAccessKey, newSecretKey, "readwrite");
        String endpoint = "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
        var oldSigner = new S3BlobStorageAdapter(new com.feige.v2.infrastructure.http.JdkHttpTransport(
                java.time.Duration.ofSeconds(3), false), endpoint, "us-east-1", "forum-media",
                oldAccessKey, oldSecretKey, java.time.Duration.ofSeconds(3), java.time.Duration.ofSeconds(5),
                com.feige.v2.kernel.time.TimeProvider.system(),
                com.feige.v2.infrastructure.observability.AdapterMetrics.noop());
        var url = oldSigner.sign(key, Instant.now().plusSeconds(600), "before-rotation").url();
        var beforePolicyChange = client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(beforePolicyChange.statusCode()).isEqualTo(200);
        assertThat(beforePolicyChange.body()).isEqualTo(png);

        publishRules(school, admin, codes, Map.of("forum.detail", "DENY"), Map.of("forum.detail", "ALLOW"));
        assertThat(reader.get("/api/v2/contents/" + post.body().required("id").asText()).status()).isEqualTo(403);
        assertThat(read(reader, "/api/v2/media/" + id.value() + "/content").statusCode()).isEqualTo(403);

        var oldDirectReadAfterPolicyChange = client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(oldDirectReadAfterPolicyChange.statusCode()).as("旧 S3 链路的实际状态应留作轮换前基线").isEqualTo(200);
        assertThat(oldDirectReadAfterPolicyChange.body()).isEqualTo(png);

        configureMinioUserStatus(oldAccessKey, "disable");
        var revokedDirectRead = client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(revokedDirectRead.statusCode()).as("一次性凭据轮换后旧 S3 预签名 URL 必须被 MinIO 拒绝").isNotEqualTo(200);
        assertThat(revokedDirectRead.body()).as("对象拒绝响应不得返回图片字节").isNotEqualTo(png);
        assertThat(new String(revokedDirectRead.body(), java.nio.charset.StandardCharsets.UTF_8))
                .contains("InvalidAccessKeyId");

        try (var rotatedReplica = readerReplica(newAccessKey, newSecretKey)) {
            int rotatedPort = rotatedReplica.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            var returnedUrl = owner.get("/api/v2/media/" + id.value() + "/download-url");
            assertThat(returnedUrl.status()).isEqualTo(200);
            assertThat(returnedUrl.body().required("url").asText()).isEqualTo("/api/v2/media/" + id.value() + "/content");
            var batchRequest = body();
            batchRequest.putArray("mediaIds").add(id.value());
            var batchUrls = owner.post("/api/v2/media/download-urls", batchRequest);
            assertThat(batchUrls.status()).as("%s", batchUrls.body()).isEqualTo(200);
            assertThat(batchUrls.body().required("urls").required(id.value()).required("url").asText())
                    .isEqualTo("/api/v2/media/" + id.value() + "/content");
            assertThat(read(reader, "/api/v2/media/" + id.value() + "/content", rotatedPort).statusCode()).isEqualTo(403);
            assertThat(read(owner, "/api/v2/media/" + id.value() + "/content", rotatedPort).body()).isEqualTo(png);
            publishRules(school, admin, codes, Map.of("forum.detail", "ALLOW"));
            assertThat(read(reader, "/api/v2/media/" + id.value() + "/content", rotatedPort).body()).isEqualTo(png);
        }
    }

    private void configureMinioUser(String accessKey, String secretKey, String policy) throws Exception {
        runMinioCommand("alias", "set", "rotation-test", "http://127.0.0.1:9000", "minioadmin", "minioadmin");
        runMinioCommand("admin", "user", "add", "rotation-test", accessKey, secretKey);
        runMinioCommand("admin", "policy", "attach", "rotation-test", policy, "--user", accessKey);
    }

    private void configureMinioUserStatus(String accessKey, String operation) throws Exception {
        runMinioCommand("admin", "user", operation, "rotation-test", accessKey);
    }

    private void runMinioCommand(String... arguments) throws Exception {
        var command = new java.util.ArrayList<String>();
        command.add("mc");
        command.addAll(java.util.List.of(arguments));
        var result = MINIO.execInContainer(command.toArray(String[]::new));
        assertThat(result.getExitCode()).as("MinIO admin command %s failed", arguments[1]).isZero();
    }

    private PublicId seedConversation(long school, String participant, String peer) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO conversation(id,tenant_id,participant_a,participant_b,last_message_at,created_at) VALUES (?,?,UUID_TO_BIN(?),UUID_TO_BIN(?),NOW(6),NOW(6))",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid()), school, participant, peer);
        return id;
    }

    private void publishRules(long school, Session admin, TotpCodes codes, Map<String, String> unverified) {
        publishRules(school, admin, codes, unverified, unverified);
    }

    private void publishRules(long school, Session admin, TotpCodes codes,
                              Map<String, String> unverified, Map<String, String> verified) {
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var workspace = admin.get(path).body();
        long version = workspace.required("policyVersion").asLong();
        var save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", workspace.path("draft").path("version").asLong(0))
                .put("mode", "OFF").put("studentVerificationEnabled", true).put("reason", "学校单项发布验收");
        var actions = save.putObject("actions");
        var keys = new java.util.LinkedHashSet<String>(unverified.keySet());
        keys.addAll(verified.keySet());
        for (String key : keys) {
            actions.putObject(key)
                    .put("unverified", unverified.getOrDefault(key, "ALLOW"))
                    .put("verified", verified.getOrDefault(key, "ALLOW"));
        }
        var saved = admin.post(path, save);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        var published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", "生效").put("otpCode", codes.next()));
        assertThat(published.status()).as("%s", published.body()).isEqualTo(200);
    }

    @Test
    void aggregateProjectsAllowedGroupsWithRealHits() {
        long school = 7407;
        var reader = registerAndLogin(school);
        var author = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        var codes = bindTotp(admin);
        String word = "Book" + randomHex(4);
        String listing = PublicId.random().value();
        String post = null;
        jdbc.update("UPDATE account SET display_name=? WHERE id=UUID_TO_BIN(?)", word, author.accountId);
        assertThat(author.put("/api/v2/profile-privacy", body().put("allowSearchIndexing", true)).status()).isEqualTo(200);
        jdbc.update("INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,anonymous,created_at,updated_at) VALUES (UUID_TO_BIN(?),?,UUID_TO_BIN(?),?,100,'ON_SALE',0,NOW(6),NOW(6))",
                listing, school, author.accountId, word);
        for (var blocked : java.util.List.of("forum.search", "directory.search", "discovery.search")) {
            publishRules(school, admin, codes, Map.of("forum.search", blocked.equals("forum.search") ? "DENY" : "ALLOW",
                    "directory.search", blocked.equals("directory.search") ? "DENY" : "ALLOW",
                    "discovery.search", blocked.equals("discovery.search") ? "DENY" : "ALLOW"));
            if (blocked.equals("directory.search")) {
                post = publishApprovedText(author, admin, word, "PUBLIC");
                var row = jdbc.queryForMap("SELECT author_verification,author_verification_school_id,policy_version,anonymous,visibility,state,body_ciphertext FROM content WHERE id=UUID_TO_BIN(?)", post);
                searchIndex.upsert(new SearchableContent(post, school,
                        ((Number) row.get("policy_version")).longValue(), row.get("state").toString(),
                        row.get("visibility").toString(), author.accountId, false,
                        "VERIFIED".equals(row.get("author_verification")), false, null, word, word.length(),
                        null, java.util.List.of(), Instant.now(), Instant.now()));
            }
            var result = reader.get("/api/v2/search?q=" + word);
            if (blocked.equals("discovery.search")) {
                assertThat(result.status()).isEqualTo(403);
                assertThat(result.body().required("details").required("action").asText()).isEqualTo(blocked);
                continue;
            }
            assertThat(result.status()).as("%s", result.body()).isEqualTo(200);
            boolean forum = blocked.equals("forum.search");
            String hidden = forum ? "contents" : "users";
            var page = result.body();
            assertThat(page.required("restrictions").required(hidden).required("action").asText()).isEqualTo(blocked);
            assertThat(page.required(hidden).required("items").size()).isZero();
            assertThat(page.required(forum ? "users" : "contents").required("items").toString())
                    .contains(forum ? author.accountId : post);
            assertThat(page.required("goods").required("items").toString()).contains(listing);
        }
    }

    private HttpResponse<String> uploadBytes(Session session, String id, byte[] bytes) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/api/v2/media/" + id + "/bytes"))
                .header("Authorization", "Bearer " + session.accessToken).header("X-Client-Version", CLIENT_VERSION)
                .header("Content-Type", "application/octet-stream").POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void onlyForumUploadsFollowTheAttachmentRuleThroughAllStages() throws Exception {
        long school = 7408;
        var owner = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        var initialPolicy = admin.get("/api/v2/admin/schools/" + school + "/access-policy/workspace");
        assertThat(initialPolicy.status()).as("%s", initialPolicy.body()).isEqualTo(200);
        assertThat(initialPolicy.body().path("current").path("proposal").path("mode").asText()).isEqualTo("OFF");
        var codes = bindTotp(admin);
        publishRules(school, admin, codes, Map.of("profile.public.read", "ALLOW"));
        submitAndApproveVerification(owner, admin, codes);
        ((S3BlobStorageAdapter) storage).ensureBucket();
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/lLsAAAAASUVORK5CYII=");
        String sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(png));
        var input = body().put("fileName", "school.png").put("mimeType", "image/png").put("sizeBytes", png.length)
                .put("checksumSha256", sha).put("purpose", "FORUM_IMAGE");
        var prepared = owner.post("/api/v2/media", input);
        assertThat(prepared.status()).as("%s", prepared.body()).isEqualTo(201);
        String id = prepared.body().required("id").asText();
        String complete = "/api/v2/media/" + id + "/complete";
        publishRules(school, admin, codes, Map.of("forum.post.attachment", "DENY"));
        assertThat(owner.post("/api/v2/media", input).status()).isEqualTo(403);
        var denied = uploadBytes(owner, id, png);
        assertThat(denied.statusCode()).as("%s", denied.body()).isEqualTo(403);
        var object = media.findById(PublicId.parse(id)).orElseThrow();
        assertThat(storage.stat(object.objectKey())).isEmpty();
        var verificationApplicant = registerAndLogin(school);
        completeVerificationWithReplacement(verificationApplicant, admin, codes);
        // 已签发的 MinIO PUT 仍可在其 TTL 内写入；服务在 complete 重新判断用途。
        var signed = HttpRequest.newBuilder(URI.create(prepared.body().required("uploadUrl").asText()))
                .header("Content-Type", "image/png").PUT(HttpRequest.BodyPublishers.ofByteArray(png)).build();
        var stored = client.send(signed, HttpResponse.BodyHandlers.ofString());
        assertThat(stored.statusCode()).as("%s", stored.body()).isEqualTo(200);
        assertThat(owner.post(complete, body()).status()).isEqualTo(403);

        String goodsMedia = null;
        for (String purpose : java.util.List.of("CONTENT_IMAGE", "AVATAR", "VERIFICATION_PROOF", "ERRAND_PROOF",
                "CHAT_MEDIA", "AI_DOCUMENT")) {
            var created = owner.post("/api/v2/media", input.deepCopy().put("purpose", purpose));
            assertThat(created.status()).as("%s %s", purpose, created.body()).isEqualTo(201);
            String otherId = created.body().required("id").asText();
            assertThat(otherId).isNotEqualTo(id);
            var bytes = uploadBytes(owner, otherId, png);
            assertThat(bytes.statusCode()).as("%s", bytes.body()).isEqualTo(200);
            var finished = owner.post("/api/v2/media/" + otherId + "/complete", body());
            assertThat(finished.status()).as("%s", finished.body()).isEqualTo(200);
            if (purpose.equals("CONTENT_IMAGE")) goodsMedia = otherId;
        }
        publishRules(school, admin, codes, Map.of("forum.post.attachment", "ALLOW"));
        assertThat(uploadBytes(owner, id, png).statusCode()).isEqualTo(200);
        assertThat(owner.post(complete, body()).status()).isEqualTo(200);
        var goods = media.findById(PublicId.parse(goodsMedia)).orElseThrow();
        // 独立验用途：两张图片的审核状态均允许公开挂载。
        for (String image : java.util.List.of(id, goods.id().value())) {
            jdbc.update("UPDATE media_object SET moderation_state='APPROVED', quarantine=0 WHERE id=UUID_TO_BIN(?)", image);
        }
        var post = body().put("kind", "PHOTO").put("body", "用途验证").put("visibility", "PUBLIC");
        post.putArray("mediaIds").add(goods.id().value());
        var wrong = owner.post("/api/v2/contents", post);
        assertThat(wrong.status()).as("%s", wrong.body()).isEqualTo(400);
        post.putArray("mediaIds").add(id);
        var right = owner.post("/api/v2/contents", post);
        assertThat(right.status()).as("%s", right.body()).isEqualTo(201);
        if (!"PUBLISHED".equals(right.body().path("state").asText())) {
            approveAsAdmin(admin, right.body().required("id").asText(), "媒体用途内容");
        }
        var storedContent = jdbc.queryForMap("SELECT visibility, author_verification, author_verification_school_id, state, policy_version FROM content WHERE id=UUID_TO_BIN(?)",
                right.body().required("id").asText());
        assertThat(storedContent).containsEntry("visibility", "PUBLIC").containsEntry("author_verification", "VERIFIED")
                .containsEntry("state", "PUBLISHED");
        assertThat(storedContent.get("author_verification_school_id")).isEqualTo(school);
        var quoteReader = registerAndLogin(school);
        submitAndApproveVerification(quoteReader, admin, codes);
        var contentId = PublicId.parse(right.body().required("id").asText());
        publishRules(school, admin, codes, Map.of("forum.detail", "ALLOW"));
        var detail = quoteReader.get("/api/v2/contents/" + contentId.value());
        assertThat(detail.status()).as("%s", detail.body()).isEqualTo(200);
        assertThat(detail.body().toString()).contains("用途验证");
        var workflow = admin.get("/api/v2/admin/schools/" + school + "/access-policy/workspace").body();
        assertThat(workflow.path("current").path("proposal").path("mode").asText()).isEqualTo("OFF");
        var detailPolicy = java.util.stream.StreamSupport.stream(workflow.path("actions").spliterator(), false)
                .filter(row -> "forum.detail".equals(row.path("key").asText()))
                .findFirst().orElse(null);
        assertThat(detailPolicy).isNotNull();
        assertThat(detailPolicy.path("unverified").path("outcome").asText()).isEqualTo("CONTINUE");
        assertThat(quoteReader.get("/api/v2/auth/me/effective-actions").body().path("policyVersion").asLong())
                .isEqualTo(workflow.path("policyVersion").asLong());
        var opened = owner.post("/api/v2/dm/conversations",
                body().put("peerUserId", quoteReader.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).as("%s", opened.body()).isEqualTo(201);
        String conversationId = opened.body().required("id").asText();
        String threadPath = "/api/v2/dm/conversations/" + conversationId + "/messages";
        var receivedFrames = new java.util.concurrent.LinkedBlockingQueue<String>();
        var readerSocket = chatSocket(quoteReader, receivedFrames);
        try {
            var first = sendContentCard(owner, conversationId, contentId.value(), "普通私信正文");
            assertThat(first.status()).as("%s", first.body()).isEqualTo(201);
            var allowedFrame = nextChatFrame(receivedFrames, conversationId);
            assertThat(allowedFrame.path("message").path("body").asText())
                    .contains("普通私信正文", "引用：用途验证");
            var allowedHistory = quoteReader.get(threadPath);
            assertThat(allowedHistory.status()).isEqualTo(200);
            assertThat(allowedHistory.body().path("items").get(0).path("kind").asText()).isEqualTo("CARD");
            assertThat(allowedHistory.body().path("items").get(0).path("body").asText()).isEqualTo("普通私信正文");
            assertThat(allowedHistory.body().toString()).doesNotContain("用途验证");

            readerSocket.sendClose(java.net.http.WebSocket.NORMAL_CLOSURE, "offline").get(5, java.util.concurrent.TimeUnit.SECONDS);
            var queued = sendContentCard(owner, conversationId, contentId.value(), "权限变更时积压的普通正文");
            assertThat(queued.status()).as("%s", queued.body()).isEqualTo(201);
            publishRules(school, admin, codes, Map.of("forum.detail", "DENY"));
            assertThat(quoteReader.get("/api/v2/contents/" + contentId.value()).status()).isEqualTo(403);
            var deniedHistory = quoteReader.get(threadPath);
            assertThat(deniedHistory.status()).isEqualTo(200);
            assertThat(deniedHistory.body().toString()).doesNotContain("用途验证");
            assertThat(deniedHistory.body().path("items").toString()).contains("权限变更时积压的普通正文");

            // 断线重连前清空旧连接遗留帧；WS 推送按 at-least-once 设计，旧的首条允许帧可能被重投。
            // 真正要验的是“积压的普通正文”重连帧必须掩码；已消费过的首条允许帧副本跳过，
            // 不能让它把后续断言误判为权限变更后仍外泄原文（CI run #29 的偶发）。
            receivedFrames.clear();
            readerSocket = chatSocket(quoteReader, receivedFrames);
            String queuedFrameBody = null;
            for (int attempt = 0; attempt < 10 && queuedFrameBody == null; attempt++) {
                var deniedFrame = nextChatFrame(receivedFrames, conversationId);
                String frameBody = deniedFrame.path("message").path("body").asText();
                if (frameBody.contains("普通私信正文")) continue;
                assertThat(frameBody).doesNotContain("用途验证");
                assertThat(frameBody).contains(com.feige.v2.contracts.access.AccessDecision.MASKED_EXCERPT);
                if (frameBody.contains("权限变更时积压的普通正文")) queuedFrameBody = frameBody;
            }
            assertThat(queuedFrameBody).isNotNull();
            assertThat(queuedFrameBody).contains("权限变更时积压的普通正文");

            publishRules(school, admin, codes, Map.of("forum.detail", "ALLOW"));
            assertThat(quoteReader.get("/api/v2/contents/" + contentId.value()).status()).isEqualTo(200);
            var restored = sendContentCard(owner, conversationId, contentId.value(), "恢复访问后的普通正文");
            assertThat(restored.status()).as("%s", restored.body()).isEqualTo(201);
            var restoredFrame = nextChatFrame(receivedFrames, conversationId);
            assertThat(restoredFrame.path("message").path("body").asText())
                    .contains("恢复访问后的普通正文", "引用：用途验证");
        } finally {
            readerSocket.abort();
        }
    }

    private Response sendContentCard(Session sender, String conversationId, String contentId, String text) {
        return sender.post("/api/v2/dm/conversations/" + conversationId + "/messages",
                body().put("clientMessageId", PublicId.random().value()).put("kind", "CARD")
                        .put("body", text).put("cardType", "CONTENT").put("cardId", contentId));
    }

    private void completeVerificationWithReplacement(Session student, Session admin, TotpCodes codes) throws Exception {
        var submitted = student.post("/api/v2/verifications", body()
                .put("studentNumber", "E2E" + randomHex(8).toUpperCase(java.util.Locale.ROOT))
                .put("verificationType", "STUDENT_CARD"));
        assertThat(submitted.status()).as("论坛附件被禁时认证申请仍可提交：%s", submitted.body()).isEqualTo(201);
        String id = submitted.body().required("id").asText();
        long firstEvidenceVersion = submitted.body().required("evidenceVersion").asLong();
        byte[] evidence = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/lLsAAAAASUVORK5CYII=");
        assertThat(uploadVerificationEvidenceBytes(student, id, firstEvidenceVersion, evidence).statusCode()).isEqualTo(204);

        var replacement = student.post("/api/v2/verifications/" + id + "/evidence-upload-url",
                body().put("expectedVersion", submitted.body().required("version").asLong()));
        assertThat(replacement.status()).as("认证材料替换上传位：%s", replacement.body()).isEqualTo(200);
        long replacementEvidenceVersion = replacement.body().required("evidenceVersion").asLong();
        assertThat(replacementEvidenceVersion).isGreaterThan(firstEvidenceVersion);
        assertThat(uploadVerificationEvidenceBytes(student, id, replacementEvidenceVersion, evidence).statusCode()).isEqualTo(204);
        var confirmed = student.post("/api/v2/verifications/" + id + "/evidence/" + replacementEvidenceVersion + "/confirm",
                body().put("expectedVersion", replacement.body().required("version").asLong()));
        assertThat(confirmed.status()).as("确认替换材料：%s", confirmed.body()).isEqualTo(200);

        var preview = admin.get("/api/v2/admin/verifications/" + id
                + "/evidence-url?evidenceVersion=" + replacementEvidenceVersion);
        assertThat(preview.status()).as("管理员审核预览：%s", preview.body()).isEqualTo(200);
        var queue = admin.get("/api/v2/admin/verifications?status=PENDING&limit=100");
        assertThat(queue.status()).isEqualTo(200);
        long expectedVersion = java.util.stream.StreamSupport.stream(queue.body().path("items").spliterator(), false)
                .filter(item -> id.equals(item.path("id").asText()))
                .mapToLong(item -> item.path("version").asLong()).findFirst().orElseThrow();
        var approved = admin.post("/api/v2/admin/verifications/" + id + "/approve", body()
                .put("note", "论坛附件限制期间审核学生认证")
                .put("expectedVersion", expectedVersion)
                .put("expectedEvidenceVersion", replacementEvidenceVersion)
                .put("reviewEvidenceToken", preview.body().required("reviewEvidenceToken").asText())
                .put("otpCode", codes.next()));
        assertThat(approved.status()).as("论坛附件被禁时认证材料仍可审核：%s", approved.body()).isEqualTo(200);
        assertThat(approved.body().path("status").asText()).isEqualTo("VERIFIED");
    }

    private HttpResponse<byte[]> uploadVerificationEvidenceBytes(Session student, String verificationId,
            long evidenceVersion, byte[] evidence) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort
                        + "/api/v2/verifications/" + verificationId + "/evidence-bytes?evidenceVersion=" + evidenceVersion))
                .header("Authorization", "Bearer " + student.accessToken)
                .header("X-Client-Version", CLIENT_VERSION)
                .header("Idempotency-Key", newKey("verification-evidence"))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(evidence)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private java.net.http.WebSocket chatSocket(Session receiver,
            java.util.concurrent.BlockingQueue<String> receivedFrames) throws Exception {
        var fragments = new StringBuilder();
        return client.newWebSocketBuilder().subprotocols(receiver.accessToken)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"),
                        new java.net.http.WebSocket.Listener() {
                            @Override
                            public java.util.concurrent.CompletionStage<?> onText(java.net.http.WebSocket socket,
                                    CharSequence data, boolean last) {
                                fragments.append(data);
                                if (last) {
                                    receivedFrames.add(fragments.toString());
                                    fragments.setLength(0);
                                }
                                socket.request(1);
                                return null;
                            }
                        }).get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    private tools.jackson.databind.JsonNode nextChatFrame(
            java.util.concurrent.BlockingQueue<String> receivedFrames, String conversationId) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (frame == null) continue;
            var node = json.readTree(frame);
            if ("chat.message".equals(node.path("type").asText())
                    && conversationId.equals(node.path("message").path("conversationId").asText())) {
                return node;
            }
        }
        throw new AssertionError("等待会话引用消息实时帧超时");
    }

    private HttpResponse<byte[]> read(Session session, String path) throws Exception {
        return read(session, path, serverPort);
    }

    private HttpResponse<byte[]> read(Session session, String path, int port) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", "Bearer " + session.accessToken).header("X-Client-Version", CLIENT_VERSION).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private org.springframework.context.ConfigurableApplicationContext readerReplica() {
        return readerReplica(null, null);
    }

    private org.springframework.context.ConfigurableApplicationContext readerReplica(String accessKey, String secretKey) {
        var replica = new org.springframework.boot.builder.SpringApplicationBuilder(
                com.feige.v2.bootstrap.FeigeV2Application.class, V2E2EObjectStorageDouble.class);
        return replica.initializers(context -> {
            for (String name : java.util.List.of("Inlined Test Properties", "Dynamic Test Properties")) {
                var properties = java.util.Objects.requireNonNull(environment.getPropertySources().get(name), name);
                context.getEnvironment().getPropertySources().addFirst(properties);
            }
            if (accessKey != null && secretKey != null) {
                context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                        "MinIO credential rotation test",
                        Map.of("feige.v2.storage.access-key", accessKey,
                                "feige.v2.storage.secret-key", secretKey)));
            }
        }).run("--server.port=0");
    }
}
