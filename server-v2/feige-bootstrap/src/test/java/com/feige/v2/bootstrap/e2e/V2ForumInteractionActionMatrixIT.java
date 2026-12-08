package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;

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

/** 评论和互动九动作策略的真实 HTTP 与 MySQL 行为矩阵。 */
class V2ForumInteractionActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7631L;
    private final Set<BusinessAction> changedPolicyActions = new LinkedHashSet<>();

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11g-interaction-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11g-interaction-action-matrix");

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of(
                "feige.v2.security.anon.persona-secret", "task-11g-test-persona-secret-with-at-least-32-bytes"));
        props.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8");
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @BeforeEach
    void policyStartsWithOnlyAllowingActionRows() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        Response workspace = admin.get("/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace");
        assertThat(workspace.status()).isEqualTo(200);
        assertPolicyRows(workspace.body(), null, "ALLOW", "ALLOW");
        publish(admin, codes, null, "ALLOW", "ALLOW");
    }

    @AfterEach
    void restoreChangedActionsWithoutResettingOtherRows() {
        if (changedPolicyActions.isEmpty()) return;
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        for (BusinessAction action : changedPolicyActions) {
            publish(admin, codes, action, "ALLOW", "ALLOW");
        }
        changedPolicyActions.clear();
    }

    @Test
    void firstLevelCommentsCannotBeAnonymousRegardlessOfActionPolicy() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        publish(admin, codes, BusinessAction.FORUM_COMMENT_ANONYMOUS, "DENY", "ALLOW");
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        String contentId = publishApprovedText(registerAndLogin(SCHOOL), admin, "task11g-anon-" + randomHex(6));

        int commentsBeforeRejectedWrites = jdbc.queryForObject(
                "SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL);
        Response denied = anonymousComment(unverified, contentId, "anonymous denied " + randomHex(5));
        assertAnonymousCommentRejected(denied);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL))
                .as("rejected anonymous comment leaves no row").isEqualTo(commentsBeforeRejectedWrites);
        publish(admin, codes, BusinessAction.FORUM_COMMENT_ANONYMOUS, "ALLOW", "ALLOW");
        Response verifiedRejected = anonymousComment(verified, contentId, "verified anonymous rejected " + randomHex(5));
        assertAnonymousCommentRejected(verifiedRejected);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL))
                .as("allowing the legacy anonymous-comment policy cannot create anonymous comments")
                .isEqualTo(commentsBeforeRejectedWrites);
        publish(admin, codes, BusinessAction.FORUM_COMMENT_ANONYMOUS, "ALLOW", "ALLOW");
    }

    @Test
    void replyCreatePolicyIsIndependentFromRootCommentPolicy() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        publish(admin, codes, BusinessAction.FORUM_REPLY_CREATE, "DENY", "ALLOW");
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        Session author = registerAndLogin(SCHOOL);
        String contentId = publishApprovedText(author, admin, "task11g-reply-" + randomHex(6));
        Response root = unverified.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "reply matrix root " + randomHex(4)).put("anonymous", false));
        assertThat(root.status()).as("FORUM_COMMENT_CREATE remains allowed: %s", root.body()).isEqualTo(201);
        String rootId = root.body().required("id").asText();
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=? AND parent_id IS NOT NULL",
                Integer.class, SCHOOL);
        int notificationBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL);
        int outboxBefore = outboxCount();
        Response denied = unverified.post("/api/v2/comments/" + rootId + "/replies",
                body().put("body", "reply denied " + randomHex(4)));
        assertActionDenied(denied, "forum.reply.create");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=? AND parent_id IS NOT NULL",
                Integer.class, SCHOOL)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(notificationBefore);
        assertThat(outboxCount()).isEqualTo(outboxBefore);

        publish(admin, codes, BusinessAction.FORUM_REPLY_CREATE, "ALLOW", "DENY");
        int verifiedRepliesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=? AND parent_id IS NOT NULL",
                Integer.class, SCHOOL);
        int verifiedNotificationsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL);
        int verifiedOutboxBefore = outboxCount();
        Response verifiedDenied = verified.post("/api/v2/comments/" + rootId + "/replies",
                body().put("body", "verified reply denied " + randomHex(4)));
        assertActionDenied(verifiedDenied, "forum.reply.create");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=? AND parent_id IS NOT NULL",
                Integer.class, SCHOOL)).isEqualTo(verifiedRepliesBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(verifiedNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(verifiedOutboxBefore);
        Response allowed = unverified.post("/api/v2/comments/" + rootId + "/replies",
                body().put("body", "reply allowed " + randomHex(4)));
        assertThat(allowed.status()).as("reply allowed after independent column switch: %s", allowed.body()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE id=UUID_TO_BIN(?) AND parent_id=UUID_TO_BIN(?)",
                Integer.class, allowed.body().required("id").asText(), rootId)).isEqualTo(1);
        publish(admin, codes, BusinessAction.FORUM_REPLY_CREATE, "DENY", "ALLOW");
        Response verifiedAllowed = verified.post("/api/v2/comments/" + rootId + "/replies",
                body().put("body", "verified reply allowed " + randomHex(4)));
        assertThat(verifiedAllowed.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE id=UUID_TO_BIN(?) AND parent_id=UUID_TO_BIN(?)",
                Integer.class, verifiedAllowed.body().required("id").asText(), rootId)).isEqualTo(1);
        publish(admin, codes, BusinessAction.FORUM_REPLY_CREATE, "ALLOW", "ALLOW");
    }

    @Test
    void rootCommentAndMentionPoliciesOnlyGateTheirMatchingInputs() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        Session recipient = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        String contentId = publishApprovedText(registerAndLogin(SCHOOL), admin, "task11g-mention-" + randomHex(6));
        assertThat(unverified.post("/api/v2/follows", body().put("targetUserId", recipient.accountId).put("follow", true)).status())
                .isEqualTo(200);
        assertThat(verified.post("/api/v2/follows", body().put("targetUserId", recipient.accountId).put("follow", true)).status())
                .isEqualTo(200);

        publish(admin, codes, BusinessAction.FORUM_COMMENT_CREATE, "DENY", "ALLOW");
        int commentsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL);
        int notificationsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL);
        int outboxBefore = outboxCount();
        Response rootDenied = unverified.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "ordinary comment denied " + randomHex(4)).put("anonymous", false));
        assertActionDenied(rootDenied, "forum.comment.create");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(commentsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(notificationsBefore);
        assertThat(outboxCount()).isEqualTo(outboxBefore);
        Response verifiedAllowed = verified.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "ordinary comment allowed " + randomHex(4)).put("anonymous", false));
        assertThat(verifiedAllowed.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE id=UUID_TO_BIN(?) AND tenant_id=?",
                Integer.class, verifiedAllowed.body().required("id").asText(), SCHOOL)).isEqualTo(1);
        publish(admin, codes, BusinessAction.FORUM_COMMENT_CREATE, "ALLOW", "DENY");
        int reverseCommentsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL);
        int reverseNotificationsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL);
        int reverseOutboxBefore = outboxCount();
        Response reverseDenied = verified.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "verified comment denied " + randomHex(4)).put("anonymous", false));
        assertActionDenied(reverseDenied, "forum.comment.create");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(reverseCommentsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(reverseNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(reverseOutboxBefore);
        Response reverseAllowed = unverified.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "unverified comment allowed " + randomHex(4)).put("anonymous", false));
        assertThat(reverseAllowed.status()).isEqualTo(201);
        publish(admin, codes, BusinessAction.FORUM_COMMENT_CREATE, "ALLOW", "ALLOW");

        publish(admin, codes, BusinessAction.FORUM_MENTION, "DENY", "ALLOW");
        Response ordinaryAllowed = unverified.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "without mention " + randomHex(4)).put("anonymous", false));
        assertThat(ordinaryAllowed.status()).as("FORUM_MENTION does not gate a request without targets: %s", ordinaryAllowed.body())
                .isEqualTo(201);
        String recipientHandle = jdbc.queryForObject("SELECT display_name FROM account WHERE id=UUID_TO_BIN(?)",
                String.class, recipient.accountId);
        assertThat(recipientHandle).isNotBlank();
        String text = "@" + recipientHandle;
        ObjectNode mention = body().put("userId", recipient.accountId).put("start", 0).put("end", text.length());
        ObjectNode mentioned = body().put("body", text).put("anonymous", false);
        mentioned.putArray("mentions").add(mention);
        int notificationBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, recipient.accountId);
        int mentionOutboxBefore = jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=?",
                Integer.class, SCHOOL);
        int commentBefore = jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL);
        Response mentionDenied = unverified.post("/api/v2/contents/" + contentId + "/comments", mentioned);
        assertActionDenied(mentionDenied, "forum.mention");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(commentBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, recipient.accountId)).isEqualTo(notificationBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=?",
                Integer.class, SCHOOL)).isEqualTo(mentionOutboxBefore);

        publish(admin, codes, BusinessAction.FORUM_MENTION, "DENY", "ALLOW");
        ObjectNode verifiedMention = body().put("body", text).put("anonymous", false);
        verifiedMention.putArray("mentions").add(body().put("userId", recipient.accountId).put("start", 0).put("end", text.length()));
        Response mentionAllowed = verified.post("/api/v2/contents/" + contentId + "/comments", verifiedMention);
        assertThat(mentionAllowed.status()).as("mention target ALLOW: %s", mentionAllowed.body()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE id=UUID_TO_BIN(?) AND tenant_id=?",
                Integer.class, mentionAllowed.body().required("id").asText(), SCHOOL)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND target_type='COMMENT' AND target_id=UUID_TO_BIN(?) AND kind='MENTION'",
                Integer.class, SCHOOL, recipient.accountId, mentionAllowed.body().required("id").asText()))
                .as("the allowed mention emits its comment-targeted system notification").isEqualTo(1);
        publish(admin, codes, BusinessAction.FORUM_MENTION, "ALLOW", "DENY");
        ObjectNode reverseMentionAllowedRequest = body().put("body", text).put("anonymous", false);
        reverseMentionAllowedRequest.putArray("mentions").add(body().put("userId", recipient.accountId)
                .put("start", 0).put("end", text.length()));
        Response reverseMentionAllowed = unverified.post("/api/v2/contents/" + contentId + "/comments",
                reverseMentionAllowedRequest);
        assertThat(reverseMentionAllowed.status()).isEqualTo(201);
        ObjectNode reverseMentionDeniedRequest = body().put("body", text).put("anonymous", false);
        reverseMentionDeniedRequest.putArray("mentions").add(body().put("userId", recipient.accountId)
                .put("start", 0).put("end", text.length()));
        int verifiedMentionCommentsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL);
        int verifiedMentionNotificationsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL);
        int verifiedMentionOutboxBefore = outboxCount();
        Response reverseMentionDenied = verified.post("/api/v2/contents/" + contentId + "/comments",
                reverseMentionDeniedRequest);
        assertActionDenied(reverseMentionDenied, "forum.mention");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(verifiedMentionCommentsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(verifiedMentionNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(verifiedMentionOutboxBefore);
        publish(admin, codes, BusinessAction.FORUM_MENTION, "ALLOW", "ALLOW");
    }

    @Test
    void reactionAndAuthorFollowActionsGateTheirOwnHttpWrites() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        Session author = registerAndLogin(SCHOOL);
        String contentId = publishApprovedText(author, admin, "task11g-react-" + randomHex(6));

        publish(admin, codes, BusinessAction.FORUM_REACT, "DENY", "ALLOW");
        Response reactDenied = unverified.post("/api/v2/reactions", body().put("targetType", "CONTENT")
                .put("targetId", contentId).put("kind", "LIKE"));
        assertActionDenied(reactDenied, "forum.react");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND target_id=UUID_TO_BIN(?) AND kind='LIKE'",
                Integer.class, SCHOOL, contentId)).isZero();
        publish(admin, codes, BusinessAction.FORUM_REACT, "ALLOW", "DENY");
        Response liked = unverified.post("/api/v2/reactions", body().put("targetType", "CONTENT")
                .put("targetId", contentId).put("kind", "LIKE"));
        assertThat(liked.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND target_id=UUID_TO_BIN(?) AND kind='LIKE' AND revoked_at IS NULL",
                Integer.class, SCHOOL, contentId)).isEqualTo(1);
        int verifiedReactionRowsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND target_id=UUID_TO_BIN(?) AND kind='LIKE'",
                Integer.class, SCHOOL, contentId);
        int verifiedReactionNotificationsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL);
        int verifiedReactionOutboxBefore = outboxCount();
        Response verifiedDenied = verified.post("/api/v2/reactions", body().put("targetType", "CONTENT")
                .put("targetId", contentId).put("kind", "LIKE"));
        assertActionDenied(verifiedDenied, "forum.react");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND account_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?) AND kind='LIKE'",
                Integer.class, SCHOOL, verified.accountId, contentId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND target_id=UUID_TO_BIN(?) AND kind='LIKE'",
                Integer.class, SCHOOL, contentId)).isEqualTo(verifiedReactionRowsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(verifiedReactionNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(verifiedReactionOutboxBefore);
        Response repeatedLike = unverified.post("/api/v2/reactions", body().put("targetType", "CONTENT")
                .put("targetId", contentId).put("kind", "LIKE"));
        assertThat(repeatedLike.status()).isEqualTo(201);
        assertThat(repeatedLike.body().path("id").asText()).isEqualTo(liked.body().path("id").asText());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND account_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?) AND kind='LIKE'",
                Integer.class, SCHOOL, unverified.accountId, contentId)).isEqualTo(1);
        Response unreacted = unverified.delete("/api/v2/reactions/" + liked.body().required("id").asText());
        assertThat(unreacted.status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND account_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?) AND kind='LIKE' AND revoked_at IS NOT NULL",
                Integer.class, SCHOOL, unverified.accountId, contentId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND account_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?) AND kind='LIKE' AND revoked_at IS NULL",
                Integer.class, SCHOOL, unverified.accountId, contentId)).isZero();
        publish(admin, codes, BusinessAction.FORUM_REACT, "ALLOW", "ALLOW");
        Response verifiedLike = verified.post("/api/v2/reactions", body().put("targetType", "CONTENT")
                .put("targetId", contentId).put("kind", "LIKE"));
        assertThat(verifiedLike.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE tenant_id=? AND account_id=UUID_TO_BIN(?) AND target_id=UUID_TO_BIN(?) AND kind='LIKE' AND revoked_at IS NULL",
                Integer.class, SCHOOL, verified.accountId, contentId)).isEqualTo(1);
        Response verifiedUnreacted = verified.delete("/api/v2/reactions/" + verifiedLike.body().required("id").asText());
        assertThat(verifiedUnreacted.status()).isEqualTo(204);

        long authorFollowerCount = relationshipFollowers(unverified, author.accountId);
        publish(admin, codes, BusinessAction.FORUM_FOLLOW_AUTHOR, "DENY", "ALLOW");
        int followNotificationBefore = notificationCount(author.accountId, "FOLLOW");
        int followOutboxBefore = outboxCount();
        Response followDenied = unverified.post("/api/v2/follows", body().put("targetUserId", author.accountId).put("follow", true));
        assertActionDenied(followDenied, "forum.follow_author");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?) AND revoked_at IS NULL",
                Integer.class, SCHOOL, unverified.accountId, author.accountId)).isZero();
        assertThat(notificationCount(author.accountId, "FOLLOW")).isEqualTo(followNotificationBefore);
        assertThat(outboxCount()).isEqualTo(followOutboxBefore);
        assertThat(relationshipFollowers(unverified, author.accountId)).isEqualTo(authorFollowerCount);
        publish(admin, codes, BusinessAction.FORUM_FOLLOW_AUTHOR, "ALLOW", "DENY");
        Response followed = unverified.post("/api/v2/follows", body().put("targetUserId", author.accountId).put("follow", true));
        assertThat(followed.status()).as("follow ALLOW: %s", followed.body()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?) AND revoked_at IS NULL",
                Integer.class, SCHOOL, unverified.accountId, author.accountId)).isEqualTo(1);
        assertThat(notificationCount(author.accountId, "FOLLOW")).isEqualTo(followNotificationBefore + 1);
        assertThat(outboxCount()).isGreaterThan(followOutboxBefore);
        publish(admin, codes, BusinessAction.FORUM_FOLLOW_AUTHOR, "DENY", "ALLOW");
        Response verifiedFollowed = verified.post("/api/v2/follows", body().put("targetUserId", author.accountId).put("follow", true));
        assertThat(verifiedFollowed.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?) AND revoked_at IS NULL",
                Integer.class, SCHOOL, verified.accountId, author.accountId)).isEqualTo(1);
        Response verifiedUnfollowed = verified.post("/api/v2/follows", body().put("targetUserId", author.accountId).put("follow", false));
        assertThat(verifiedUnfollowed.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?) AND revoked_at IS NOT NULL",
                Integer.class, SCHOOL, verified.accountId, author.accountId)).isEqualTo(1);
        publish(admin, codes, BusinessAction.FORUM_FOLLOW_AUTHOR, "ALLOW", "DENY");
        int verifiedFollowFactsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verified.accountId, author.accountId);
        int verifiedFollowNotificationsBefore = notificationCount(author.accountId, "FOLLOW");
        int verifiedFollowOutboxBefore = outboxCount();
        long verifiedFollowerCountBefore = relationshipFollowers(verified, author.accountId);
        Response verifiedFollowDenied = verified.post("/api/v2/follows", body().put("targetUserId", author.accountId).put("follow", true));
        assertActionDenied(verifiedFollowDenied, "forum.follow_author");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verified.accountId, author.accountId)).isEqualTo(verifiedFollowFactsBefore);
        assertThat(notificationCount(author.accountId, "FOLLOW")).isEqualTo(verifiedFollowNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(verifiedFollowOutboxBefore);
        assertThat(relationshipFollowers(verified, author.accountId)).isEqualTo(verifiedFollowerCountBefore);
        int notificationsAfterFollow = notificationCount(author.accountId, "FOLLOW");
        int outboxAfterFollow = outboxCount();
        Response repeatedFollow = unverified.post("/api/v2/follows", body().put("targetUserId", author.accountId).put("follow", true));
        assertThat(repeatedFollow.status()).isEqualTo(200);
        assertThat(repeatedFollow.body().path("following").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, unverified.accountId, author.accountId)).isEqualTo(1);
        assertThat(notificationCount(author.accountId, "FOLLOW")).isEqualTo(notificationsAfterFollow);
        assertThat(outboxCount()).isEqualTo(outboxAfterFollow);
        Response selfFollow = unverified.post("/api/v2/follows", body().put("targetUserId", unverified.accountId).put("follow", true));
        assertThat(selfFollow.status()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, unverified.accountId, unverified.accountId)).isZero();
        Response unfollowed = unverified.post("/api/v2/follows", body().put("targetUserId", author.accountId).put("follow", false));
        assertThat(unfollowed.status()).isEqualTo(200);
        assertThat(unfollowed.body().path("following").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE tenant_id=? AND follower_id=UUID_TO_BIN(?) AND followee_id=UUID_TO_BIN(?) AND revoked_at IS NOT NULL",
                Integer.class, SCHOOL, unverified.accountId, author.accountId)).isEqualTo(1);
        assertThat(relationshipFollowers(unverified, author.accountId)).isEqualTo(authorFollowerCount);
        assertThat(notificationCount(author.accountId, "FOLLOW")).isEqualTo(notificationsAfterFollow);
        assertThat(outboxCount()).isEqualTo(outboxAfterFollow);
        publish(admin, codes, BusinessAction.FORUM_FOLLOW_AUTHOR, "ALLOW", "ALLOW");
    }

    @Test
    void pollVoteAndPartyJoinActionsGateRealPublishedObjects() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        Session author = registerAndLogin(SCHOOL);
        ObjectNode pollCommand = body().put("kind", "POLL").put("body", "task11g poll " + randomHex(5))
                .put("visibility", "PUBLIC");
        pollCommand.putArray("pollOptions").add("option A").add("option B");
        Response poll = author.post("/api/v2/contents", pollCommand);
        assertThat(poll.status()).as("create real poll: %s", poll.body()).isEqualTo(201);
        String pollId = poll.body().required("id").asText();
        approveAsAdmin(admin, pollId, "Task11g publish poll");
        String optionId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM content_poll_option WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) ORDER BY option_index LIMIT 1",
                String.class, SCHOOL, pollId);
        assertThat(optionId).isNotBlank();

        publish(admin, codes, BusinessAction.FORUM_POLL_VOTE, "DENY", "ALLOW");
        Response voteDenied = unverified.post("/api/v2/contents/" + pollId + "/poll/vote", body().put("optionId", optionId));
        assertActionDenied(voteDenied, "forum.poll.vote");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, pollId)).isZero();
        publish(admin, codes, BusinessAction.FORUM_POLL_VOTE, "ALLOW", "DENY");
        Response voteAllowed = unverified.post("/api/v2/contents/" + pollId + "/poll/vote", body().put("optionId", optionId));
        assertThat(voteAllowed.status()).as("poll vote ALLOW: %s", voteAllowed.body()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND voter_id=UUID_TO_BIN(?) AND option_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, pollId, unverified.accountId, optionId)).isEqualTo(1);
        Response verifiedVoteDenied = verified.post("/api/v2/contents/" + pollId + "/poll/vote", body().put("optionId", optionId));
        assertActionDenied(verifiedVoteDenied, "forum.poll.vote");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND voter_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, pollId, verified.accountId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, pollId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND voter_id=UUID_TO_BIN(?) AND option_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, pollId, unverified.accountId, optionId)).isEqualTo(1);
        Response repeatedVote = unverified.post("/api/v2/contents/" + pollId + "/poll/vote", body().put("optionId", optionId));
        assertThat(repeatedVote.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND voter_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, pollId, unverified.accountId)).isEqualTo(1);
        String otherOptionId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM content_poll_option WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND id<>UUID_TO_BIN(?) ORDER BY option_index LIMIT 1",
                String.class, SCHOOL, pollId, optionId);
        Response changedVote = unverified.post("/api/v2/contents/" + pollId + "/poll/vote", body().put("optionId", otherOptionId));
        assertThat(changedVote.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT BIN_TO_UUID(option_id) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND voter_id=UUID_TO_BIN(?)",
                String.class, SCHOOL, pollId, unverified.accountId)).isEqualTo(otherOptionId);
        publish(admin, codes, BusinessAction.FORUM_POLL_VOTE, "DENY", "ALLOW");
        Response verifiedVoteAllowed = verified.post("/api/v2/contents/" + pollId + "/poll/vote", body().put("optionId", optionId));
        assertThat(verifiedVoteAllowed.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_poll_vote WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND voter_id=UUID_TO_BIN(?) AND option_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, pollId, verified.accountId, optionId)).isEqualTo(1);
        publish(admin, codes, BusinessAction.FORUM_POLL_VOTE, "ALLOW", "ALLOW");

        ObjectNode partyCommand = body().put("kind", "PARTY").put("body", "task11g party " + randomHex(5))
                .put("visibility", "PUBLIC");
        java.time.Instant starts = java.time.Instant.now().plusSeconds(3600);
        partyCommand.putObject("party").put("partyAt", starts.toString()).put("signupDeadlineAt", starts.minusSeconds(300).toString())
                .put("location", "图书馆南门").put("capacity", 4);
        Response party = author.post("/api/v2/contents", partyCommand);
        assertThat(party.status()).as("create real party: %s", party.body()).isEqualTo(201);
        String partyId = party.body().required("id").asText();
        approveAsAdmin(admin, partyId, "Task11g publish party");
        publish(admin, codes, BusinessAction.FORUM_PARTY_JOIN, "DENY", "ALLOW");
        int partyJoinNotificationsBefore = notificationCount(author.accountId, "PARTY_JOIN");
        int partyOutboxBefore = outboxCount();
        Response joinDenied = unverified.post("/api/v2/contents/" + partyId + "/party/join", body());
        assertActionDenied(joinDenied, "forum.party.join");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND withdrawn_at IS NULL",
                Integer.class, SCHOOL, partyId)).isZero();
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId)).isZero();
        assertThat(notificationCount(author.accountId, "PARTY_JOIN")).isEqualTo(partyJoinNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(partyOutboxBefore);
        publish(admin, codes, BusinessAction.FORUM_PARTY_JOIN, "ALLOW", "DENY");
        Response joined = unverified.post("/api/v2/contents/" + partyId + "/party/join", body());
        assertThat(joined.status()).as("party join ALLOW: %s", joined.body()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND account_id=UUID_TO_BIN(?) AND withdrawn_at IS NULL",
                Integer.class, SCHOOL, partyId, unverified.accountId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId)).isEqualTo(1);
        int partyJoinNotificationsAfter = notificationCount(author.accountId, "PARTY_JOIN");
        int partyOutboxAfter = outboxCount();
        assertThat(partyJoinNotificationsAfter).isEqualTo(partyJoinNotificationsBefore + 1);
        assertThat(partyOutboxAfter).isGreaterThan(partyOutboxBefore);
        Response verifiedJoinDenied = verified.post("/api/v2/contents/" + partyId + "/party/join", body());
        assertActionDenied(verifiedJoinDenied, "forum.party.join");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND account_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId, verified.accountId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND withdrawn_at IS NULL",
                Integer.class, SCHOOL, partyId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId)).isEqualTo(1);
        assertThat(notificationCount(author.accountId, "PARTY_JOIN")).isEqualTo(partyJoinNotificationsAfter);
        assertThat(outboxCount()).isEqualTo(partyOutboxAfter);
        Response repeatedJoin = unverified.post("/api/v2/contents/" + partyId + "/party/join", body());
        assertThat(repeatedJoin.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND account_id=UUID_TO_BIN(?) AND withdrawn_at IS NULL",
                Integer.class, SCHOOL, partyId, unverified.accountId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId)).isEqualTo(1);
        assertThat(notificationCount(author.accountId, "PARTY_JOIN")).isEqualTo(partyJoinNotificationsAfter);
        assertThat(outboxCount()).isEqualTo(partyOutboxAfter);
        Response quit = unverified.post("/api/v2/contents/" + partyId + "/party/quit", body());
        assertThat(quit.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND account_id=UUID_TO_BIN(?) AND withdrawn_at IS NOT NULL",
                Integer.class, SCHOOL, partyId, unverified.accountId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId)).isZero();
        assertThat(notificationCount(author.accountId, "PARTY_QUIT")).isEqualTo(1);
        assertThat(outboxCount()).isGreaterThan(partyOutboxAfter);
        int partyJoinNotificationsBeforeRejoin = notificationCount(author.accountId, "PARTY_JOIN");
        int partyOutboxBeforeRejoin = outboxCount();
        Response rejoined = unverified.post("/api/v2/contents/" + partyId + "/party/join", body());
        assertThat(rejoined.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND account_id=UUID_TO_BIN(?) AND withdrawn_at IS NULL",
                Integer.class, SCHOOL, partyId, unverified.accountId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId)).isEqualTo(1);
        assertThat(notificationCount(author.accountId, "PARTY_JOIN")).isEqualTo(partyJoinNotificationsBeforeRejoin + 1);
        assertThat(outboxCount()).isGreaterThan(partyOutboxBeforeRejoin);
        publish(admin, codes, BusinessAction.FORUM_PARTY_JOIN, "DENY", "ALLOW");
        Response verifiedJoined = verified.post("/api/v2/contents/" + partyId + "/party/join", body());
        assertThat(verifiedJoined.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_party_member WHERE tenant_id=? AND content_id=UUID_TO_BIN(?) AND account_id=UUID_TO_BIN(?) AND withdrawn_at IS NULL",
                Integer.class, SCHOOL, partyId, verified.accountId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM content_party WHERE tenant_id=? AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, partyId)).isEqualTo(2);
        publish(admin, codes, BusinessAction.FORUM_PARTY_JOIN, "ALLOW", "ALLOW");
    }

    @Test
    void favoritePolicyGatesFavoriteFolderWrites() {
        Session admin = registerAndLoginAdmin(SCHOOL);
        TotpCodes codes = bindTotp(admin);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, admin, codes);
        String contentId = publishApprovedText(registerAndLogin(SCHOOL), admin, "task11g-favorite-" + randomHex(5));
        Response folder = unverified.post("/api/v2/favorites/folders", body().put("name", "Task11g " + randomHex(3)));
        assertThat(folder.status()).as("create real favorite folder: %s", folder.body()).isEqualTo(201);
        String folderId = folder.body().required("id").asText();
        Response verifiedFolder = verified.post("/api/v2/favorites/folders", body().put("name", "Task11g " + randomHex(3)));
        assertThat(verifiedFolder.status()).isEqualTo(201);
        String verifiedFolderId = verifiedFolder.body().required("id").asText();
        ObjectNode item = body().put("targetType", "CONTENT").put("targetId", contentId);

        publish(admin, codes, BusinessAction.FORUM_FAVORITE, "DENY", "ALLOW");
        Response denied = unverified.post("/api/v2/favorites/folders/" + folderId + "/items", item);
        assertActionDenied(denied, "forum.favorite");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_item WHERE tenant_id=? AND folder_id=UUID_TO_BIN(?) AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, folderId, contentId)).isZero();

        publish(admin, codes, BusinessAction.FORUM_FAVORITE, "ALLOW", "DENY");
        Response allowed = unverified.post("/api/v2/favorites/folders/" + folderId + "/items", item);
        assertThat(allowed.status()).as("favorite ALLOW: %s", allowed.body()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_item WHERE tenant_id=? AND folder_id=UUID_TO_BIN(?) AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, folderId, contentId)).isEqualTo(1);
        assertThat(favoriteFolderItemCount(unverified, folderId)).isEqualTo(1);
        int verifiedFavoriteNotificationsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL);
        int verifiedFavoriteOutboxBefore = outboxCount();
        Response verifiedDenied = verified.post("/api/v2/favorites/folders/" + verifiedFolderId + "/items", item);
        assertActionDenied(verifiedDenied, "forum.favorite");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_item WHERE tenant_id=? AND folder_id=UUID_TO_BIN(?) AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verifiedFolderId, contentId)).isZero();
        assertThat(favoriteFolderItemCount(verified, verifiedFolderId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=?", Integer.class, SCHOOL))
                .isEqualTo(verifiedFavoriteNotificationsBefore);
        assertThat(outboxCount()).isEqualTo(verifiedFavoriteOutboxBefore);
        Response cancelled = unverified.delete("/api/v2/reactions/" + allowed.body().required("id").asText());
        assertThat(cancelled.status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_item WHERE tenant_id=? AND folder_id=UUID_TO_BIN(?) AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, folderId, contentId)).isZero();
        assertThat(favoriteFolderItemCount(unverified, folderId)).isZero();
        publish(admin, codes, BusinessAction.FORUM_FAVORITE, "DENY", "ALLOW");
        Response verifiedFavorite = verified.post("/api/v2/favorites/folders/" + verifiedFolderId + "/items", item);
        assertThat(verifiedFavorite.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_item WHERE tenant_id=? AND folder_id=UUID_TO_BIN(?) AND content_id=UUID_TO_BIN(?)",
                Integer.class, SCHOOL, verifiedFolderId, contentId)).isEqualTo(1);
        assertThat(favoriteFolderItemCount(verified, verifiedFolderId)).isEqualTo(1);
        publish(admin, codes, BusinessAction.FORUM_FAVORITE, "ALLOW", "ALLOW");
    }

    private void assertActionDenied(Response response, String action) {
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private Response anonymousComment(Session author, String contentId, String text) {
        return author.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", text).put("anonymous", true));
    }

    private void assertAnonymousCommentRejected(Response response) {
        assertThat(response.status()).as("only forum posts can use anonymous identity: %s", response.body())
                .isEqualTo(400);
        assertThat(response.code()).isEqualTo("VALIDATION_FAILED");
    }

    private void publish(Session admin, TotpCodes codes, BusinessAction denied,
                         String unverifiedOutcome, String verifiedOutcome) {
        if (denied != null) changedPolicyActions.add(denied);
        String path = "/api/v2/admin/schools/" + admin.tenantId + "/access-policy/workspace";
        Response loaded = admin.get(path);
        assertThat(loaded.status()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draft = loaded.body().path("draft").path("version").asLong(0);
        JsonNode previousActions = loaded.body().path("actions");
        ObjectNode actions = body();
        for (BusinessAction action : BusinessAction.values()) {
            if (action.wiring == BusinessAction.Wiring.CONFIGURABLE) {
                JsonNode previous = findAction(previousActions, action.key);
                String priorUnverified = "DENIED".equals(previous.path("unverified").path("outcome").asText())
                        ? "DENY" : "ALLOW";
                String priorVerified = "DENIED".equals(previous.path("verified").path("outcome").asText())
                        ? "DENY" : "ALLOW";
                actions.putObject(action.key)
                        .put("unverified", action == denied ? unverifiedOutcome : priorUnverified)
                        .put("verified", action == denied ? verifiedOutcome : priorVerified);
            }
        }
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draft).put("reason", "Task11g " + (denied == null ? "baseline" : denied.key))
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", actions);
        Response saved = admin.post(path, save);
        assertThat(saved.status()).as("save action policy: %s", saved.body()).isEqualTo(200);
        Response published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", "Task11g publish " + (denied == null ? "baseline" : denied.key))
                .put("otpCode", codes.next()));
        assertThat(published.status()).as("publish action policy: %s", published.body()).isEqualTo(200);
        Response effective = admin.get(path);
        assertThat(effective.status()).isEqualTo(200);
        long publishedVersion = published.body().required("policyVersion").asLong();
        assertThat(effective.body().path("policyVersion").asLong()).isEqualTo(publishedVersion);
        assertThat(effective.body().path("current").path("version").asLong()).isEqualTo(publishedVersion);
        JsonNode rows = effective.body().path("actions");
        assertThat(rows).hasSize(BusinessAction.values().length);
        for (BusinessAction action : BusinessAction.values()) {
            if (action.wiring != BusinessAction.Wiring.CONFIGURABLE) continue;
            JsonNode row = null;
            for (JsonNode candidate : rows) if (candidate.path("key").asText().equals(action.key)) row = candidate;
            assertThat(row).as("effective action row %s", action.key).isNotNull();
            assertThat(row.path("unverified").path("outcome").asText())
                    .isEqualTo(expectedOutcome(action, denied, unverifiedOutcome,
                            previousActions, "unverified"));
            assertThat(row.path("verified").path("outcome").asText())
                    .isEqualTo(expectedOutcome(action, denied, verifiedOutcome,
                            previousActions, "verified"));
            if (action != denied) {
                JsonNode previous = findAction(previousActions, action.key);
                assertThat(row.path("unverified").path("outcome").asText())
                        .as("non-target unverified outcome remains stable for %s", action.key)
                        .isEqualTo(previous.path("unverified").path("outcome").asText());
                assertThat(row.path("verified").path("outcome").asText())
                        .as("non-target verified outcome remains stable for %s", action.key)
                        .isEqualTo(previous.path("verified").path("outcome").asText());
            }
        }
    }

    private String expectedOutcome(BusinessAction action, BusinessAction target,
                                   String requestedOutcome, JsonNode previousActions, String verification) {
        if (action == target) {
            return "DENY".equals(requestedOutcome) ? "DENIED" : "CONTINUE";
        }
        return findAction(previousActions, action.key).path(verification).path("outcome").asText();
    }

    private JsonNode findAction(JsonNode rows, String key) {
        for (JsonNode row : rows) if (key.equals(row.path("key").asText())) return row;
        throw new AssertionError("missing action row " + key);
    }

    private void assertPolicyRows(JsonNode workspace, BusinessAction denied,
                                  String unverifiedOutcome, String verifiedOutcome) {
        JsonNode rows = workspace.path("actions");
        assertThat(rows).hasSize(BusinessAction.values().length);
        for (BusinessAction action : BusinessAction.values()) {
            if (action.wiring != BusinessAction.Wiring.CONFIGURABLE) continue;
            JsonNode row = findAction(rows, action.key);
            assertThat(row.path("unverified").path("outcome").asText())
                    .isEqualTo(action == denied && "DENY".equals(unverifiedOutcome) ? "DENIED" : "CONTINUE");
            assertThat(row.path("verified").path("outcome").asText())
                    .isEqualTo(action == denied && "DENY".equals(verifiedOutcome) ? "DENIED" : "CONTINUE");
        }
    }

    private long relationshipFollowers(Session viewer, String targetId) {
        Response relationship = viewer.get("/api/v2/users/" + targetId + "/relationship");
        assertThat(relationship.status()).as("read relationship count: %s", relationship.body()).isEqualTo(200);
        return relationship.body().path("followersCount").asLong();
    }

    private int notificationCount(String recipientId, String kind) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND kind=?",
                Integer.class, SCHOOL, recipientId, kind);
    }

    private int outboxCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=?", Integer.class, SCHOOL);
    }

    private long favoriteFolderItemCount(Session owner, String folderId) {
        Response folders = owner.get("/api/v2/favorites/folders");
        assertThat(folders.status()).isEqualTo(200);
        for (JsonNode folder : folders.body().path("items")) {
            if (folderId.equals(folder.path("id").asText())) return folder.path("itemCount").asLong();
        }
        throw new AssertionError("favorite folder not returned " + folderId);
    }
}
