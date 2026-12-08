package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.node.ObjectNode;

/** Real HTTP policy publication and original-session behavior. External student-card storage remains the fixture double. */
@DisplayName("E2E 两校动作矩阵：全部开放、未认证投稿不能聊天、认证收紧与恢复")
class V2SchoolActionSchoolMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL_A_MATRIX = 7411L;
    private static final long SCHOOL_B_MATRIX = 7412L;
    private static final Set<String> NOT_BUILT = Set.of("forum.follow_topic", "forum.topic.apply", "forum.answer.adopt");

    @Container
    static final MySQLContainer<?> MATRIX_MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=0")
            .withLabel("feige.forum.owner", "task-11b-root-school-matrix");
    @Container
    static final GenericContainer<?> MATRIX_REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379).withLabel("feige.forum.owner", "task-11b-root-school-matrix");

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        MATRIX_MYSQL.start();
        MATRIX_REDIS.start();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", () -> MATRIX_MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8&rewriteBatchedStatements=true");
        props.add("spring.datasource.username", MATRIX_MYSQL::getUsername);
        props.add("spring.datasource.password", MATRIX_MYSQL::getPassword);
        props.add("spring.data.redis.host", MATRIX_REDIS::getHost);
        props.add("spring.data.redis.port", MATRIX_REDIS::getFirstMappedPort);
    }

    @Test
    void originalSessionsFollowTheirOwnSchoolAndVerificationColumnAcrossPublications() {
        Session adminA = registerAndLoginAdmin(SCHOOL_A_MATRIX);
        Session adminB = registerAndLoginAdmin(SCHOOL_B_MATRIX);
        Session unverifiedA = registerAndLogin(SCHOOL_A_MATRIX);
        Session certifiedA = registerAndLogin(SCHOOL_A_MATRIX);
        Session peerA = registerAndLogin(SCHOOL_A_MATRIX);
        Session unverifiedB = registerAndLogin(SCHOOL_B_MATRIX);
        Session peerB = registerAndLogin(SCHOOL_B_MATRIX);
        TotpCodes codesA = bindTotp(adminA), codesB = bindTotp(adminB);

        ObjectNode open = allExistingActions("ALLOW", "ALLOW");
        assertThat(open.size()).as("all existing forum/discovery/directory/profile/DM/consultation actions").isEqualTo(44);
        publish(adminA, codesA, open, "甲校已有动作全部开放");
        publish(adminB, codesB, open, "乙校已有动作全部开放");
        assertThat(unverifiedA.publishText("甲校未认证仍可正常投稿")).isNotBlank();
        assertThat(unverifiedB.publishText("乙校未认证仍可正常投稿")).isNotBlank();
        String aConversation = openConversation(unverifiedA, peerA);
        String bConversation = openConversation(unverifiedB, peerB);
        String aOriginal = send(unverifiedA, aConversation, "甲校原会话的第一条消息");
        String bOriginal = send(unverifiedB, bConversation, "乙校原会话的第一条消息");
        assertThat(unverifiedA.get("/api/v2/auth/me").body().path("verification").asText()).isEqualTo("UNVERIFIED");
        assertThat(unverifiedB.get("/api/v2/auth/me").body().path("verification").asText()).isEqualTo("UNVERIFIED");
        submitAndApproveVerification(certifiedA, adminA, codesA);
        submitAndApproveVerification(peerA, adminA, codesA);
        assertThat(certifiedA.get("/api/v2/auth/me").body().path("verification").asText()).isEqualTo("VERIFIED");
        String certifiedConversation = openConversation(certifiedA, peerA);
        send(certifiedA, certifiedConversation, "认证学生原有消息");

        ObjectNode postOnly = open.deepCopy();
        for (BusinessAction action : BusinessAction.values()) {
            if (postOnly.has(action.key) && (action.group.equals("dm") || action.key.startsWith("secondhand.dm."))) {
                postOnly.withObject(action.key).put("unverified", "DENY");
            }
        }
        publish(adminA, codesA, postOnly, "甲校未认证可投稿但不可聊天");
        assertThat(unverifiedA.publishText("受限后仍可投稿且原令牌有效")).isNotBlank();
        long beforeRejected = messageCount(aConversation);
        Response noOpen = unverifiedA.post("/api/v2/dm/conversations", body().put("peerUserId", peerA.accountId).put("source", "PROFILE"));
        assertDenied(noOpen, "dm.open", "VERIFY");
        Response noSend = unverifiedA.post("/api/v2/dm/conversations/" + aConversation + "/messages", message("未被接收的受限消息"));
        assertDenied(noSend, "dm.message.send", "VERIFY");
        assertThat(messageCount(aConversation)).isEqualTo(beforeRejected);
        // History was independently disabled by this template, so it is a real refusal rather than a successful empty page.
        assertDenied(unverifiedA.get("/api/v2/dm/conversations/" + aConversation + "/messages"), "dm.history.read", "VERIFY");
        assertThat(send(unverifiedB, bConversation, "甲校收紧后乙校仍可聊天")).isNotBlank();
        assertThat(send(certifiedA, certifiedConversation, "甲校认证列仍允许")).isNotBlank();

        ObjectNode restrictCertified = postOnly.deepCopy();
        restrictCertified.withObject("dm.message.send").put("verified", "DENY");
        publish(adminA, codesA, restrictCertified, "只收紧甲校已认证发送，原历史继续允许");
        long beforeCertifiedReject = messageCount(certifiedConversation);
        assertDenied(certifiedA.post("/api/v2/dm/conversations/" + certifiedConversation + "/messages", message("认证列的受限消息")),
                "dm.message.send", "SCHOOL_HELP");
        assertThat(messageCount(certifiedConversation)).isEqualTo(beforeCertifiedReject);
        Response history = certifiedA.get("/api/v2/dm/conversations/" + certifiedConversation + "/messages");
        assertThat(history.status()).as("only send is denied; history must remain readable").isEqualTo(200);
        assertThat(history.body().path("items").size()).isGreaterThanOrEqualTo(2);
        assertThat(unverifiedB.get("/api/v2/dm/conversations/" + bConversation + "/messages").body().path("items").size()).isEqualTo(2);

        publish(adminA, codesA, open, "恢复甲校原规则，不自动补发曾拒绝的消息");
        assertThat(messageCount(aConversation)).isEqualTo(beforeRejected);
        assertThat(messageCount(certifiedConversation)).isEqualTo(beforeCertifiedReject);
        assertThat(send(unverifiedA, aConversation, "解除后本人显式重发一条新消息")).isNotBlank();
        assertThat(send(certifiedA, certifiedConversation, "已认证恢复后显式发送")).isNotBlank();
        assertThat(unverifiedA.get("/api/v2/dm/conversations/" + aConversation + "/messages").body().toString()).contains(aOriginal);
        assertThat(unverifiedB.get("/api/v2/dm/conversations/" + bConversation + "/messages").body().toString()).contains(bOriginal);
        Response wrongSchool = unverifiedB.get("/api/v2/dm/conversations/" + aConversation + "/messages");
        assertThat(wrongSchool.status()).isIn(403, 404);
        assertThat(wrongSchool.body().toString()).doesNotContain("甲校原会话的第一条消息");
    }

    private ObjectNode allExistingActions(String unverified, String verified) {
        ObjectNode actions = body();
        Arrays.stream(BusinessAction.values()).filter(action -> !NOT_BUILT.contains(action.key))
                .filter(action -> Set.of("forum", "discovery", "directory", "dm").contains(action.group)
                        || action.key.equals("profile.public.read") || action.key.startsWith("secondhand.dm."))
                .forEach(action -> actions.putObject(action.key).put("unverified", unverified).put("verified", verified));
        return actions;
    }

    private void publish(Session admin, TotpCodes codes, ObjectNode actions, String reason) {
        String path = "/api/v2/admin/schools/" + admin.tenantId + "/access-policy/workspace";
        Response loaded = admin.get(path);
        assertThat(loaded.status()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", reason)
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", actions.deepCopy());
        Response saved = admin.post(path, save);
        assertThat(saved.status()).as("save all real actions: %s", saved.body()).isEqualTo(200);
        Response published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", reason).put("otpCode", codes.next()));
        assertThat(published.status()).as("publish: %s", published.body()).isEqualTo(200);
    }

    private String openConversation(Session from, Session to) {
        Response response = from.post("/api/v2/dm/conversations", body().put("peerUserId", to.accountId).put("source", "PROFILE"));
        assertThat(response.status()).as("open %s", response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private ObjectNode message(String text) { return body().put("clientMessageId", PublicId.random().value()).put("kind", "TEXT").put("body", text); }
    private String send(Session from, String conversation, String text) {
        Response response = from.post("/api/v2/dm/conversations/" + conversation + "/messages", message(text));
        assertThat(response.status()).as("send %s", response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private long messageCount(String conversation) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE conversation_id=?", Long.class,
                HexFormat.of().parseHex(conversation.replace("-", "")));
    }

    private void assertDenied(Response response, String action, String recovery) {
        assertThat(response.status()).as("denied %s", response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().required("details").required("action").asText()).isEqualTo(action);
        assertThat(response.body().required("details").required("recovery").asText()).isEqualTo(recovery);
    }
}
