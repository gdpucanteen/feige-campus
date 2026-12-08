package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.WebSocket;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Real HTTP/MySQL matrix for direct-message access actions. */
class V2DirectMessageActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7641L;
    private final ConcurrentLinkedQueue<String> receivedFrames = new ConcurrentLinkedQueue<>();
    private Session policySnapshotAdmin;
    private TotpCodes policySnapshotCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11h-dm-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11h-dm-action-matrix");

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
        receivedFrames.clear();
        policySnapshotAdmin = registerAndLoginAdmin(SCHOOL);
        policySnapshotCodes = bindTotp(policySnapshotAdmin);
        Response workspace = policySnapshotAdmin.get("/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace");
        assertThat(workspace.status()).as("read initial workspace policy: %s", workspace.body()).isEqualTo(200);
        policyBaseline = workspace.body().path("current").path("proposal").deepCopy();
        assertThat(policyBaseline.path("mode").isMissingNode()).isFalse();
    }

    @Test
    void dmOpenHasIndependentVerifiedAndUnverifiedHttpCells() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        Session peerForUnverified = registerAndLogin(SCHOOL);
        Session peerForVerified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        publish(admin, codes, BusinessAction.DM_OPEN, "DENY", "ALLOW");

        long before = conversationCount();
        Response unverifiedDenied = denied(() -> open(unverified, peerForUnverified), "dm.open");
        assertThat(conversationCount()).isEqualTo(before);

        Response verifiedAllowed = open(verified, peerForVerified);
        assertThat(verifiedAllowed.status()).as("verified dm.open ALLOW: %s", verifiedAllowed.body()).isEqualTo(201);
        String verifiedConversation = verifiedAllowed.body().required("id").asText();
        assertThat(conversationCount()).isEqualTo(before + 1);
        assertThat(verified.get("/api/v2/dm/conversations/" + verifiedConversation).status()).isEqualTo(200);

        publish(admin, codes, BusinessAction.DM_OPEN, "ALLOW", "DENY");
        Response unverifiedAllowed = open(unverified, peerForUnverified);
        assertThat(unverifiedAllowed.status()).as("unverified dm.open ALLOW: %s", unverifiedAllowed.body()).isEqualTo(201);
        String unverifiedConversation = unverifiedAllowed.body().required("id").asText();
        assertThat(conversationCount()).isEqualTo(before + 2);
        Response verifiedDenied = denied(() -> open(verified, peerForVerified), "dm.open");
        assertThat(conversationCount()).isEqualTo(before + 2);
    }

    @Test
    void dmRequestReceiveIsEvaluatedForTheTrustedRecipientIdentity() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverifiedRecipient = registerAndLogin(SCHOOL);
        Session verifiedRecipient = registerAndLogin(SCHOOL);
        Session senderForUnverified = registerAndLogin(SCHOOL);
        Session senderForVerified = registerAndLogin(SCHOOL);
        Session senderForVerifiedDenied = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRecipient, admin, codes);
        publish(admin, codes, BusinessAction.DM_REQUEST_RECEIVE, "DENY", "ALLOW");

        long before = conversationCount();
        long unverifiedNotificationsBefore = notificationCount(unverifiedRecipient.accountId);
        long unverifiedOutboxBefore = outboxCount();
        Response unverifiedDenied = deniedRecipient(() -> open(senderForUnverified, unverifiedRecipient), "dm.request.receive");
        assertThat(conversationCount()).isEqualTo(before);
        assertThat(notificationCount(unverifiedRecipient.accountId)).isEqualTo(unverifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(unverifiedOutboxBefore);

        Response verifiedAllowed = open(senderForVerified, verifiedRecipient);
        assertThat(verifiedAllowed.status()).as("verified recipient ALLOW: %s", verifiedAllowed.body()).isEqualTo(201);
        assertThat(verifiedAllowed.body().path("pendingRequest").asBoolean()).isTrue();
        assertThat(conversationCount()).isEqualTo(before + 1);

        publish(admin, codes, BusinessAction.DM_REQUEST_RECEIVE, "ALLOW", "DENY");
        Response unverifiedAllowed = open(senderForUnverified, unverifiedRecipient);
        assertThat(unverifiedAllowed.status()).as("unverified recipient ALLOW: %s", unverifiedAllowed.body()).isEqualTo(201);
        assertThat(unverifiedAllowed.body().path("pendingRequest").asBoolean()).isTrue();
        assertThat(conversationCount()).isEqualTo(before + 2);
        long verifiedNotificationsBefore = notificationCount(verifiedRecipient.accountId);
        long outboxBefore = outboxCount();
        Response verifiedDenied = deniedRecipient(() -> open(senderForVerifiedDenied, verifiedRecipient), "dm.request.receive");
        assertThat(conversationCount()).isEqualTo(before + 2);
        assertThat(notificationCount(verifiedRecipient.accountId)).isEqualTo(verifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(outboxBefore);
    }

    @Test
    void dmRequestAcceptGatesExplicitAcceptanceAndRecipientFirstReply() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverifiedRecipient = registerAndLogin(SCHOOL);
        Session verifiedRecipient = registerAndLogin(SCHOOL);
        Session senderForUnverified = registerAndLogin(SCHOOL);
        Session senderForVerified = registerAndLogin(SCHOOL);
        Session senderForUnverifiedReverse = registerAndLogin(SCHOOL);
        Session senderForVerifiedImplicit = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRecipient, admin, codes);

        Response unverifiedRequest = open(senderForUnverified, unverifiedRecipient);
        Response verifiedRequest = open(senderForVerified, verifiedRecipient);
        assertThat(unverifiedRequest.status()).isEqualTo(201);
        assertThat(verifiedRequest.status()).isEqualTo(201);
        String unverifiedConversation = unverifiedRequest.body().required("id").asText();
        String verifiedConversation = verifiedRequest.body().required("id").asText();
        publish(admin, codes, BusinessAction.DM_REQUEST_ACCEPT, "DENY", "ALLOW");

        long messageBefore = messageCount();
        long notificationBefore = notificationCount(unverifiedRecipient.accountId);
        long outboxBefore = outboxCount();
        Response unverifiedDenied = denied(() -> unverifiedRecipient.post("/api/v2/dm/conversations/" + unverifiedConversation + "/request-accept", body()), "dm.request.accept");
        assertThat(pendingRequest(unverifiedConversation)).isTrue();
        assertThat(messageCount()).isEqualTo(messageBefore);
        assertThat(notificationCount(unverifiedRecipient.accountId)).isEqualTo(notificationBefore);
        assertThat(outboxCount()).isEqualTo(outboxBefore);

        Response verifiedAllowed = verifiedRecipient.post("/api/v2/dm/conversations/" + verifiedConversation + "/request-accept", body());
        assertThat(verifiedAllowed.status()).as("verified explicit accept: %s", verifiedAllowed.body()).isEqualTo(200);
        assertThat(pendingRequest(verifiedConversation)).isFalse();

        publish(admin, codes, BusinessAction.DM_REQUEST_ACCEPT, "ALLOW", "DENY");
        Response unverifiedAllowed = unverifiedRecipient.post("/api/v2/dm/conversations/" + unverifiedConversation + "/request-accept", body());
        assertThat(unverifiedAllowed.status()).as("unverified explicit accept: %s", unverifiedAllowed.body()).isEqualTo(200);
        assertThat(pendingRequest(unverifiedConversation)).isFalse();

        Response verifiedDeniedRequest = open(registerAndLogin(SCHOOL), verifiedRecipient);
        assertThat(verifiedDeniedRequest.status()).isEqualTo(201);
        String verifiedDeniedConversation = verifiedDeniedRequest.body().required("id").asText();
        long verifiedNotificationsBefore = notificationCount(verifiedRecipient.accountId);
        long verifiedOutboxBefore = outboxCount();
        Response verifiedDenied = denied(() -> verifiedRecipient.post("/api/v2/dm/conversations/" + verifiedDeniedConversation + "/request-accept", body()), "dm.request.accept");
        assertThat(pendingRequest(verifiedDeniedConversation)).isTrue();
        assertThat(notificationCount(verifiedRecipient.accountId)).isEqualTo(verifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(verifiedOutboxBefore);

        Response unverifiedReverseRequest = open(senderForUnverifiedReverse, unverifiedRecipient);
        assertThat(unverifiedReverseRequest.status()).isEqualTo(201);
        String unverifiedReverseConversation = unverifiedReverseRequest.body().required("id").asText();
        publish(admin, codes, BusinessAction.DM_REQUEST_ACCEPT, "DENY", "ALLOW");
        long beforeUnverifiedImplicitDenied = messageCount();
        long unverifiedImplicitNotifications = notificationCount(unverifiedRecipient.accountId);
        long unverifiedImplicitOutbox = outboxCount();
        Response unverifiedImplicitDenied = denied(() -> send(unverifiedRecipient, unverifiedReverseConversation,
                "unverified implicit denied", null), "dm.request.accept");
        assertThat(pendingRequest(unverifiedReverseConversation)).isTrue();
        assertThat(messageCount()).isEqualTo(beforeUnverifiedImplicitDenied);
        assertThat(notificationCount(unverifiedRecipient.accountId)).isEqualTo(unverifiedImplicitNotifications);
        assertThat(outboxCount()).isEqualTo(unverifiedImplicitOutbox);

        Response verifiedImplicitRequest = open(senderForVerifiedImplicit, verifiedRecipient);
        assertThat(verifiedImplicitRequest.status()).isEqualTo(201);
        String verifiedImplicitConversation = verifiedImplicitRequest.body().required("id").asText();
        Response verifiedImplicitAllowed = send(verifiedRecipient, verifiedImplicitConversation, "implicit accept " + randomHex(5), null);
        assertThat(verifiedImplicitAllowed.status()).as("verified first reply implicitly accepts: %s", verifiedImplicitAllowed.body())
                .isEqualTo(201);
        assertThat(pendingRequest(verifiedImplicitConversation)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verifiedImplicitConversation)).isEqualTo(1);

        publish(admin, codes, BusinessAction.DM_REQUEST_ACCEPT, "ALLOW", "DENY");
        Response unverifiedImplicitAllowed = send(unverifiedRecipient, unverifiedReverseConversation,
                "unverified implicit allowed", null);
        assertThat(unverifiedImplicitAllowed.status()).as("unverified first reply implicitly accepts: %s", unverifiedImplicitAllowed.body())
                .isEqualTo(201);
        assertThat(pendingRequest(unverifiedReverseConversation)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, unverifiedReverseConversation)).isEqualTo(1);
        long beforeVerifiedImplicitDenied = messageCount();
        long verifiedImplicitNotifications = notificationCount(verifiedRecipient.accountId);
        long verifiedImplicitOutbox = outboxCount();
        Response verifiedImplicitDenied = denied(() -> send(verifiedRecipient, verifiedDeniedConversation,
                "verified implicit denied", null), "dm.request.accept");
        assertThat(pendingRequest(verifiedDeniedConversation)).isTrue();
        assertThat(messageCount()).isEqualTo(beforeVerifiedImplicitDenied);
        assertThat(notificationCount(verifiedRecipient.accountId)).isEqualTo(verifiedImplicitNotifications);
        assertThat(outboxCount()).isEqualTo(verifiedImplicitOutbox);
    }

    @Test
    void dmMessageSendAndReplyHaveIndependentIdentityPolicy() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverifiedSender = registerAndLogin(SCHOOL);
        Session verifiedSender = registerAndLogin(SCHOOL);
        Session unverifiedPeer = registerAndLogin(SCHOOL);
        Session verifiedPeer = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedSender, admin, codes);
        String unverifiedConversation = acceptedConversation(unverifiedSender, unverifiedPeer);
        String verifiedConversation = acceptedConversation(verifiedSender, verifiedPeer);

        publish(admin, codes, BusinessAction.DM_MESSAGE_SEND, "DENY", "ALLOW");
        long beforeSendDenied = messageCount();
        long unverifiedNotificationsBefore = notificationCount(unverifiedPeer.accountId);
        long outboxBeforeSendDenied = outboxCount();
        Response unverifiedDenied = denied(() -> send(unverifiedSender, unverifiedConversation, "send denied", null), "dm.message.send");
        assertThat(messageCount()).isEqualTo(beforeSendDenied);
        assertThat(notificationCount(unverifiedPeer.accountId)).isEqualTo(unverifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(outboxBeforeSendDenied);

        Response verifiedAllowed = send(verifiedSender, verifiedConversation, "verified send " + randomHex(4), null);
        assertThat(verifiedAllowed.status()).as("verified send ALLOW: %s", verifiedAllowed.body()).isEqualTo(201);
        String verifiedSeedId = verifiedAllowed.body().required("id").asText();
        assertThat(messageCount()).isEqualTo(beforeSendDenied + 1);
        assertThat(verifiedSender.get("/api/v2/dm/conversations/" + verifiedConversation + "/messages")
                .body().path("items").toString()).contains(verifiedSeedId);

        publish(admin, codes, BusinessAction.DM_MESSAGE_SEND, "ALLOW", "DENY");
        Response unverifiedAllowed = send(unverifiedSender, unverifiedConversation, "unverified send " + randomHex(4), null);
        assertThat(unverifiedAllowed.status()).as("unverified send ALLOW: %s", unverifiedAllowed.body()).isEqualTo(201);
        String unverifiedSeedId = unverifiedAllowed.body().required("id").asText();
        long beforeVerifiedSendDenied = messageCount();
        long verifiedNotificationsBefore = notificationCount(verifiedPeer.accountId);
        long outboxBeforeVerifiedSendDenied = outboxCount();
        Response verifiedDenied = denied(() -> send(verifiedSender, verifiedConversation, "verified send denied", null), "dm.message.send");
        assertThat(messageCount()).isEqualTo(beforeVerifiedSendDenied);
        assertThat(notificationCount(verifiedPeer.accountId)).isEqualTo(verifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(outboxBeforeVerifiedSendDenied);

        // Reply also traverses the send action; keep the non-target gate open so the reply matrix is isolated.
        publish(admin, codes, BusinessAction.DM_MESSAGE_SEND, "ALLOW", "ALLOW");
        publish(admin, codes, BusinessAction.DM_MESSAGE_REPLY, "DENY", "ALLOW");
        long beforeUnverifiedReplyDenied = messageCount();
        long outboxBeforeUnverifiedReplyDenied = outboxCount();
        Response unverifiedReplyDenied = denied(() -> send(unverifiedSender, unverifiedConversation, "reply denied", unverifiedSeedId), "dm.message.reply");
        assertThat(messageCount()).isEqualTo(beforeUnverifiedReplyDenied);
        assertThat(outboxCount()).isEqualTo(outboxBeforeUnverifiedReplyDenied);

        Response verifiedReplyAllowed = send(verifiedSender, verifiedConversation, "reply allowed", verifiedSeedId);
        assertThat(verifiedReplyAllowed.status()).as("verified reply ALLOW: %s", verifiedReplyAllowed.body()).isEqualTo(201);
        String verifiedReplyId = verifiedReplyAllowed.body().required("id").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND id=UUID_TO_BIN(?) AND reply_to_message_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verifiedReplyId, verifiedSeedId)).isEqualTo(1);

        publish(admin, codes, BusinessAction.DM_MESSAGE_REPLY, "ALLOW", "DENY");
        Response unverifiedReplyAllowed = send(unverifiedSender, unverifiedConversation, "reply allowed", unverifiedSeedId);
        assertThat(unverifiedReplyAllowed.status()).as("unverified reply ALLOW: %s", unverifiedReplyAllowed.body()).isEqualTo(201);
        String unverifiedReplyId = unverifiedReplyAllowed.body().required("id").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND id=UUID_TO_BIN(?) AND reply_to_message_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, unverifiedReplyId, unverifiedSeedId)).isEqualTo(1);
        long beforeVerifiedReplyDenied = messageCount();
        long verifiedReplyNotificationsBefore = notificationCount(verifiedPeer.accountId);
        long outboxBeforeVerifiedReplyDenied = outboxCount();
        Response verifiedReplyDenied = denied(() -> send(verifiedSender, verifiedConversation, "reply denied", verifiedSeedId), "dm.message.reply");
        assertThat(messageCount()).isEqualTo(beforeVerifiedReplyDenied);
        assertThat(notificationCount(verifiedPeer.accountId)).isEqualTo(verifiedReplyNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(outboxBeforeVerifiedReplyDenied);
    }

    @Test
    void independentDmPreferencesSanctionsAndConversationControlsRemainEffectiveWhenSchoolActionsAllow() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h cross-gate verification", codes);
        Session sender = registerAndLogin(SCHOOL);
        Session privacyRecipient = registerAndLogin(SCHOOL);
        Session blockedRecipient = registerAndLogin(SCHOOL);
        Session restrictedRecipient = registerAndLogin(SCHOOL);
        Session mutedRecipient = registerAndLogin(SCHOOL);
        submitAndApproveVerification(sender, admin, codes);

        String privacyConversation = acceptedConversation(sender, privacyRecipient);
        String blockedConversation = acceptedConversation(sender, blockedRecipient);
        String restrictedConversation = acceptedConversation(sender, restrictedRecipient);
        String mutedConversation = acceptedConversation(sender, mutedRecipient);

        publish(admin, codes, BusinessAction.DM_MESSAGE_SEND, "ALLOW", "ALLOW");
        publish(admin, codes, BusinessAction.DM_MESSAGE_RECEIVE, "ALLOW", "ALLOW");

        Response privacy = privacyRecipient.put("/api/v2/profile-privacy", body().put("directMessagePolicy", "NONE"));
        assertThat(privacy.status()).isEqualTo(200);
        long beforePrivacyDenied = messageCount();
        Response privacyDenied = send(sender, privacyConversation, "privacy gate remains active", null);
        assertThat(privacyDenied.status()).isEqualTo(403);
        assertThat(privacyDenied.code()).isEqualTo("ACCESS_DENIED");
        assertThat(messageCount()).isEqualTo(beforePrivacyDenied);

        Response blocked = blockedRecipient.post("/api/v2/users/blocks",
                body().put("targetUserId", sender.accountId).put("blocked", true));
        assertThat(blocked.status()).isEqualTo(200);
        long beforeBlockDenied = messageCount();
        Response blockDenied = send(sender, blockedConversation, "block gate remains active", null);
        assertThat(blockDenied.status()).isEqualTo(403);
        assertThat(blockDenied.code()).isEqualTo("USER_BLOCKED");
        assertThat(messageCount()).isEqualTo(beforeBlockDenied);

        Response restricted = restrictedRecipient.post("/api/v2/users/restricts",
                body().put("targetUserId", sender.accountId).put("restricted", true));
        assertThat(restricted.status()).isEqualTo(200);
        long restrictedNotifications = notificationCount(restrictedRecipient.accountId);
        Response restrictedSend = send(sender, restrictedConversation, "restrict gate stays silent", null);
        assertThat(restrictedSend.status()).as("restriction is silent, not a school-action bypass").isEqualTo(201);
        assertThat(notificationCount(restrictedRecipient.accountId)).isEqualTo(restrictedNotifications);

        Response muted = mutedRecipient.post("/api/v2/dm/conversations/" + mutedConversation + "/mute", body());
        assertThat(muted.status()).isEqualTo(200);
        long mutedNotifications = notificationCount(mutedRecipient.accountId);
        Response mutedSend = send(sender, mutedConversation, "conversation mute remains active", null);
        assertThat(mutedSend.status()).isEqualTo(201);
        assertThat(notificationCount(mutedRecipient.accountId)).isEqualTo(mutedNotifications);

        Session platformAdmin = registerAndLoginPlatformAdmin(SCHOOL);
        Response forumSettings = platformAdmin.get("/api/v2/admin/forum/settings");
        assertThat(forumSettings.status()).isEqualTo(200);
        int previousDmEnabled = forumSettings.body().path("values").path("social.dmEnabled").asInt();
        try {
            Response disabled = platformAdmin.put("/api/v2/admin/forum/settings", body()
                    .put("expectedVersion", forumSettings.body().path("version").asLong())
                    .put("reason", "Task11h cross-gate dm disable")
                    .set("overrides", body().put("social.dmEnabled", 0)));
            assertThat(disabled.status()).as("disable global dm switch: %s", disabled.body()).isEqualTo(200);
            long beforeDisabledSend = messageCount();
            Response disabledSend = send(sender, restrictedConversation, "global dm gate remains active", null);
            assertThat(disabledSend.status()).isEqualTo(409);
            assertThat(messageCount()).isEqualTo(beforeDisabledSend);
        } finally {
            Response current = platformAdmin.get("/api/v2/admin/forum/settings");
            Response restored = platformAdmin.put("/api/v2/admin/forum/settings", body()
                    .put("expectedVersion", current.body().path("version").asLong())
                    .put("reason", "Task11h restore global dm setting")
                    .set("overrides", body().put("social.dmEnabled", previousDmEnabled)));
            assertThat(restored.status()).as("restore global dm switch: %s", restored.body()).isEqualTo(200);
        }

        Response mutedAccount = admin.post("/api/v2/admin/users/" + sender.accountId + "/mute", body()
                .put("reason", "Task11h cross-gate sanction")
                .put("durationMinutes", 10)
                .put("otpCode", codes.next()));
        assertThat(mutedAccount.status()).as("apply sender sanction: %s", mutedAccount.body()).isEqualTo(200);
        long beforeSanctionedSend = messageCount();
        Response sanctionedSend = send(sender, mutedConversation, "account sanction remains active", null);
        assertThat(sanctionedSend.status()).isEqualTo(403);
        assertThat(sanctionedSend.code()).isEqualTo("ACCOUNT_MUTED");
        assertThat(messageCount()).isEqualTo(beforeSanctionedSend);
    }

    @Test
    void dmMessageReceiveIsCheckedAsRecipientBeforeMessageAndUnreadArePersisted() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverifiedRecipient = registerAndLogin(SCHOOL);
        Session verifiedRecipient = registerAndLogin(SCHOOL);
        Session unverifiedSender = registerAndLogin(SCHOOL);
        Session verifiedSender = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRecipient, admin, codes);
        String unverifiedConversation = acceptedConversation(unverifiedSender, unverifiedRecipient);
        String verifiedConversation = acceptedConversation(verifiedSender, verifiedRecipient);

        publish(admin, codes, BusinessAction.DM_MESSAGE_RECEIVE, "DENY", "ALLOW");
        long beforeUnverifiedDenied = messageCount();
        long unverifiedNotificationsBefore = notificationCount(unverifiedRecipient.accountId);
        long unverifiedOutboxBefore = outboxCount();
        long unverifiedUnreadBefore = unreadMessages(unverifiedRecipient, unverifiedConversation);
        Response unverifiedDenied = deniedRecipient(() -> send(unverifiedSender, unverifiedConversation, "recipient rejects", null), "dm.message.receive");
        assertThat(messageCount()).isEqualTo(beforeUnverifiedDenied);
        assertThat(unreadMessages(unverifiedRecipient, unverifiedConversation)).isEqualTo(unverifiedUnreadBefore);
        assertThat(notificationCount(unverifiedRecipient.accountId)).isEqualTo(unverifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(unverifiedOutboxBefore);

        Response verifiedAllowed = send(verifiedSender, verifiedConversation, "recipient allows " + randomHex(4), null);
        assertThat(verifiedAllowed.status()).as("verified receiver ALLOW: %s", verifiedAllowed.body()).isEqualTo(201);
        assertThat(unreadMessages(verifiedRecipient, verifiedConversation)).isEqualTo(1);

        publish(admin, codes, BusinessAction.DM_MESSAGE_RECEIVE, "ALLOW", "DENY");
        Response unverifiedAllowed = send(unverifiedSender, unverifiedConversation, "recipient allows " + randomHex(4), null);
        assertThat(unverifiedAllowed.status()).as("unverified receiver ALLOW: %s", unverifiedAllowed.body()).isEqualTo(201);
        assertThat(unreadMessages(unverifiedRecipient, unverifiedConversation)).isEqualTo(1);
        long beforeVerifiedDenied = messageCount();
        long verifiedNotificationsBefore = notificationCount(verifiedRecipient.accountId);
        long verifiedOutboxBefore = outboxCount();
        long verifiedUnreadBefore = unreadMessages(verifiedRecipient, verifiedConversation);
        Response verifiedDenied = deniedRecipient(() -> send(verifiedSender, verifiedConversation, "verified receiver rejects", null), "dm.message.receive");
        assertThat(messageCount()).isEqualTo(beforeVerifiedDenied);
        assertThat(unreadMessages(verifiedRecipient, verifiedConversation)).isEqualTo(verifiedUnreadBefore);
        assertThat(notificationCount(verifiedRecipient.accountId)).isEqualTo(verifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(verifiedOutboxBefore);
    }

    @Test
    void dmHistoryReadAndSearchRespectIdentityActionsWithoutLeakingBodies() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        Session unverifiedPeer = registerAndLogin(SCHOOL);
        Session verifiedPeer = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        String unverifiedConversation = acceptedConversation(unverifiedPeer, unverified);
        String verifiedConversation = acceptedConversation(verifiedPeer, verified);
        String unverifiedBody = "history needle unverified " + randomHex(4);
        String verifiedBody = "history needle verified " + randomHex(4);
        Response unverifiedMessage = send(unverifiedPeer, unverifiedConversation, unverifiedBody, null);
        Response verifiedMessage = send(verifiedPeer, verifiedConversation, verifiedBody, null);
        assertThat(unverifiedMessage.status()).isEqualTo(201);
        assertThat(verifiedMessage.status()).isEqualTo(201);

        publish(admin, codes, BusinessAction.DM_HISTORY_READ, "DENY", "ALLOW");
        long beforeDeniedReadMessages = messageCount();
        long beforeDeniedReadOutbox = outboxCount();
        long unreadBefore = unreadMessages(unverified, unverifiedConversation);
        Response unverifiedDeniedRead = denied(() -> unverified.get("/api/v2/dm/conversations/" + unverifiedConversation + "/messages"), "dm.history.read");
        assertThat(unverifiedDeniedRead.body().toString()).doesNotContain(unverifiedBody);
        assertHistoryDeniedInbox(unverified, unverifiedConversation, unverifiedBody);
        assertThat(messageCount()).isEqualTo(beforeDeniedReadMessages);
        assertThat(unreadMessages(unverified, unverifiedConversation)).isEqualTo(unreadBefore);
        assertThat(outboxCount()).isEqualTo(beforeDeniedReadOutbox);
        Response verifiedAllowedRead = verified.get("/api/v2/dm/conversations/" + verifiedConversation + "/messages");
        assertThat(verifiedAllowedRead.status()).isEqualTo(200);
        assertThat(verifiedAllowedRead.body().path("items").toString()).contains(verifiedBody);

        publish(admin, codes, BusinessAction.DM_HISTORY_READ, "ALLOW", "DENY");
        Response unverifiedAllowedRead = unverified.get("/api/v2/dm/conversations/" + unverifiedConversation + "/messages");
        assertThat(unverifiedAllowedRead.status()).isEqualTo(200);
        assertThat(unverifiedAllowedRead.body().path("items").toString()).contains(unverifiedBody);
        long verifiedUnreadBefore = unreadMessages(verified, verifiedConversation);
        long verifiedOutboxBefore = outboxCount();
        Response verifiedDeniedRead = denied(() -> verified.get("/api/v2/dm/conversations/" + verifiedConversation + "/messages"), "dm.history.read");
        assertThat(verifiedDeniedRead.body().toString()).doesNotContain(verifiedBody);
        assertHistoryDeniedInbox(verified, verifiedConversation, verifiedBody);
        assertThat(unreadMessages(verified, verifiedConversation)).isEqualTo(verifiedUnreadBefore);
        assertThat(outboxCount()).isEqualTo(verifiedOutboxBefore);

        publish(admin, codes, BusinessAction.DM_HISTORY_READ, "ALLOW", "ALLOW");
        publish(admin, codes, BusinessAction.DM_HISTORY_SEARCH, "DENY", "ALLOW");
        long beforeUnverifiedDeniedSearch = messageCount();
        long unverifiedSearchOutbox = outboxCount();
        Response unverifiedDeniedSearch = denied(() -> unverified.get("/api/v2/dm/conversations/" + unverifiedConversation + "/search?keyword=needle"), "dm.history.search");
        assertThat(unverifiedDeniedSearch.body().toString()).doesNotContain(unverifiedBody);
        assertThat(messageCount()).isEqualTo(beforeUnverifiedDeniedSearch);
        assertThat(outboxCount()).isEqualTo(unverifiedSearchOutbox);
        Response verifiedAllowedSearch = verified.get("/api/v2/dm/conversations/" + verifiedConversation + "/search?keyword=needle");
        assertThat(verifiedAllowedSearch.status()).isEqualTo(200);
        assertThat(verifiedAllowedSearch.body().path("items").toString()).contains(verifiedBody);

        publish(admin, codes, BusinessAction.DM_HISTORY_SEARCH, "ALLOW", "DENY");
        Response unverifiedAllowedSearch = unverified.get("/api/v2/dm/conversations/" + unverifiedConversation + "/search?keyword=needle");
        assertThat(unverifiedAllowedSearch.status()).isEqualTo(200);
        assertThat(unverifiedAllowedSearch.body().path("items").toString()).contains(unverifiedBody);
        long verifiedSearchOutbox = outboxCount();
        Response verifiedDeniedSearch = denied(() -> verified.get("/api/v2/dm/conversations/" + verifiedConversation + "/search?keyword=needle"), "dm.history.search");
        assertThat(verifiedDeniedSearch.body().toString()).doesNotContain(verifiedBody);
        assertThat(outboxCount()).isEqualTo(verifiedSearchOutbox);
    }

    @Test
    void dmMessageForwardKeepsSourceAndTargetConversationsIsolated() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        Session unverifiedSourcePeer = registerAndLogin(SCHOOL);
        Session verifiedSourcePeer = registerAndLogin(SCHOOL);
        Session unverifiedTargetPeer = registerAndLogin(SCHOOL);
        Session verifiedTargetPeer = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        String unverifiedSourceConversation = acceptedConversation(unverified, unverifiedSourcePeer);
        String verifiedSourceConversation = acceptedConversation(verified, verifiedSourcePeer);
        String unverifiedTargetConversation = acceptedConversation(unverified, unverifiedTargetPeer);
        String verifiedTargetConversation = acceptedConversation(verified, verifiedTargetPeer);
        String unverifiedSourceBody = "forward source unverified " + randomHex(4);
        String verifiedSourceBody = "forward source verified " + randomHex(4);
        Response unverifiedSource = send(unverified, unverifiedSourceConversation, unverifiedSourceBody, null);
        Response verifiedSource = send(verified, verifiedSourceConversation, verifiedSourceBody, null);
        assertThat(unverifiedSource.status()).isEqualTo(201);
        assertThat(verifiedSource.status()).isEqualTo(201);
        String unverifiedSourceId = unverifiedSource.body().required("id").asText();
        String verifiedSourceId = verifiedSource.body().required("id").asText();

        publish(admin, codes, BusinessAction.DM_MESSAGE_FORWARD, "DENY", "ALLOW");
        long messagesBeforeUnverifiedDenied = messageCount();
        long unverifiedTargetNotifications = notificationCount(unverifiedTargetPeer.accountId);
        long outboxBeforeUnverifiedDenied = outboxCount();
        Response unverifiedDenied = denied(() -> forward(unverified, unverifiedSourceId, unverifiedTargetConversation), "dm.message.forward");
        assertThat(messageCount()).isEqualTo(messagesBeforeUnverifiedDenied);
        assertThat(unreadMessages(unverifiedTargetPeer, unverifiedTargetConversation)).isZero();
        assertThat(notificationCount(unverifiedTargetPeer.accountId)).isEqualTo(unverifiedTargetNotifications);
        assertThat(outboxCount()).isEqualTo(outboxBeforeUnverifiedDenied);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, unverifiedTargetConversation)).isZero();

        Response verifiedAllowed = forward(verified, verifiedSourceId, verifiedTargetConversation);
        assertThat(verifiedAllowed.status()).as("verified forward ALLOW: %s", verifiedAllowed.body()).isEqualTo(201);
        String verifiedForwardId = verifiedAllowed.body().path("items").path(0).path("id").asText();
        assertThat(verifiedAllowed.body().path("items").path(0).path("body").asText()).isEqualTo(verifiedSourceBody);
        assertThat(verifiedAllowed.body().path("items").path(0).path("forwardedFromMessageId").asText()).isEqualTo(verifiedSourceId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND id=UUID_TO_BIN(?) "
                        + "AND conversation_id=UUID_TO_BIN(?) AND forwarded_from_message_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verifiedForwardId, verifiedTargetConversation, verifiedSourceId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verifiedSourceConversation)).isEqualTo(1);

        publish(admin, codes, BusinessAction.DM_MESSAGE_FORWARD, "ALLOW", "DENY");
        Response unverifiedAllowed = forward(unverified, unverifiedSourceId, unverifiedTargetConversation);
        assertThat(unverifiedAllowed.status()).as("unverified forward ALLOW: %s", unverifiedAllowed.body()).isEqualTo(201);
        String unverifiedForwardId = unverifiedAllowed.body().path("items").path(0).path("id").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND id=UUID_TO_BIN(?) "
                        + "AND conversation_id=UUID_TO_BIN(?) AND forwarded_from_message_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, unverifiedForwardId, unverifiedTargetConversation, unverifiedSourceId)).isEqualTo(1);
        long messagesBeforeVerifiedDenied = messageCount();
        long verifiedTargetNotifications = notificationCount(verifiedTargetPeer.accountId);
        long verifiedOutboxBeforeDenied = outboxCount();
        Response verifiedDenied = denied(() -> forward(verified, verifiedSourceId, verifiedTargetConversation), "dm.message.forward");
        assertThat(messageCount()).isEqualTo(messagesBeforeVerifiedDenied);
        assertThat(unreadMessages(verifiedTargetPeer, verifiedTargetConversation)).isEqualTo(1);
        assertThat(notificationCount(verifiedTargetPeer.accountId)).isEqualTo(verifiedTargetNotifications);
        assertThat(outboxCount()).isEqualTo(verifiedOutboxBeforeDenied);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verifiedTargetConversation)).isEqualTo(1);
    }

    @Test
    void dmMessageSendWebSocketUsesTheSameIdentityPolicyAndLeavesNoDeniedFact() throws Exception {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        Session unverifiedPeer = registerAndLogin(SCHOOL);
        Session verifiedPeer = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        String unverifiedConversation = acceptedConversation(unverified, unverifiedPeer);
        String verifiedConversation = acceptedConversation(verified, verifiedPeer);
        publish(admin, codes, BusinessAction.DM_MESSAGE_SEND, "DENY", "ALLOW");

        WebSocket unverifiedSocket = socket(unverified);
        WebSocket verifiedSocket = socket(verified);
        try {
            long before = messageCount();
            long outboxBefore = outboxCount();
            DmFactSnapshot unverifiedWsBefore = dmFactSnapshot();
            String unverifiedDeniedId = com.feige.v2.kernel.id.PublicId.random().value();
            unverifiedSocket.sendText(chatSend(unverifiedConversation, unverifiedDeniedId, "WS denied").toString(), true)
                    .get(5, TimeUnit.SECONDS);
            JsonNode unverifiedDenied = nextFrame("chat.error", 10);
            assertThat(unverifiedDenied.path("clientMessageId").asText()).isEqualTo(unverifiedDeniedId);
            assertThat(unverifiedDenied.path("code").asText()).isEqualTo("SCHOOL_ACTION_DENIED");
            assertThat(unverifiedDenied.path("details").path("action").asText()).isEqualTo("dm.message.send");
            assertThat(messageCount()).isEqualTo(before);
            assertThat(outboxCount()).isEqualTo(outboxBefore);
            assertDmFactsUnchanged(unverifiedWsBefore, "dm.message.send WebSocket");

            String verifiedAllowedId = com.feige.v2.kernel.id.PublicId.random().value();
            verifiedSocket.sendText(chatSend(verifiedConversation, verifiedAllowedId, "WS verified allowed").toString(), true)
                    .get(5, TimeUnit.SECONDS);
            JsonNode verifiedAllowed = nextFrame("chat.ack", 10);
            assertThat(verifiedAllowed.path("clientMessageId").asText()).isEqualTo(verifiedAllowedId);
            String verifiedMessageId = verifiedAllowed.path("messageId").asText();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND id=UUID_TO_BIN(?) "
                            + "AND conversation_id=UUID_TO_BIN(?)", Integer.class, SCHOOL, verifiedMessageId, verifiedConversation))
                    .isEqualTo(1);

            publish(admin, codes, BusinessAction.DM_MESSAGE_SEND, "ALLOW", "DENY");
            String unverifiedAllowedId = com.feige.v2.kernel.id.PublicId.random().value();
            unverifiedSocket.sendText(chatSend(unverifiedConversation, unverifiedAllowedId, "WS unverified allowed").toString(), true)
                    .get(5, TimeUnit.SECONDS);
            JsonNode unverifiedAllowed = nextFrame("chat.ack", 10);
            assertThat(unverifiedAllowed.path("clientMessageId").asText()).isEqualTo(unverifiedAllowedId);
            assertThat(messageCount()).isEqualTo(before + 2);

            long beforeVerifiedDenied = messageCount();
            long verifiedOutboxBefore = outboxCount();
            DmFactSnapshot verifiedWsBefore = dmFactSnapshot();
            String verifiedDeniedId = com.feige.v2.kernel.id.PublicId.random().value();
            verifiedSocket.sendText(chatSend(verifiedConversation, verifiedDeniedId, "WS verified denied").toString(), true)
                    .get(5, TimeUnit.SECONDS);
            JsonNode verifiedDenied = nextFrame("chat.error", 10);
            assertThat(verifiedDenied.path("clientMessageId").asText()).isEqualTo(verifiedDeniedId);
            assertThat(verifiedDenied.path("code").asText()).isEqualTo("SCHOOL_ACTION_DENIED");
            assertThat(verifiedDenied.path("details").path("action").asText()).isEqualTo("dm.message.send");
            assertThat(messageCount()).isEqualTo(beforeVerifiedDenied);
            assertThat(outboxCount()).isEqualTo(verifiedOutboxBefore);
            assertDmFactsUnchanged(verifiedWsBefore, "dm.message.send WebSocket");
        } finally {
            unverifiedSocket.abort();
            verifiedSocket.abort();
        }
    }

    @Test
    void dmMessageReceivePolicyIsAppliedBeforeWebSocketPush() throws Exception {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL, "OFF", "Task11h enable student verification", codes);
        Session unverifiedRecipient = registerAndLogin(SCHOOL);
        Session verifiedRecipient = registerAndLogin(SCHOOL);
        Session unverifiedSender = registerAndLogin(SCHOOL);
        Session verifiedSender = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRecipient, admin, codes);
        String unverifiedConversation = acceptedConversation(unverifiedSender, unverifiedRecipient);
        String verifiedConversation = acceptedConversation(verifiedSender, verifiedRecipient);
        publish(admin, codes, BusinessAction.DM_MESSAGE_RECEIVE, "DENY", "ALLOW");

        WebSocket unverifiedSocket = socket(unverifiedRecipient);
        WebSocket verifiedSocket = null;
        try {
            long beforeDenied = messageCount();
            long outboxBeforeDenied = outboxCount();
            String unverifiedDeniedBody = "denied receive no ws push " + randomHex(4);
            Response unverifiedDenied = deniedRecipient(() -> send(unverifiedSender, unverifiedConversation, unverifiedDeniedBody, null), "dm.message.receive");
            assertThat(messageCount()).isEqualTo(beforeDenied);
            assertThat(outboxCount()).isEqualTo(outboxBeforeDenied);
            Response unverifiedRefresh = unverifiedRecipient.get("/api/v2/dm/conversations/" + unverifiedConversation + "/messages");
            assertThat(unverifiedRefresh.status()).isEqualTo(200);
            assertThat(unverifiedRefresh.body().toString()).doesNotContain(unverifiedDeniedBody);
            Response unverifiedInboxRefresh = unverifiedRecipient.get("/api/v2/dm/conversations");
            assertThat(unverifiedInboxRefresh.status()).isEqualTo(200);
            assertThat(unverifiedInboxRefresh.body().toString()).doesNotContain(unverifiedDeniedBody);
            assertNoChatMessage(unverifiedConversation, 3500);

            unverifiedSocket.abort();
            unverifiedSocket = socket(unverifiedRecipient);
            assertNoChatMessage(unverifiedConversation, 3500);
            assertThat(messageCount()).isEqualTo(beforeDenied);
            assertThat(outboxCount()).isEqualTo(outboxBeforeDenied);

            String verifiedAllowedBody = "verified receive ws push " + randomHex(4);
            verifiedSocket = socket(verifiedRecipient);
            Response verifiedAllowed = send(verifiedSender, verifiedConversation, verifiedAllowedBody, null);
            assertThat(verifiedAllowed.status()).isEqualTo(201);
            JsonNode verifiedFrame = nextFrame("chat.message", 10);
            assertThat(verifiedFrame.path("message").path("conversationId").asText()).isEqualTo(verifiedConversation);
            assertThat(verifiedFrame.path("message").path("body").asText()).isEqualTo(verifiedAllowedBody);
            verifiedSocket.abort();
            receivedFrames.clear();

            String pendingBeforeDenyBody = "offline backlog must recheck receive policy " + randomHex(4);
            Response pendingBeforeDeny = send(verifiedSender, verifiedConversation, pendingBeforeDenyBody, null);
            assertThat(pendingBeforeDeny.status()).isEqualTo(201);
            String pendingBeforeDenyId = pendingBeforeDeny.body().required("id").asText();
            assertThat(jdbc.queryForObject("SELECT delivered_at IS NULL FROM direct_message WHERE tenant_id=? "
                            + "AND id=UUID_TO_BIN(?)", Boolean.class, SCHOOL, pendingBeforeDenyId)).isTrue();

            publish(admin, codes, BusinessAction.DM_MESSAGE_RECEIVE, "ALLOW", "DENY");
            verifiedSocket = socket(verifiedRecipient);
            receivedFrames.clear();
            long pendingUnreadBeforeReconnect = unreadMessages(verifiedRecipient, verifiedConversation);
            DmFactSnapshot pendingBeforeReconnectFacts = dmFactSnapshot();
            assertNoChatMessage(verifiedConversation, 3500);
            assertDmFactsUnchanged(pendingBeforeReconnectFacts, "dm.message.receive reconnect backlog");
            assertThat(jdbc.queryForObject("SELECT delivered_at IS NULL FROM direct_message WHERE tenant_id=? "
                            + "AND id=UUID_TO_BIN(?)", Boolean.class, SCHOOL, pendingBeforeDenyId)).isTrue();
            assertThat(unreadMessages(verifiedRecipient, verifiedConversation)).isEqualTo(pendingUnreadBeforeReconnect);
            String unverifiedAllowedBody = "unverified receive ws push " + randomHex(4);
            Response unverifiedAllowed = send(unverifiedSender, unverifiedConversation, unverifiedAllowedBody, null);
            assertThat(unverifiedAllowed.status()).isEqualTo(201);
            JsonNode unverifiedFrame = nextFrame("chat.message", 10);
            assertThat(unverifiedFrame.path("message").path("conversationId").asText()).isEqualTo(unverifiedConversation);
            assertThat(unverifiedFrame.path("message").path("body").asText()).isEqualTo(unverifiedAllowedBody);

            long verifiedBeforeDenied = messageCount();
            long verifiedOutboxBeforeDenied = outboxCount();
            String verifiedDeniedBody = "verified receive denied no ws push " + randomHex(4);
            String verifiedDeniedConversation = acceptedConversation(verifiedSender, verifiedRecipient);
            Response verifiedDenied = deniedRecipient(() -> send(verifiedSender, verifiedDeniedConversation, verifiedDeniedBody, null), "dm.message.receive");
            assertThat(messageCount()).isEqualTo(verifiedBeforeDenied);
            assertThat(outboxCount()).isEqualTo(verifiedOutboxBeforeDenied);
            Response verifiedRefresh = verifiedRecipient.get("/api/v2/dm/conversations/" + verifiedDeniedConversation + "/messages");
            assertThat(verifiedRefresh.status()).isEqualTo(200);
            assertThat(verifiedRefresh.body().toString()).doesNotContain(verifiedDeniedBody);
            Response verifiedInboxRefresh = verifiedRecipient.get("/api/v2/dm/conversations");
            assertThat(verifiedInboxRefresh.status()).isEqualTo(200);
            assertThat(verifiedInboxRefresh.body().toString()).doesNotContain(verifiedDeniedBody);
            assertNoChatMessage(verifiedDeniedConversation, 3500);

            verifiedSocket.abort();
            verifiedSocket = socket(verifiedRecipient);
            assertNoChatMessage(verifiedDeniedConversation, 3500);
            assertThat(messageCount()).isEqualTo(verifiedBeforeDenied);
            assertThat(outboxCount()).isEqualTo(verifiedOutboxBeforeDenied);
        } finally {
            unverifiedSocket.abort();
            verifiedSocket.abort();
        }
    }

    private WebSocket socket(Session session) throws Exception {
        return client.newWebSocketBuilder().subprotocols(session.accessToken)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"), new WebSocket.Listener() {
                    private final StringBuilder fragments = new StringBuilder();

                    @Override
                    public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        fragments.append(data);
                        if (last) {
                            receivedFrames.add(fragments.toString());
                            fragments.setLength(0);
                        }
                        webSocket.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);
    }

    private ObjectNode chatSend(String conversationId, String clientMessageId, String text) {
        return body().put("type", "chat.send").put("conversationId", conversationId)
                .put("clientMessageId", clientMessageId).put("kind", "TEXT").put("body", text);
    }

    private JsonNode nextFrame(String type, int timeoutSeconds) throws Exception {
        long deadline = System.nanoTime() + timeoutSeconds * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll();
            if (frame != null) {
                JsonNode node = json.readTree(frame);
                if (type.equals(node.path("type").asText())) return node;
                continue;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("超时未收到 WS 帧 " + type + "；已收帧=" + receivedFrames);
    }

    private void assertNoChatMessage(String conversationId, long timeoutMillis) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll();
            if (frame == null) {
                Thread.sleep(25);
                continue;
            }
            JsonNode node = json.readTree(frame);
            assertThat("chat.message".equals(node.path("type").asText())
                    && conversationId.equals(node.path("message").path("conversationId").asText()))
                    .as("DENY must not push a chat.message frame: %s", node).isFalse();
        }
    }

    private Response forward(Session sender, String sourceMessageId, String targetConversationId) {
        ObjectNode request = body().put("messageId", sourceMessageId);
        request.putArray("targetConversationIds").add(targetConversationId);
        return sender.post("/api/v2/dm/messages/forward", request);
    }

    private String acceptedConversation(Session sender, Session recipient) {
        Response opened = open(sender, recipient);
        assertThat(opened.status()).as("open prerequisite: %s", opened.body()).isEqualTo(201);
        String conversationId = opened.body().required("id").asText();
        Response accepted = recipient.post("/api/v2/dm/conversations/" + conversationId + "/request-accept", body());
        assertThat(accepted.status()).as("accept prerequisite: %s", accepted.body()).isEqualTo(200);
        assertThat(pendingRequest(conversationId)).isFalse();
        return conversationId;
    }

    private Response send(Session sender, String conversationId, String text, String replyToMessageId) {
        ObjectNode request = body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                .put("kind", "TEXT").put("body", text);
        if (replyToMessageId != null) request.put("replyToMessageId", replyToMessageId);
        return sender.post("/api/v2/dm/conversations/" + conversationId + "/messages", request);
    }

    private Response open(Session sender, Session recipient) {
        return sender.post("/api/v2/dm/conversations", body().put("peerUserId", recipient.accountId).put("source", "PROFILE"));
    }

    private void publish(Session admin, TotpCodes codes, BusinessAction target,
                         String unverified, String verified) {
        String path = "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace";
        Response loaded = admin.get(path);
        assertThat(loaded.status()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        JsonNode previousConfig = loaded.body().path("current").path("proposal").path("actions");
        ObjectNode actions = previousConfig.isObject() ? (ObjectNode) previousConfig.deepCopy() : body();
        JsonNode targetConfig = actions.path(target.key);
        ObjectNode targetColumns = targetConfig.isObject() ? (ObjectNode) targetConfig : body();
        targetColumns.put("unverified", unverified).put("verified", verified);
        actions.set(target.key, targetColumns);
        JsonNode previousRows = loaded.body().path("actions");
        var expectedDirectory = Arrays.stream(BusinessAction.values()).map(action -> action.key).collect(java.util.stream.Collectors.toSet());
        var actualDirectory = new HashSet<String>();
        for (JsonNode row : previousRows) actualDirectory.add(row.path("key").asText());
        assertThat(previousRows).hasSize(BusinessAction.values().length);
        assertThat(actualDirectory).hasSize(BusinessAction.values().length).containsExactlyInAnyOrderElementsOf(expectedDirectory);
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", "Task11h " + target.key)
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", actions);
        Response saved = admin.post(path, save);
        assertThat(saved.status()).as("save %s: %s", target.key, saved.body()).isEqualTo(200);
        assertThat(saved.body().required("draftVersion").asLong()).isGreaterThan(draftVersion);
        Response published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", "Task11h publish " + target.key).put("otpCode", codes.next()));
        assertThat(published.status()).as("publish %s: %s", target.key, published.body()).isEqualTo(200);
        assertThat(published.body().path("policyVersion").asLong()).isEqualTo(version + 1);
        Response effective = admin.get(path);
        assertThat(effective.status()).isEqualTo(200);
        assertThat(effective.body().path("policyVersion").asLong()).isEqualTo(published.body().path("policyVersion").asLong());
        assertThat(effective.body().path("current").path("proposal").path("mode").asText()).isEqualTo("OFF");
        assertThat(effective.body().path("current").path("proposal").path("studentVerificationEnabled").asBoolean()).isTrue();
        assertThat(effective.body().path("current").path("proposal").path("actions")).isEqualTo(actions);
        assertThat(effective.body().path("actions")).hasSize(BusinessAction.values().length);
        var effectiveDirectory = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) effectiveDirectory.add(row.path("key").asText());
        assertThat(effectiveDirectory).hasSize(BusinessAction.values().length).containsExactlyInAnyOrderElementsOf(expectedDirectory);
        for (BusinessAction action : BusinessAction.values()) {
            if (action.wiring != BusinessAction.Wiring.CONFIGURABLE) continue;
            JsonNode row = findAction(effective.body().path("actions"), action.key);
            assertThat(row.path("unverified").path("outcome").asText()).isEqualTo(action == target
                    ? "DENY".equals(unverified) ? "DENIED" : "CONTINUE"
                    : findAction(previousRows, action.key).path("unverified").path("outcome").asText());
            assertThat(row.path("verified").path("outcome").asText()).isEqualTo(action == target
                    ? "DENY".equals(verified) ? "DENIED" : "CONTINUE"
                    : findAction(previousRows, action.key).path("verified").path("outcome").asText());
        }
    }

    private void assertActionDenied(Response response, String action) {
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private Response denied(Supplier<Response> request, String action) {
        DmFactSnapshot before = dmFactSnapshot();
        Response response = request.get();
        assertActionDenied(response, action);
        assertDmFactsUnchanged(before, action);
        return response;
    }

    /** 收件方拒绝故意不回显 action key，以免让发起方枚举对方账户/准入状态。 */
    private Response deniedRecipient(Supplier<Response> request, String action) {
        DmFactSnapshot before = dmFactSnapshot();
        Response response = request.get();
        assertThat(response.status()).as("%s recipient denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("CONTACT_UNAVAILABLE");
        assertThat(response.body().toString()).doesNotContain(action);
        assertDmFactsUnchanged(before, action);
        return response;
    }

    private void assertHistoryDeniedInbox(Session viewer, String conversationId, String secretPreview) {
        Response inbox = viewer.get("/api/v2/dm/conversations");
        assertThat(inbox.status()).as("history-read DENY inbox: %s", inbox.body()).isEqualTo(200);
        assertThat(inbox.body().toString()).doesNotContain(secretPreview);
        JsonNode row = null;
        for (JsonNode candidate : inbox.body().path("items")) {
            if (conversationId.equals(candidate.path("id").asText())) {
                row = candidate;
                break;
            }
        }
        if (row != null) {
            assertThat(row.path("lastMessagePreview").isMissingNode() || row.path("lastMessagePreview").isNull()
                    || row.path("lastMessagePreview").asText().isBlank()).isTrue();
            assertThat(row.path("unreadCount").asLong()).isZero();
        }
        Response unreadSummary = viewer.get("/api/v2/dm/unread-summary");
        assertThat(unreadSummary.status()).isEqualTo(200);
        assertThat(unreadSummary.body().path("totalUnread").asLong()).isZero();
        assertThat(unreadSummary.body().path("unreadConversations").asLong()).isZero();
        assertThat(unreadSummary.body().toString()).doesNotContain(secretPreview);
    }

    private record DmFactSnapshot(List<String> conversations, List<String> messages, long unreadMessages,
                                  List<String> notifications, List<String> outboxEvents) { }

    private DmFactSnapshot dmFactSnapshot() {
        List<String> conversations = jdbc.query("SELECT CONCAT_WS('|',HEX(id),tenant_id,HEX(participant_a),HEX(participant_b),"
                        + "COALESCE(HEX(last_message_id),''),COALESCE(DATE_FORMAT(last_message_at,'%Y-%m-%dT%H:%i:%s.%f'),''),"
                        + "pending_request,request_hidden,COALESCE(HEX(opener_id),''),version) "
                        + "FROM conversation WHERE tenant_id=? ORDER BY id",
                (rs, row) -> rs.getString(1), SCHOOL);
        List<String> messages = jdbc.query("SELECT CONCAT_WS('|',HEX(id),HEX(conversation_id),HEX(sender_id),client_message_id,"
                        + "COALESCE(DATE_FORMAT(delivered_at,'%Y-%m-%dT%H:%i:%s.%f'),''),"
                        + "COALESCE(DATE_FORMAT(read_at,'%Y-%m-%dT%H:%i:%s.%f'),''),"
                        + "COALESCE(DATE_FORMAT(recalled_at,'%Y-%m-%dT%H:%i:%s.%f'),''),COALESCE(SHA2(body_ciphertext,256),'')) "
                        + "FROM direct_message WHERE tenant_id=? ORDER BY id",
                (rs, row) -> rs.getString(1), SCHOOL);
        long unread = jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND read_at IS NULL "
                + "AND recalled_at IS NULL", Long.class, SCHOOL);
        List<String> notifications = jdbc.query("SELECT CONCAT_WS('|',HEX(id),HEX(recipient_id),dedupe_key,kind,masked,"
                        + "COALESCE(target_type,''),COALESCE(HEX(target_id),''),"
                        + "COALESCE(DATE_FORMAT(read_at,'%Y-%m-%dT%H:%i:%s.%f'),''),"
                        + "COALESCE(SHA2(title_ciphertext,256),''),COALESCE(SHA2(body_ciphertext,256),'')) "
                        + "FROM notification WHERE tenant_id=? ORDER BY id",
                (rs, row) -> rs.getString(1), SCHOOL);
        List<String> outboxEvents = jdbc.query("SELECT CONCAT_WS('|',HEX(id),event_id,event_type,event_version,aggregate_type,"
                        + "aggregate_id,COALESCE(tenant_id,''),producer,queue_name,priority,payload_hash,status,attempts,"
                        + "COALESCE(DATE_FORMAT(next_retry_at,'%Y-%m-%dT%H:%i:%s.%f'),''),COALESCE(lease_owner,''),"
                        + "COALESCE(DATE_FORMAT(lease_until,'%Y-%m-%dT%H:%i:%s.%f'),''),COALESCE(last_error,''),"
                        + "COALESCE(DATE_FORMAT(published_at,'%Y-%m-%dT%H:%i:%s.%f'),''),version) "
                        + "FROM outbox_event WHERE tenant_id=? ORDER BY id",
                (rs, row) -> rs.getString(1), SCHOOL);
        return new DmFactSnapshot(conversations, messages, unread, notifications, outboxEvents);
    }

    private void assertDmFactsUnchanged(DmFactSnapshot before, String action) {
        assertThat(dmFactSnapshot()).as("%s DENY must not alter conversation/inbox, message/read/unread, notification or outbox facts", action)
                .isEqualTo(before);
    }

    private JsonNode findAction(JsonNode rows, String key) {
        for (JsonNode row : rows) if (key.equals(row.path("key").asText())) return row;
        throw new AssertionError("missing action " + key);
    }

    private long conversationCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private long messageCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private long unreadMessages(Session recipient, String conversationId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?) "
                        + "AND sender_id<>UUID_TO_BIN(?) AND read_at IS NULL AND recalled_at IS NULL",
                Long.class, SCHOOL, conversationId, recipient.accountId);
    }

    private boolean pendingRequest(String conversationId) {
        return jdbc.queryForObject("SELECT pending_request FROM conversation WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                Boolean.class, SCHOOL, conversationId);
    }

    private long notificationCount(String accountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?)",
                Long.class, SCHOOL, accountId);
    }

    private long outboxCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=?", Long.class, SCHOOL);
    }

    @AfterEach
    void restorePolicyBaseline() {
        if (policyBaseline == null) return;
        String path = "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace";
        Response loaded = policySnapshotAdmin.get(path);
        assertThat(loaded.status()).as("load policy for baseline restore: %s", loaded.body()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", "Task11h restore exact baseline")
                .put("mode", policyBaseline.path("mode").asText())
                .put("studentVerificationEnabled", policyBaseline.path("studentVerificationEnabled").asBoolean());
        save.set("actions", policyBaseline.path("actions").deepCopy());
        Response saved = policySnapshotAdmin.post(path, save);
        assertThat(saved.status()).as("save policy baseline: %s", saved.body()).isEqualTo(200);
        Response published = policySnapshotAdmin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", "Task11h publish exact baseline")
                .put("otpCode", policySnapshotCodes.next()));
        assertThat(published.status()).as("publish policy baseline: %s", published.body()).isEqualTo(200);
        Response restored = policySnapshotAdmin.get(path);
        assertThat(restored.status()).isEqualTo(200);
        assertThat(restored.body().path("current").path("proposal")).isEqualTo(policyBaseline);
        policyBaseline = null;
        receivedFrames.clear();
    }

}
