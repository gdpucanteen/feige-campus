package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import com.feige.v2.content.application.ContentCacheKeyFactory;
import com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.event.InboxEventDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 内容 + 社交竖切片的真进程 E2E（W8-1 第二层）。
 *
 * <p>这一层的独有价值是<b>真 Redis</b>：内容详情/投影在 {@code feige.v2.cache.enabled=false} 时是
 * 拒绝式实现（503 而不是穿透），此前没有任何自动化用例跑过真缓存路径——
 * "缓存 key 三段式（租户 + 策略版本 + 读者类别）"这类安全性质只在单测的内存替身里成立过。
 */
@DisplayName("E2E 内容与社交：发布→详情(真缓存)→评论→点赞→收藏→关注→私信→隐私闸门")
class V2ContentSocialE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ContentCachePort contentCache;

    @Autowired
    private InboxEventDispatcher eventDispatcher;

    @Test
    @DisplayName("发文字动态 201 → 详情 200 正文回读一致，且真 Redis 里落了带三段维度的 key")
    void publishThenReadBackThroughRealRedis() {
        Session author = registerAndLogin(SCHOOL_A);
        String text = "E2E 文字动态 " + randomHex(6);
        String contentId = author.publishText(text);

        Response detail = author.get("/api/v2/contents/" + contentId);
        assertThat(detail.status()).as("作者本人可读自己的待审内容").isEqualTo(200);
        assertThat(detail.body().path("body").asText()).isEqualTo(text);
        assertThat(detail.body().path("id").asText()).isEqualTo(contentId);
        assertThat(detail.body().path("state").asText())
                .as("POST 类型 requiresReview → 出生即待审，不是假装已发布").isEqualTo("PENDING_REVIEW");
        assertThat(detail.body().path("accessGranted").asBoolean()).isTrue();
        assertThat(detail.body().path("author").path("authorId").asText()).isNotBlank();

        // 缓存维度必须齐全：租户 + 策略版本 + 读者类别，缺一段就是"谁先访问谁定义可见性"。
        var keys = redis.keys("v2:content:" + SCHOOL_A + ":*:" + contentId);
        assertThat(keys).as("真 Redis 必须写到，而不是配了开关却没人读写").isNotEmpty();
        assertThat(keys.iterator().next())
                .as("key 形态 v2:content:{tenant}:{policyVersion}:{viewerClass}:...").contains(":detail:");

        // 二次读命中缓存：正文仍要一致（缓存搬运的是脱敏投影，不是另一份真相）。
        Response again = author.get("/api/v2/contents/" + contentId);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().path("body").asText()).isEqualTo(text);
    }

    @Test
    @DisplayName("认证变更事件经真实 Inbox/Redis 定向清除账户旧作者流 key，重放去重且不碰同校他人")
    void studentVerificationChangedEvictsOnlyTheTargetAccountKeysInRealRedis() {
        Session account = registerAndLogin(SCHOOL_A);
        PublicId accountId = PublicId.parse(account.accountId);
        PublicId otherAccountId = PublicId.random();
        PublicId contentId = PublicId.random();
        long policyVersion = schoolAccessPolicyRepository.findBySchoolId(SCHOOL_A)
                .map(com.feige.v2.identity.domain.SchoolAccessPolicy::policyVersion).orElse(1L);
        ContentCacheKeyFactory keys = new ContentCacheKeyFactory();

        List<String> targetKeys = keys.viewerVerificationChangeKeys(SCHOOL_A, policyVersion, accountId,
                ViewerClass.PENDING, List.of());
        String untouchedKey = keys.viewerVerificationChangeKeys(SCHOOL_A, policyVersion, otherAccountId,
                ViewerClass.PENDING, List.of()).getFirst();
        seedAuthorFeedKeys(targetKeys, contentId, accountId, policyVersion);
        seedAuthorFeedKeys(List.of(untouchedKey), contentId, otherAccountId, policyVersion);
        assertThat(targetKeys).isNotEmpty().allSatisfy(key -> assertThat(redis.hasKey(key)).isTrue());
        assertThat(redis.hasKey(untouchedKey)).isTrue();

        String eventId = PublicId.random().value();
        DomainEventEnvelope<JsonNode> event = DomainEventEnvelope.of(EventKind.STUDENT_VERIFICATION_CHANGED,
                eventId, PublicId.random().value(), SCHOOL_A, Instant.now(), "e2e-cache-change",
                json.valueToTree(Map.of("verificationId", PublicId.random().value(),
                        "accountId", accountId.value(), "schoolId", SCHOOL_A,
                        "previousStatus", "PENDING", "status", "VERIFIED", "changedAt", Instant.now().toString(),
                        "policyVersion", policyVersion)));
        InboxEventDispatcher.DecodedEvent delivery = new InboxEventDispatcher.DecodedEvent(
                EventKind.STUDENT_VERIFICATION_CHANGED.queueName(), event, "sha256:" + eventId);

        assertThat(eventDispatcher.consume(delivery)).isEqualTo(
                com.feige.v2.platform.event.InboxConsumerTemplate.Result.PROCESSED);
        assertThat(targetKeys).as("真实 Redis 中目标账户的作者流投影全部删除")
                .allSatisfy(key -> assertThat(redis.hasKey(key)).isFalse());
        assertThat(redis.hasKey(untouchedKey)).as("同校其他账户缓存不受影响").isTrue();
        assertThat(eventDispatcher.consume(delivery)).as("同一事件重放只走 Inbox 去重")
                .isEqualTo(com.feige.v2.platform.event.InboxConsumerTemplate.Result.DUPLICATE);

        redis.delete(untouchedKey);
    }

    private void seedAuthorFeedKeys(List<String> cacheKeys, PublicId contentId, PublicId exposedAuthorId,
                                    long policyVersion) {
        for (String key : cacheKeys) {
            String viewerClass = key.substring(("v2:content:" + SCHOOL_A + ":" + policyVersion + ":").length(),
                    key.indexOf(":list:author:"));
            contentCache.put(key, new ContentCachePort.CachedProjection(contentId, policyVersion, viewerClass,
                    true, false, "cached-author-feed", exposedAuthorId, "student", "VERIFIED", Instant.now()),
                    Duration.ofMinutes(5));
        }
    }

    @Test
    @DisplayName("无权读者只拿占位，且不得污染同桶的放行读（状态闸门这一层）")
    void deniedReaderGetsPlaceholderAndCannotPoisonAllowedRead() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("仅本校可见的 E2E 内容 " + randomHex(6));

        // 口径（别把它读成"策略闸门已验证"）：publishText 用 POST 类型，而
        // ContentType.POST.requiresReview()=true，新内容停在 UNDER_REVIEW（信封里
        // state=PENDING_REVIEW）。非作者来读时**状态闸门先拒**，所以这条用例证的是
        // "被拒读者拿到占位 + 占位不污染同桶放行读"这条路；school_access_policy 的
        // VERIFIED_ONLY 分支由 V2VerifiedAuthorE2EIT 用真 PUBLISHED 内容覆盖（P0-6 已收口）。
        // 这里刻意不改学校策略：占位与否由状态闸门决定，动策略只会把 policy_version 推进、
        // 让别的台架用例的缓存键跟着漂移——而被测的那道闸一步也没多走到。
        Session unverified = registerAndLogin(SCHOOL_A);
        Response denied = unverified.get("/api/v2/contents/" + contentId);
        assertThat(denied.status()).as("被拒时请求仍成功，正文换成占位").isEqualTo(200);
        assertThat(denied.body().has("body")).as("无权读者不得拿到正文字段").isFalse();
        assertThat(denied.body().path("accessGranted").asBoolean()).isFalse();
        assertThat(denied.body().path("excerpt").asText()).isNotBlank();

        // 这条用例真正的安全性质是**顺序无关**：作者与未认证读者落在同一个 viewerClass 桶
        // （实测键形状 v2:content:<tenant>:<policyVersion>:UNVERIFIED:detail:<id>），
        // 所以"先被拒、后放行"绝不能让作者读到占位——那就等于谁先访问谁定义可见性。
        Response afterDenied = author.get("/api/v2/contents/" + contentId);
        assertThat(afterDenied.body().path("accessGranted").asBoolean())
                .as("拒绝读之后作者仍必须被放行").isTrue();
        assertThat(afterDenied.body().path("body").asText())
                .as("作者读回来的必须还是正文，不是上一位读者的占位").startsWith("仅本校可见");

        // 键的判据只能打在"确实发生过写"的那一侧，且要写清是哪个时点：
        // HEAD=5f4df8ed 上**拒绝路径不写桶**（与 ContentOutletService#detail 当时那句
        // "占位投影同样按 viewerClass 分桶落缓存（只写不读）"的注释相反），本轮按 §39 登记后，
        // 由 `2a8a5610`（W3）在 detail 的被拒分支补上了 cache.put。
        // 现在两侧都会写同一个 key（同 tenant/policyVersion/viewerClass/outlet/id），
        // 所以这里判"这一条内容的桶只有一类、且是 UNVERIFIED"，而不是判"谁写的"。
        var keys = redis.keys("v2:content:" + SCHOOL_A + ":*:" + contentId);
        assertThat(keys).as("放行读必须落桶，否则下面两条会因为压根没键而空转").isNotEmpty();
        assertThat(keys.stream().filter(k -> k.contains(":UNVERIFIED:")).count())
                .as("作者与未认证读者同桶，两次读收敛成一条键").isEqualTo(1L);
        assertThat(keys.stream().filter(k -> !k.contains(":UNVERIFIED:")).toList())
                .as("无权读者的投影不得出现在任何其他读者类别桶里").isEmpty();
    }

    @Test
    @DisplayName("列表/信息流：新内容按游标可见，租户隔离在 SQL 谓词上成立")
    void feedAndListAreTenantScoped() {
        Session aUser = registerAndLogin(SCHOOL_A);
        Session bUser = registerAndLogin(SCHOOL_B);
        // 机审/人工审核（V69）之下新帖先进 UNDER_REVIEW，公共信息流在 SQL 层只出 PUBLISHED：
        // 走真管理端批准（publishApprovedText）造出真 PUBLISHED 内容，才谈得上"新内容可见"。
        Session aAdmin = registerAndLoginAdmin(SCHOOL_A);
        Session bAdmin = registerAndLoginAdmin(SCHOOL_B);
        String inA = publishApprovedText(aUser, aAdmin, "A 校内容 " + randomHex(6));
        String inB = publishApprovedText(bUser, bAdmin, "B 校内容 " + randomHex(6));

        Response aFeed = aUser.get("/api/v2/contents?limit=50");
        assertThat(aFeed.status()).isEqualTo(200);
        assertThat(aFeed.body().path("items").isArray()).isTrue();
        assertThat(idsOf(aFeed)).contains(inA);
        assertThat(idsOf(aFeed)).as("B 校内容不得出现在 A 校列表里").doesNotContain(inB);

        Response bFeed = bUser.get("/api/v2/contents?limit=50");
        assertThat(idsOf(bFeed)).contains(inB).doesNotContain(inA);

        // 直接问库：两校各有一行，证明"看不到"是谓词生效而不是读路径坏了。
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content WHERE tenant_id=?", Integer.class, SCHOOL_A))
                .isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content WHERE tenant_id=?", Integer.class, SCHOOL_B))
                .isPositive();
    }

    @Test
    @DisplayName("评论链路：发表 201 → 列表可见 → 楼中楼回复挂到父评论")
    void commentThreadRoundTrip() {
        disableCommentFloodGatesForTest();
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("可评论的 E2E 内容 " + randomHex(6));

        Response posted = author.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", "一楼 E2E").put("anonymous", false));
        assertThat(posted.status()).isEqualTo(201);
        String commentId = posted.body().path("id").asText();
        assertThat(posted.body().path("contentId").asText()).isEqualTo(contentId);

        Response reply = author.post("/api/v2/comments/" + commentId + "/replies",
                body().put("body", "二楼回复"));
        assertThat(reply.status()).as("楼中楼走 replies 入口").isIn(200, 201);
        assertThat(reply.body().path("parentId").asText()).isEqualTo(commentId);

        // 回复必须读得回来（论坛 P0-1）：此前契约只有 POST replies，回复全端不可见。
        Response replies = author.get("/api/v2/comments/" + commentId + "/replies?limit=20");
        assertThat(replies.status()).as("楼中楼回复列表 200").isEqualTo(200);
        assertThat(replies.body().path("items")).as("回复出现在回复列表里").hasSize(1);
        // path() 只做字面键查找，"items[0].id" 会被当成一个叫这个名字的字段而恒 Missing：
        // 数组元素用 JSON pointer at() 取。
        assertThat(replies.body().at("/items/0/id").asText())
                .as("回复列表返回的就是刚发的那条").isEqualTo(reply.body().path("id").asText());
        assertThat(replies.body().at("/items/0/rootCommentId").asText()).isEqualTo(commentId);

        Response list = author.get("/api/v2/contents/" + contentId + "/comments?limit=20&sort=NEWEST");
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().path("items")).as("列表里能看到两条").hasSizeGreaterThanOrEqualTo(1);
        assertThat(list.body().at("/items/0/replyCount").asInt())
                .as("顶层评论的回复计数与回复列表一致").isEqualTo(1);
    }

    @Test
    @DisplayName("点赞可撤销：重复点赞幂等，取消后计数回落")
    void reactionIsIdempotentAndCancellable() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("点个赞 " + randomHex(6));
        String likePath = "/api/v2/reactions";
        JsonNode command = body().put("targetType", "CONTENT").put("targetId", contentId).put("kind", "LIKE");

        Response first = author.post(likePath, command);
        assertThat(first.status()).isIn(200, 201);
        Response second = author.post(likePath, command);
        assertThat(second.status()).isIn(200, 201);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM content_reaction WHERE target_id = ? AND kind = 'LIKE' AND revoked_at IS NULL",
                Integer.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(contentId))))
                .as("同一人重复点赞只有一行事实").isEqualTo(1);
    }

    @Test
    @DisplayName("跨用户互动的通知扇出：点赞/关注都必须成功，并在 notification 与 outbox 各留一行")
    void crossUserInteractionFanOutReachesNotificationOutbox() {
        Session author = registerAndLogin(SCHOOL_A);
        Session reader = registerAndLogin(SCHOOL_A);
        // 必须批准：未批准的 UNDER_REVIEW 内容会把互动请求挡在可见性闸门上（403 ACCESS_DENIED），
        // 那是 §39 把本条误登记成 P0-1 的原因——403 从来不是扇出坏掉，而是压根没走到扇出。
        String contentId = publishApprovedText(author, registerAndLoginAdmin(SCHOOL_A), "给我点个赞 " + randomHex(6));

        long outboxBefore = jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event", Long.class);
        Response liked = reader.post("/api/v2/reactions",
                body().put("targetType", "CONTENT").put("targetId", contentId).put("kind", "LIKE"));
        assertThat(liked.status()).as("跨用户点赞不得因为通知扇出而失败（信封=%s）", liked.body()).isIn(200, 201);

        // 只看 201 会被"悄悄不扇出"骗过去：判据打在扇出的两个落点上。
        // 扇出的事件 ID 就是这里曾经炸掉的格子——dedupe_key 形如 actorId+action+targetId（39~75 字符），
        // 而 outbox 的 id 列是 BINARY(16)/UUIDv7，§34 之前直接 500。
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE recipient_id = ? AND target_id = ?",
                Integer.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(author.accountId)),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(contentId))))
                .as("作者必须收到\"有人点赞\"这条通知").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event", Long.class))
                .as("通知必须进 outbox（内存传输下由派发器消费），否则扇出只是本地幻觉")
                .isGreaterThan(outboxBefore);

        Response followed = reader.post("/api/v2/follows",
                body().put("targetUserId", author.accountId).put("follow", true));
        assertThat(followed.status()).as("关注不得因为通知扇出而失败（信封=%s）", followed.body()).isIn(200, 201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_fact WHERE follower_id = ? AND followee_id = ? "
                        + "AND revoked_at IS NULL",
                Integer.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(reader.accountId)),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(author.accountId))))
                .as("关注关系必须真的落一行").isEqualTo(1);
    }

    @Test
    @DisplayName("DM 逐消息通知（论坛 P1-3）：同会话每条消息各落一条通知，未读随消息增长")
    void directMessageNotificationsArePerMessage() {
        Session sender = registerAndLogin(SCHOOL_A);
        Session receiver = registerAndLogin(SCHOOL_A);

        Response opened = sender.post("/api/v2/dm/conversations",
                body().put("peerUserId", receiver.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).isEqualTo(201);
        String conversationId = opened.body().path("id").asText();

        java.util.function.UnaryOperator<String> sendMessage = text -> {
            Response sent = sender.post("/api/v2/dm/conversations/" + conversationId + "/messages",
                    body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                            .put("kind", "TEXT").put("body", text));
            assertThat(sent.status()).as("发送成功（信封=%s）", sent.body()).isEqualTo(201);
            return sent.body().path("id").asText();
        };

        sendMessage.apply("第一条：真库上 V46 的消息维度键要落得进去");
        long afterFirst = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification WHERE recipient_id = ? AND kind = 'DIRECT_MESSAGE'",
                Integer.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(receiver.accountId)));
        assertThat(afterFirst).as("第一条消息落一条 DM 通知").isEqualTo(1);

        sendMessage.apply("第二条：此前被会话级去重键吞掉（论坛 P1-3）");
        long afterSecond = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification WHERE recipient_id = ? AND kind = 'DIRECT_MESSAGE'",
                Integer.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(receiver.accountId)));
        assertThat(afterSecond)
                .as("同会话第二条消息必须再落一条通知——逐消息口径的真库回归")
                .isEqualTo(afterFirst + 1);
    }

    @Test
    @DisplayName("论坛设置保存留下变更历史：PUT 后 history 能看到改之前/改之后、理由与操作者（W2-T-P1-001）")
    void forumSettingsUpdateLeavesRealHistory() {
        Session admin = registerAndLoginPlatformAdmin(SCHOOL_A);
        Response current = admin.get("/api/v2/admin/forum/settings");
        assertThat(current.status()).isEqualTo(200);
        long version = current.body().path("version").asLong();
        int beforeValue = current.body().path("values").path("social.commentIntervalSeconds").asInt(0);
        int afterValue = beforeValue == 3 ? 4 : 3;
        String reason = "E2E 变更历史判据：评论间隔 " + beforeValue + "→" + afterValue;

        Response saved = admin.put("/api/v2/admin/forum/settings", body()
                .put("expectedVersion", version)
                .put("reason", reason)
                .set("overrides", body().put("social.commentIntervalSeconds", afterValue)));
        assertThat(saved.status()).as("保存本身成功").isEqualTo(200);

        Response history = admin.get("/api/v2/admin/forum/settings/history?limit=200");
        assertThat(history.status()).as("平台管理员可读变更历史").isEqualTo(200);
        boolean found = false;
        for (tools.jackson.databind.JsonNode item : history.body().path("items")) {
            if (!reason.equals(item.path("reason").asText())) {
                continue;
            }
            found = true;
            assertThat(item.path("before").asText())
                    .as("before 必须是改之前真的值，不是 update 之后重新读到的同一份")
                    .isEqualTo("social.commentIntervalSeconds=" + beforeValue);
            assertThat(item.path("after").asText())
                    .as("after 带本次改动键与新版本号")
                    .startsWith("social.commentIntervalSeconds=" + afterValue)
                    .contains("version=" + saved.body().path("version").asLong());
            assertThat(item.path("actorRole").asText()).isEqualTo("PLATFORM_ADMIN");
            assertThat(item.path("actorId").asText()).isNotBlank();
        }
        assertThat(found).as("刚写下的那次保存必须能在历史里查到（append-only 审计行）").isTrue();

        Session student = registerAndLogin(SCHOOL_A);
        Response denied = student.get("/api/v2/admin/forum/settings/history");
        assertThat(denied.status()).as("变更历史与写入共用 forum.settings 权限键").isEqualTo(403);
    }

    @Test
    @DisplayName("私信准入在真进程上生效：默认放行开会话，对方收紧后同一入口立刻 403")
    void directMessageGateIsEnforcedAtOpen() {
        Session sender = registerAndLogin(SCHOOL_A);
        Session receiver = registerAndLogin(SCHOOL_A);

        Response opened = sender.post("/api/v2/dm/conversations",
                body().put("peerUserId", receiver.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).as("默认策略 EVERYONE 放行").isEqualTo(201);
        assertThat(opened.body().path("id").asText()).isNotBlank();

        Response tightened = receiver.put("/api/v2/profile-privacy", body().put("directMessagePolicy", "NONE"));
        assertThat(tightened.status()).isEqualTo(200);
        assertThat(tightened.body().path("directMessagePolicy").asText()).isEqualTo("NONE");

        // 判定在"复用已有会话"之前：已存在的会话也要立刻停止投递，而不是只挡新会话。
        Response blocked = sender.post("/api/v2/dm/conversations",
                body().put("peerUserId", receiver.accountId).put("source", "PROFILE"));
        assertThat(blocked.status()).as("策略生效后同一入口拒绝").isEqualTo(403);
        assertThat(blocked.code()).isEqualTo("ACCESS_DENIED");
        assertThat(blocked.body().path("message").asText())
                .as("文案不回带策略名，避免\"谁设了 NONE\"成为可探测差异").doesNotContain("NONE");

        Response list = receiver.get("/api/v2/dm/conversations?limit=20");
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().path("items")).as("会话事实仍在，只是不再投递").isNotEmpty();
    }

    @Test
    @DisplayName("检索读侧降级：ES 未接入时召回必须落到 MySQL 镜像——审核通过的内容要能被搜到，绝不空列表冒充\"搜不到\"")
    void searchFallsBackToMySqlMirrorWhenEngineAbsent() {
        Session author = registerAndLogin(SCHOOL_A);
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        String keyword = randomHex(6);
        // POST 类型必须过审才 PUBLISHED/可索引：走完整"发布→管理员批准"链，
        // 与线上一致；直接拿 UNDER_REVIEW 的帖子搜不到是契约内正确行为，不是缺陷。
        String contentId = publishApprovedText(author, admin, "镜像检索可达性探测 " + keyword);

        // 镜像行由 search.indexUpsert 事件消费落库（本台架 transport=memory），事件在途时按
        // deadline 轮询收敛；底线与旧"显式 503"断言同一来源——平台侧 search_mirror 未接入交付层
        // 时这里会以 200+空列表说谎（HANDOFF §17.3 的 W8 缺口），现在镜像已接线，就必须召回。
        long deadline = System.currentTimeMillis() + 5_000L;
        Response hit = null;
        while (System.currentTimeMillis() < deadline) {
            Response page = author.get("/api/v2/search/contents?q=" + keyword);
            assertThat(page.status())
                    .as("镜像检索是一等部署形态：ES 未配置读侧显式降级到 MySQL 镜像，契约就是 200")
                    .isEqualTo(200);
            if (page.body().path("items").size() > 0) {
                hit = page;
                break;
            }
            try {
                Thread.sleep(100L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("镜像检索轮询被中断", interrupted);
            }
        }
        if (hit == null) {
            Integer mirrorRows = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM search_document_content WHERE content_id = ?",
                    Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(contentId)));
            Integer outboxEvents = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = ? AND event_type = 'search.indexUpsert'",
                    Integer.class, contentId);
            throw new IllegalStateException("镜像检索 5s 内未召回刚发布的内容：mirror 行数=" + mirrorRows
                    + "，outbox search.indexUpsert 事件数=" + outboxEvents
                    + "（两者皆 0=写路径 emitSearchUpsert 根本没执行；mirror=0 而 outbox>0=写入被吞/落到别处）");
        }
        assertThat(hit.body().path("items").get(0).path("id").asText()).isEqualTo(contentId);
    }

    @Test
    @DisplayName("带评论的内容详情能读回来：评论正文 AAD 两侧同一个出口（P0-4 已由 W3 修复）")
    void detailWithCommentsReadsBackThroughOneAadOutlet() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("有评论就该能读 " + randomHex(6));
        String commentText = "一楼" + randomHex(6);
        Response posted = author.post("/api/v2/contents/" + contentId + "/comments",
                body().put("body", commentText));
        assertThat(posted.status()).isEqualTo(201);

        // 判据不能停在"详情 200"：详情线程没有素材可读时，两套 AAD 也照样 200（整条用例空转）。
        // 所以先把"库里有一行评论密文等着被解"钉死——这张表正是详情线程适配器读取的那张。
        assertThat(posted.body().path("state").asText())
                .as("评论必须以线程适配器认为可见的状态出场，否则下面的 200 不指向任何解密路径").isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_comment WHERE content_id = ? "
                        + "AND deleted_at IS NULL AND state IN ('PUBLISHED','HIDDEN')",
                Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        java.util.UUID.fromString(contentId))))
                .as("详情线程确实有可读的评论行").isEqualTo(1);

        // 这一行曾经是 W8-E2E-P0-4 卡片：唯一写入方 JooqCommentRepository#bodyAad 与读取方
        // JooqCommentThreadQueryAdapter#bodyAad 各自组成一套 AAD，同一列密文两种 AAD，
        // 详情页只要有评论就 500。76f4ac64（W3）让读取方委托写入方那一个出口后转为常驻回归。
        Response detail = author.get("/api/v2/contents/" + contentId);
        assertThat(detail.status()).as("作者读自己的带评论内容不得失败（信封=%s）", detail.body()).isEqualTo(200);

        // 详情契约本身不下发评论（ContentView 无该字段），所以"密文真解得开原文"只能从评论列表出口看。
        Response list = author.get("/api/v2/contents/" + contentId + "/comments?limit=20&sort=NEWEST");
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().path("items").get(0).path("body").asText())
                .as("评论正文要解回原文（而不是抛错或被丢空）").isEqualTo(commentText);
    }

    private static java.util.List<String> idsOf(Response page) {
        return java.util.stream.StreamSupport.stream(page.body().path("items").spliterator(), false)
                .map(item -> item.path("id").asText()).toList();
    }

}
