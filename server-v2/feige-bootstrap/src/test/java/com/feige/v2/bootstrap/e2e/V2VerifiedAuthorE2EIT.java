package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 认证门槛竖切片：把"已认证作者 + 学校 {@code VERIFIED_ONLY} 策略"这条路第一次跑成真进程证据。
 *
 * <p>此前这一面的状态是"零证据"（§39 登记的 W8-E2E-P0-6）。三层卡点由本类逐个拆掉，
 * 每一层都留下可复查的断言，而不是悄悄换个后门过去：
 * <ol>
 *   <li><b>管理端身份</b>：{@code V2EndToEndFixture#registerAndLoginAdmin} 注册普通账号、
 *       把那一行 {@code tenant_membership} 升成 SCHOOL_ADMIN、再正常登录（角色每次请求回读库，
 *       自签令牌没用）；</li>
 *   <li><b>二次因子</b>：四类高风险动作在未绑定 MFA 时恒 403 {@code AUTH_MFA_REQUIRED}，
 *       因此 {@code school_access_policy} 根本改不动——这才是 P0-6 的真卡点。
 *       台架自己实现一份 RFC 6238 客户端（{@code bindTotp}）；</li>
 *   <li><b>认证材料存储</b>：装配里的证据端口是拒绝式实现，自助提交恒 503，
 *       台架用 {@link V2E2EObjectStorageDouble} 只替这一次外部调用。</li>
 * </ol>
 *
 * <p>用 {@code SCHOOL_C}/{@code SCHOOL_D} 而不是 A/B：策略是整校生效的长期事实，
 * 改在 A/B 上会让同一容器里跑着的别的台架用例看到一道被收紧过的门槛。
 */
@DisplayName("E2E 学生认证闸门：二次因子→策略收紧→认证批准→VERIFIED_ONLY 放行/拒绝")
class V2VerifiedAuthorE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
        props.add("feige.school-policy.interval-ms", () -> "300");
    }

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private org.jooq.DSLContext dsl;

    @Autowired
    private com.feige.v2.identity.application.GrowthTaskApplicationService growthTasks;

    @Test
    void workspacePreviewAndPublishedProfileActionDenyBeforeMutation() throws Exception {
        long school = 7398;
        Session admin = registerAndLoginAdmin(school);
        Session student = registerAndLogin(school);
        String workspacePath = "/api/v2/admin/schools/" + school + "/access-policy/workspace";

        var workspace = admin.get(workspacePath);
        assertThat(workspace.status()).isEqualTo(200);
        var profileAction = java.util.stream.StreamSupport.stream(
                        workspace.body().path("actions").spliterator(), false)
                .filter(row -> row.path("key").asText().equals("profile.public.edit"))
                .findFirst().orElseThrow();
        assertThat(profileAction.path("wiring").asText()).isEqualTo("CONFIGURABLE");

        var actionColumns = body().putObject("profile.public.edit");
        actionColumns.put("unverified", "DENY").put("verified", "DENY");
        var previewRequest = body().put("expectedVersion", 1).put("mode", "OFF")
                .put("studentVerificationEnabled", true)
                .set("actions", body().set("profile.public.edit", actionColumns.deepCopy()));
        var preview = admin.post(workspacePath + "/preview", previewRequest);
        assertThat(preview.status()).as("preview %s", preview.body()).isEqualTo(200);
        var previewAction = java.util.stream.StreamSupport.stream(
                        preview.body().path("actions").spliterator(), false)
                .filter(row -> row.path("key").asText().equals("profile.public.edit"))
                .findFirst().orElseThrow();
        assertThat(previewAction.path("unverified").path("outcome").asText()).isEqualTo("DENIED");
        assertThat(previewAction.path("verified").path("outcome").asText()).isEqualTo("DENIED");

        var save = command("SAVE", 1, 0, "禁用公开名片编辑")
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", body().set("profile.public.edit", actionColumns.deepCopy()));
        var saved = admin.post(workspacePath, save);
        assertThat(saved.status()).as("save %s", saved.body()).isEqualTo(200);
        var codes = bindTotp(admin);
        assertThat(admin.post(workspacePath, command("PUBLISH", 1, 1, "发布名片编辑策略")
                        .put("otpCode", codes.next())).status()).isEqualTo(200);

        String profilePath = "/api/v2/users/me/public-profile";
        var before = student.get(profilePath);
        assertThat(before.status()).isEqualTo(200);
        byte[] accountId = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                java.util.UUID.fromString(student.accountId));
        Object storedName = jdbc.queryForMap("SELECT display_name FROM account WHERE id = ?", accountId)
                .get("display_name");
        var denied = student.put(profilePath, body().put("displayName", "这次不应写入")
                .put("expectedVersion", before.body().path("version").asLong()));
        assertThat(denied.status()).as("profile update %s", denied.body()).isEqualTo(403);
        assertThat(student.get(profilePath).body().path("displayName").asText())
                .isEqualTo(before.body().path("displayName").asText());
        assertThat(jdbc.queryForMap("SELECT display_name FROM account WHERE id = ?", accountId)
                .get("display_name")).isEqualTo(storedName);
    }

    @Test
    void publicProfileEditUsesIndependentVerifiedAndUnverifiedActionColumns() {
        long school = 7686;
        Session admin = registerAndLoginAdmin(school);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, school, "OFF", "Task11af enable student verification before profile matrix", codes);
        Session unverified = registerAndLogin(school);
        Session verified = registerAndLogin(school);
        submitAndApproveVerification(verified, admin, codes);
        String profilePath = "/api/v2/users/me/public-profile";
        String workspacePath = "/api/v2/admin/schools/" + school + "/access-policy/workspace";

        publishProfileEditColumns(admin, codes, workspacePath, "DENY", "ALLOW");
        PublicProfileSnapshot unverifiedBeforeDeny = publicProfileSnapshot(unverified, profilePath);
        assertActionDenied(unverified.put(profilePath, profileUpdate(unverified, profilePath, "不应保存的未认证昵称")),
                "profile.public.edit");
        assertPublicProfileUnchanged(unverified, profilePath, unverifiedBeforeDeny);
        assertPublicProfileUpdated(verified, profilePath, "已认证用户的新昵称");

        publishProfileEditColumns(admin, codes, workspacePath, "ALLOW", "DENY");
        PublicProfileSnapshot verifiedBeforeDeny = publicProfileSnapshot(verified, profilePath);
        assertActionDenied(verified.put(profilePath, profileUpdate(verified, profilePath, "不应保存的已认证昵称")),
                "profile.public.edit");
        assertPublicProfileUnchanged(verified, profilePath, verifiedBeforeDeny);
        assertPublicProfileUpdated(unverified, profilePath, "未认证用户的新昵称");
    }

    private tools.jackson.databind.node.ObjectNode profileUpdate(Session actor, String path, String displayName) {
        JsonNode current = actor.get(path).body();
        return body().put("displayName", displayName).put("expectedVersion", current.path("version").asLong());
    }

    private PublicProfileSnapshot publicProfileSnapshot(Session actor, String path) {
        JsonNode response = actor.get(path).body();
        var stored = jdbc.queryForMap("SELECT display_name, version FROM account WHERE id=UUID_TO_BIN(?)",
                actor.accountId);
        return new PublicProfileSnapshot(response.path("displayName").asText(), response.path("version").asLong(),
                stored.get("display_name").toString(), ((Number) stored.get("version")).longValue());
    }

    private void assertPublicProfileUnchanged(Session actor, String path, PublicProfileSnapshot before) {
        assertThat(publicProfileSnapshot(actor, path)).isEqualTo(before);
    }

    private void assertPublicProfileUpdated(Session actor, String path, String displayName) {
        PublicProfileSnapshot before = publicProfileSnapshot(actor, path);
        var response = actor.put(path, body().put("displayName", displayName).put("expectedVersion", before.version()));
        assertThat(response.status()).as("public profile update: %s", response.body()).isEqualTo(200);
        assertThat(response.body().path("displayName").asText()).isEqualTo(displayName);
        assertThat(response.body().path("version").asLong()).isEqualTo(before.version() + 1);
        assertThat(publicProfileSnapshot(actor, path)).isEqualTo(new PublicProfileSnapshot(displayName,
                before.version() + 1, displayName, before.accountVersion() + 1));
    }

    private void publishProfileEditColumns(Session admin, TotpCodes codes, String workspacePath,
                                           String unverified, String verified) {
        JsonNode workspace = admin.get(workspacePath).body();
        long policyVersion = workspace.path("policyVersion").asLong();
        long draftVersion = workspace.path("draft").path("version").asLong(0);
        JsonNode priorProposal = workspace.path("current").path("proposal");
        JsonNode priorActions = priorProposal.path("actions");
        ObjectNode actions = priorActions.isObject() ? (ObjectNode) priorActions.deepCopy() : body();
        JsonNode priorProfileAction = actions.path("profile.public.edit");
        ObjectNode profileAction = priorProfileAction.isObject() ? (ObjectNode) priorProfileAction.deepCopy() : body();
        profileAction.put("unverified", unverified).put("verified", verified);
        actions.set("profile.public.edit", profileAction);
        var save = command("SAVE", policyVersion, draftVersion, "Task11af 公开资料编辑身份四格矩阵")
                .put("mode", "OFF").put("studentVerificationEnabled", true).set("actions", actions);
        var saved = admin.post(workspacePath, save);
        assertThat(saved.status()).as("save profile action: %s", saved.body()).isEqualTo(200);
        var published = admin.post(workspacePath, command("PUBLISH", policyVersion,
                        saved.body().path("draftVersion").asLong(), "Task11af 发布公开资料编辑身份策略")
                .put("otpCode", codes.next()));
        assertThat(published.status()).as("publish profile action: %s", published.body()).isEqualTo(200);
    }

    private void assertActionDenied(com.feige.v2.bootstrap.e2e.V2EndToEndFixture.Response response, String action) {
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private record PublicProfileSnapshot(String displayName, long version, String accountDisplayName,
                                         long accountVersion) { }

    @Test
    void publishedErrandAndSignupActionsRejectExistingSessionBeforeSeatsChange() throws Exception {
        long school = 7393;
        var admin = registerAndLoginAdmin(school);
        var student = registerAndLogin(school);
        var activity = com.feige.v2.kernel.id.PublicId.random();
        var activityId = com.feige.v2.infrastructure.db.UuidBytes.toBytes(activity.uuid());
        jdbc.update("""
                INSERT INTO activity (id, tenant_id, title, kind, capacity, start_at, end_at, state)
                VALUES (?, ?, '校内报名', 'SIGNUP', 3, UTC_TIMESTAMP() + INTERVAL 1 DAY,
                        UTC_TIMESTAMP() + INTERVAL 2 DAY, 'OPEN')
                """, activityId, school);
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var keys = java.util.List.of("errand.pool.read", "errand.search", "errand.quote", "campus.activity.signup");
        var actions = body();
        keys.forEach(key -> actions.putObject(key).put("unverified", "DENY").put("verified", "ALLOW"));
        var rows = admin.get(path).body().path("actions");
        for (String key : keys) {
            var row = java.util.stream.StreamSupport.stream(rows.spliterator(), false)
                    .filter(it -> key.equals(it.path("key").asText())).findFirst().orElseThrow();
            assertThat(row.path("wiring").asText()).isEqualTo("CONFIGURABLE");
        }
        var payload = body().put("mode", "OFF").put("studentVerificationEnabled", true)
                .put("expectedVersion", 1).set("actions", actions);
        var preview = admin.post(path + "/preview", payload);
        assertThat(preview.status()).as("%s", preview.body()).isEqualTo(200);
        for (String key : keys) {
            var row = java.util.stream.StreamSupport.stream(preview.body().path("actions").spliterator(), false)
                    .filter(it -> key.equals(it.path("key").asText())).findFirst().orElseThrow();
            assertThat(row.path("unverified").path("outcome").asText()).isEqualTo("DENIED");
            assertThat(row.path("verified").path("outcome").asText()).isEqualTo("CONTINUE");
        }
        var save = command("SAVE", 1, 0, "限制未认证报名和跑腿").setAll(payload);
        assertThat(admin.post(path, save).status()).isEqualTo(200);
        assertThat(admin.post(path, command("PUBLISH", 1, 1, "启用本校策略")
                .put("otpCode", bindTotp(admin).next())).status()).isEqualTo(200);
        for (var entry : java.util.Map.of("/api/v2/errand/orders/open", "errand.pool.read",
                "/api/v2/errand/orders/search?q=test", "errand.search",
                "/api/v2/errand/quote?distanceMeters=100", "errand.quote",
                "/api/v2/errand/secondhand-fee?weightGrams=20", "errand.quote").entrySet()) {
            var denied = student.get(entry.getKey());
            assertThat(denied.status()).as("%s %s", entry.getKey(), denied.body()).isEqualTo(403);
            assertThat(denied.body().path("details").path("action").asText()).isEqualTo(entry.getValue());
        }
        var denied = student.post("/api/v2/activities/" + activity.value() + "/signups", body());
        assertThat(denied.status()).as("%s", denied.body()).isEqualTo(403);
        assertThat(denied.body().path("details").path("action").asText()).isEqualTo("campus.activity.signup");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_signup WHERE activity_id = ?",
                Integer.class, activityId)).isZero();
        assertThat(jdbc.queryForObject("SELECT signed_up_count FROM activity WHERE id = ?",
                Integer.class, activityId)).isZero();
    }

    @Test
    void unverifiedStudentsPublishConsultAndOrderUnderSchoolRules() throws Exception {
        long school = 7385;
        var seller = registerAndLogin(school);
        var buyer = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        String workspace = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var draft = command("SAVE", 1, 0, "开放买卖咨询，收紧新增激励和商品搜索")
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        var rules = draft.putObject("actions");
        for (String key : java.util.List.of("secondhand.listing.publish", "secondhand.order.place", "secondhand.dm.open",
                "secondhand.dm.receive", "secondhand.dm.send", "secondhand.dm.history")) {
            rules.putObject(key).put("unverified", "ALLOW").put("verified", "DENY");
        }
        for (String key : java.util.List.of("growth.signin", "growth.incentive.join", "secondhand.listing.search")) {
            rules.putObject(key).put("unverified", "DENY").put("verified", "ALLOW");
        }
        var saved = admin.post(workspace, draft);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        assertThat(admin.post(workspace, command("PUBLISH", 1, 1, "生效").put("otpCode", bindTotp(admin).next())).status()).isEqualTo(200);
        var preview = seller.get("/api/v2/secondhand/publish-policy");
        assertThat(preview.body().path("certification").asText()).as("%s", preview.body()).isEqualTo("UNVERIFIED");
        assertThat(preview.body().path("canPublish").asBoolean()).isTrue();
        var published = seller.post("/api/v2/secondhand/listings", body().put("title", "高数课本")
                .put("description", "一册，校内交接").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(published.status()).as("%s", published.body()).isEqualTo(201);
        String listing = published.body().required("id").asText();
        var opened = buyer.post("/api/v2/secondhand/listings/" + listing + "/inquire", body());
        assertThat(opened.status()).as("%s", opened.body()).isEqualTo(201);
        String thread = "/api/v2/dm/conversations/" + opened.body().required("conversationId").asText() + "/messages";
        var sent = buyer.post(thread, body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                .put("kind", "TEXT").put("body", "周五可以取书吗"));
        assertThat(sent.status()).as("%s", sent.body()).isEqualTo(201);
        var received = seller.get(thread);
        assertThat(received.status()).as("%s", received.body()).isEqualTo(200);
        assertThat(received.body().path("items").get(0).path("body").asText()).isEqualTo("周五可以取书吗");
        var order = buyer.post("/api/v2/secondhand/orders", body().put("listingId", listing)
                .put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(order.status()).as("%s", order.body()).isEqualTo(201);
        for (String path : java.util.List.of("/api/v2/me/sign-in", "/api/v2/tasks/POST/claim",
                "/api/v2/invites/me/code", "/api/v2/invites/redeem", "/api/v2/rewards/BOOK/redeem")) {
            var denied = buyer.post(path, body().put("code", "12345678"));
            assertThat(denied.status()).as("%s %s", path, denied.body()).isEqualTo(403);
            assertThat(denied.body().path("details").path("action").asText()).as(path)
                    .isEqualTo(path.endsWith("sign-in") ? "growth.signin" : "growth.incentive.join");
        }
        var search = buyer.get("/api/v2/search?q=book");
        assertThat(search.status()).as("%s", search.body()).isEqualTo(200);
        assertThat(search.body().path("restrictions").path("goods").path("action").asText()).isEqualTo("secondhand.listing.search");
    }

    @Test
    void unverifiedStudentsCanCompleteGrowthIncentivesThroughHttpWhenSchoolAllows() throws Exception {
        long school = 7391;
        var admin = registerAndLoginAdmin(school);
        var inviter = registerAndLogin(school);
        var invitee = registerAndLogin(school);
        String workspace = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var action = body().putObject("growth.incentive.join")
                .put("unverified", "ALLOW").put("verified", "ALLOW");
        var draft = command("SAVE", 1, 0, "允许未认证学生参加成长激励")
                .put("mode", "OFF").put("studentVerificationEnabled", true)
                .set("actions", body().set("growth.incentive.join", action.deepCopy()));
        var saved = admin.post(workspace, draft);
        assertThat(saved.status()).as("save %s", saved.body()).isEqualTo(200);
        var published = admin.post(workspace, command("PUBLISH", 1, 1, "生效")
                .put("otpCode", bindTotp(admin).next()));
        assertThat(published.status()).as("publish %s", published.body()).isEqualTo(200);

        var code = inviter.post("/api/v2/invites/me/code", body());
        assertThat(code.status()).as("invite code %s", code.body()).isEqualTo(200);
        var redeemed = invitee.post("/api/v2/invites/redeem", body().put("code", code.body().path("code").asText()));
        assertThat(redeemed.status()).as("invite redeem %s", redeemed.body()).isEqualTo(200);
        assertThat(redeemed.body().path("alreadyRedeemed").asBoolean()).isFalse();

        var reward = admin.post("/api/v2/admin/rewards", body().put("code", "GROWTH_HTTP")
                .put("name", "成长兑换测试").put("description", "仅用于HTTP回归")
                .put("costPoints", 10).put("stockTotal", 2).put("perAccountLimit", 1)
                .put("state", "ACTIVE").put("reason", "成长激励HTTP回归"));
        assertThat(reward.status()).as("create reward %s", reward.body()).isEqualTo(201);
        var redemption = invitee.post("/api/v2/rewards/GROWTH_HTTP/redeem", body());
        assertThat(redemption.status()).as("reward redeem %s", redemption.body()).isEqualTo(200);
        assertThat(redemption.body().path("redemption").path("rewardCode").asText()).isEqualTo("GROWTH_HTTP");

        var post = invitee.publishText("完成每日发帖任务的真实HTTP请求");
        assertThat(post).isNotBlank();
        assertThat(growthTasks.today(com.feige.v2.kernel.id.PublicId.parse(invitee.accountId)).tasks())
                .anySatisfy(task -> {
                    assertThat(task.code()).isEqualTo("POST");
                    assertThat(task.progress()).isEqualTo(1);
                    assertThat(task.completed()).isTrue();
                });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_points_log WHERE account_id = ? AND reason = 'POST' AND ref_type = ?",
                Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        java.util.UUID.fromString(invitee.accountId)), "content:" + post)).isOne();
        var claim = invitee.post("/api/v2/tasks/POST/claim", body());
        assertThat(claim.status()).as("task claim %s", claim.body()).isEqualTo(200);
        assertThat(claim.body().path("code").asText()).isEqualTo("POST");
        assertThat(claim.body().path("alreadyClaimed").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invite_redemption WHERE tenant_id = ? AND invitee_id = ?",
                Integer.class, school, com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        java.util.UUID.fromString(invitee.accountId)))).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reward_redemption WHERE tenant_id = ? AND account_id = ? AND reward_code = ?",
                Integer.class, school, com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        java.util.UUID.fromString(invitee.accountId)), "GROWTH_HTTP")).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM growth_task_claim WHERE account_id = ? AND task_code = ?",
                Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        java.util.UUID.fromString(invitee.accountId)), "POST")).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_points_log WHERE account_id = ? AND reason = 'TASK_REWARD' AND ref_type = 'task'",
                Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        java.util.UUID.fromString(invitee.accountId)))).isOne();
    }

    private tools.jackson.databind.node.ObjectNode command(String operation, long applied, long draft, String note) {
        return body().put("operation",operation).put("expectedVersion",applied).put("expectedDraftVersion",draft).put("reason",note);
    }

    @Test
    void growthIncentiveTaskClaimUsesIndependentVerifiedAndUnverifiedActionColumns() {
        long school = 7692;
        Session admin = registerAndLoginAdmin(school);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, school, "OFF", "Task11ai enable verification before incentive claim matrix", codes);

        Session unverifiedDenied = registerAndLogin(school);
        Session verifiedAllowed = registerAndLogin(school);
        submitAndApproveVerification(verifiedAllowed, admin, codes);
        String deniedPost = unverifiedDenied.publishText("Task11ai 未认证激励领取拒绝前置任务");
        String allowedPost = verifiedAllowed.publishText("Task11ai 已认证激励领取放行前置任务");
        assertThat(deniedPost).isNotBlank();
        assertThat(allowedPost).isNotBlank();

        setGrowthIncentiveJoinColumns(admin, codes, school, "DENY", "ALLOW");
        var deniedBefore = growthClaimSnapshot(unverifiedDenied.accountId);
        var denied = unverifiedDenied.post("/api/v2/tasks/POST/claim", body());
        assertThat(denied.status()).as("unverified incentive claim: %s", denied.body()).isEqualTo(403);
        assertThat(denied.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(denied.body().path("details").path("action").asText()).isEqualTo("growth.incentive.join");
        assertThat(growthClaimSnapshot(unverifiedDenied.accountId)).isEqualTo(deniedBefore);
        var allowed = verifiedAllowed.post("/api/v2/tasks/POST/claim", body());
        assertThat(allowed.status()).as("verified incentive claim: %s", allowed.body()).isEqualTo(200);
        assertThat(allowed.body().path("alreadyClaimed").asBoolean()).isFalse();
        assertThat(growthClaimSnapshot(verifiedAllowed.accountId).claims()).isEqualTo(1);
        assertThat(growthClaimSnapshot(verifiedAllowed.accountId).taskRewardLogs()).isEqualTo(1);

        Session unverifiedAllowed = registerAndLogin(school);
        Session verifiedDenied = registerAndLogin(school);
        submitAndApproveVerification(verifiedDenied, admin, codes);
        assertThat(unverifiedAllowed.publishText("Task11ai 未认证激励领取反向矩阵任务")).isNotBlank();
        assertThat(verifiedDenied.publishText("Task11ai 已认证激励领取反向矩阵任务")).isNotBlank();
        setGrowthIncentiveJoinColumns(admin, codes, school, "ALLOW", "DENY");
        var verifiedDeniedBefore = growthClaimSnapshot(verifiedDenied.accountId);
        var verifiedClaimDenied = verifiedDenied.post("/api/v2/tasks/POST/claim", body());
        assertThat(verifiedClaimDenied.status()).as("verified incentive claim: %s", verifiedClaimDenied.body()).isEqualTo(403);
        assertThat(verifiedClaimDenied.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(verifiedClaimDenied.body().path("details").path("action").asText()).isEqualTo("growth.incentive.join");
        assertThat(growthClaimSnapshot(verifiedDenied.accountId)).isEqualTo(verifiedDeniedBefore);
        var unverifiedClaimAllowed = unverifiedAllowed.post("/api/v2/tasks/POST/claim", body());
        assertThat(unverifiedClaimAllowed.status()).as("unverified incentive claim: %s", unverifiedClaimAllowed.body()).isEqualTo(200);
        assertThat(unverifiedClaimAllowed.body().path("alreadyClaimed").asBoolean()).isFalse();
        assertThat(growthClaimSnapshot(unverifiedAllowed.accountId).claims()).isEqualTo(1);
        assertThat(growthClaimSnapshot(unverifiedAllowed.accountId).taskRewardLogs()).isEqualTo(1);
    }

    private void setGrowthIncentiveJoinColumns(Session admin, TotpCodes codes, long school,
                                                String unverified, String verified) {
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var loaded = admin.get(path);
        assertThat(loaded.status()).as("load incentive action policy: %s", loaded.body()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        ObjectNode proposal = (ObjectNode) loaded.body().path("current").path("proposal").deepCopy();
        ObjectNode actions = proposal.path("actions").isObject()
                ? (ObjectNode) proposal.path("actions") : body();
        actions.putObject("growth.incentive.join").put("unverified", unverified).put("verified", verified);
        var save = command("SAVE", version, draftVersion, "Task11ai 成长激励领取准入矩阵")
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", actions);
        var saved = admin.post(path, save);
        assertThat(saved.status()).as("save incentive action columns: %s", saved.body()).isEqualTo(200);
        var published = admin.post(path, command("PUBLISH", version,
                        saved.body().required("draftVersion").asLong(), "Task11ai 发布成长激励领取准入矩阵")
                .put("otpCode", codes.next()));
        assertThat(published.status()).as("publish incentive action columns: %s", published.body()).isEqualTo(200);
    }

    private GrowthClaimSnapshot growthClaimSnapshot(String accountId) {
        byte[] account = com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(accountId));
        int claims = jdbc.queryForObject("SELECT COUNT(*) FROM growth_task_claim WHERE account_id = ? AND task_code = 'POST'",
                Integer.class, account);
        int rewards = jdbc.queryForObject("SELECT COUNT(*) FROM user_points_log WHERE account_id = ? AND reason = 'TASK_REWARD' AND ref_type = 'task'",
                Integer.class, account);
        int points = jdbc.queryForObject("SELECT total_points FROM user_points WHERE account_id = ?", Integer.class, account);
        return new GrowthClaimSnapshot(claims, rewards, points);
    }

    private record GrowthClaimSnapshot(int claims, int taskRewardLogs, int totalPoints) { }

    @Test
    void forumKindsPersistAndSchoolRulesApplyToTheOriginalSession() throws Exception {
        long school = 7396;
        var student = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        var vent = body().put("kind", "VENT").put("body", "图书馆开放时间的建议");
        var lost = body().put("kind", "LOST_AND_FOUND").put("body", "食堂门口找到的蓝色水杯");
        lost.putObject("lostAndFound").put("orientation", "FOUND").put("itemCategory", "水杯")
                .put("occurredAt", "2026-01-01T12:00:00Z");
        for (var post : java.util.List.of(vent, lost)) {
            var receipt = student.post("/api/v2/contents", post);
            assertThat(receipt.status()).as("%s", receipt.body()).isEqualTo(201);
            var detail = student.get("/api/v2/contents/" + receipt.body().required("id").asText());
            assertThat(detail.status()).isEqualTo(200);
            assertThat(detail.body().required("kind").asText()).isEqualTo(post.required("kind").asText());
            if (post == lost) {
                assertThat(detail.body().required("lostAndFound").required("itemCategory").asText()).isEqualTo("水杯");
                assertThat(detail.body().required("lostAndFound").required("resolved").asBoolean()).isFalse();
            }
        }
        var draft = command("SAVE", 1, 0, "调整吐槽和失物招领投稿范围").put("mode", "OFF").put("studentVerificationEnabled", true);
        var actions = draft.putObject("actions");
        for (var key : java.util.List.of("forum.post.vent", "forum.post.lost_found")) {
            actions.putObject(key).put("unverified", "DENY").put("verified", "ALLOW");
        }
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var saved = admin.post(path, draft);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        assertThat(admin.post(path, command("PUBLISH", 1, 1, "生效").put("otpCode", bindTotp(admin).next())).status()).isEqualTo(200);
        assertThat(student.post("/api/v2/contents", vent).body().path("details").path("action").asText()).isEqualTo("forum.post.vent");
        assertThat(student.post("/api/v2/contents", lost).body().path("details").path("action").asText()).isEqualTo("forum.post.lost_found");
        assertThat(student.publishText("普通投稿仍可使用")).isNotBlank();
    }

    @Test
    void schoolVotingRuleReachesTheVotingEntryForAnExistingSession() throws Exception {
        long school = 7394;
        var admin = registerAndLoginAdmin(school);
        var student = registerAndLogin(school);
        var anotherSchool = registerAndLogin(7395);
        var codes = bindTotp(admin);
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var draft = command("SAVE", 1, 0, "本校未认证学生暂停投票").put("mode", "OFF").put("studentVerificationEnabled", true);
        draft.putObject("actions").putObject("forum.poll.vote").put("unverified", "DENY").put("verified", "ALLOW");
        var saved = admin.post(path, draft);
        assertThat(saved.status()).as("save %s", saved.body()).isEqualTo(200);
        assertThat(admin.post(path, command("PUBLISH", 1, 1, "发布投票规则").put("otpCode", codes.next())).status()).isEqualTo(200);
        String votePath = "/api/v2/contents/" + com.feige.v2.kernel.id.PublicId.random().value() + "/poll/vote";
        var option = body().put("optionId", com.feige.v2.kernel.id.PublicId.random().value());
        var denied = student.post(votePath, option);
        assertThat(denied.status()).isEqualTo(403);
        assertThat(denied.body().required("code").asText()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(denied.body().required("details").required("recovery").asText()).isEqualTo("VERIFY");
        assertThat(anotherSchool.post(votePath, option).status()).isEqualTo(404);
    }

    @Test
    void durableDraftsReachTheSchedulerAndRestoreAsNewVersions() throws Exception {
        long school = 7362L;
        Session admin = registerAndLoginAdmin(school);
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var first = command("SAVE",1,0,"接受新认证但不改变阅读策略")
                .put("mode","OFF").put("studentVerificationEnabled",true);
        String key = newKey("policy-save");
        var saved = admin.postWith(path,key,first);
        assertThat(saved.status()).as("save %s",saved.body()).isEqualTo(200);
        assertThat(admin.postWith(path,key,first).body()).isEqualTo(saved.body());
        assertThat(admin.postWith(path,key,first.deepCopy().put("reason","同键异参")).status()).isEqualTo(409);
        assertThat(admin.get(path).body().path("current").path("proposal").path("studentVerificationEnabled").asBoolean()).isFalse();
        var preview = body().put("expectedVersion",1).put("mode","OFF").put("studentVerificationEnabled",true);
        var openPreview = admin.post(path+"/preview",preview).body();
        var strictPreview = admin.post(path+"/preview",preview.deepCopy().put("mode","VERIFIED_SAME_SCHOOL")
                .put("studentVerificationEnabled",false)).body();
        assertCompleteActionDirectory(openPreview.path("actions"));
        assertThat(openPreview.path("unverifiedReader").asBoolean()).isTrue();
        assertThat(strictPreview.path("unverifiedReader").asBoolean()).isFalse();
        assertThat(strictPreview.path("newApplications").asBoolean()).isFalse();
        assertThat(strictPreview.path("pendingReviewContinues").asBoolean()).isTrue();
        assertThat(strictPreview.path("verifiedSameSchoolReader").asBoolean()).isTrue();
        assertThat(strictPreview.path("verifiedOtherSchoolReader").asBoolean()).isFalse();
        assertThat(admin.post(path,command("PUBLISH",1,1,"缺少 MFA")).status()).isEqualTo(403);
        TotpCodes codes = bindTotp(admin);
        var scheduled = command("SCHEDULE",1,1,"预约发布").put("otpCode",codes.next())
                .put("scheduledAt",java.time.Instant.now().plusSeconds(2).toString());
        var scheduledReceipt = admin.postWith(path,key,scheduled);
        assertThat(scheduledReceipt.status()).as("schedule %s",scheduledReceipt.body()).isEqualTo(200);
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(15)).until(() -> policyVersionFromDb(school)==2);
        var applied = admin.get(path).body();
        assertThat(applied.path("current").path("proposal").path("studentVerificationEnabled").asBoolean()).isTrue();
        assertThat(applied.path("draft").path("status").asText()).isEqualTo("PUBLISHED");
        assertThat(admin.get("/api/v2/auth/me/effective-actions").body().path("policyVersion").asLong()).isEqualTo(2);
        var rollback = command("ROLLBACK",2,3,"回退新申请受理").put("rollbackVersion",1).put("otpCode",codes.next());
        var restored = admin.post(path,rollback);
        assertThat(restored.status()).as("rollback %s",restored.body()).isEqualTo(200);
        var history = admin.get(path).body();
        assertThat(history.path("history").size()).isEqualTo(3);
        assertThat(history.path("operations").get(0).path("rollbackVersion").asLong()).isEqualTo(1);
        assertThat(history.path("current").path("proposal").path("studentVerificationEnabled").asBoolean()).isFalse();
        assertThat(policyVersionFromDb(school)).isEqualTo(3);
    }

    @Test
    void concurrentDraftWritersAndSupersededSchedulesCannotOverwriteAnotherVersion() throws Exception {
        long school = 7363L;
        Session admin = registerAndLoginAdmin(school);
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        var draft = command("SAVE",1,0,"保存学校草稿").put("mode","OFF").put("studentVerificationEnabled",true);
        var a = java.util.concurrent.CompletableFuture.supplyAsync(() -> admin.post(path,draft));
        var b = java.util.concurrent.CompletableFuture.supplyAsync(() -> admin.post(path,draft.deepCopy().put("reason","另一位编辑者")));
        assertThat(java.util.List.of(a.get().status(),b.get().status())).containsExactlyInAnyOrder(200,409);
        TotpCodes codes = bindTotp(admin);
        var future = java.time.Instant.now().plusSeconds(300).toString();
        assertThat(admin.post(path,command("SCHEDULE",1,1,"预约").put("scheduledAt",future).put("otpCode",codes.next())).status()).isEqualTo(200);
        assertThat(admin.post(path,draft.deepCopy().put("expectedDraftVersion",2)).status()).isEqualTo(409);
        assertThat(admin.get(path).body().path("draft").path("status").asText()).isEqualTo("SCHEDULED");
        assertThat(admin.post(path,command("CANCEL",1,2,"取消预约").put("otpCode",codes.next())).status()).isEqualTo(200);
        assertThat(admin.get(path).body().path("draft").path("status").asText()).isEqualTo("CANCELLED");
        assertThat(admin.post(path,draft.deepCopy().put("expectedDraftVersion",3)).status()).isEqualTo(200);
        assertThat(admin.post(path,command("SCHEDULE",1,4,"重新预约").put("scheduledAt",future).put("otpCode",codes.next())).status()).isEqualTo(200);
        changeAccessPolicy(admin,school,"VERIFIED_ONLY","旧 V2 入口发布更新版本",codes);
        var beforeDue = admin.get(path).body();
        assertThat(beforeDue.path("policyVersion").asLong()).isEqualTo(2);
        assertThat(beforeDue.path("draft").path("baseVersion").asLong()).isEqualTo(1);
        assertThat(beforeDue.path("draft").path("status").asText()).isEqualTo("SCHEDULED");
        // Put the saved appointment strictly in the past; the prior HTTP command uses the host clock
        // whereas this SQL fixture runs on the database server.
        assertThat(jdbc.update("UPDATE school_policy_draft SET scheduled_at='2000-01-01 00:00:00' WHERE tenant_id=? AND status='SCHEDULED'",school)).isEqualTo(1);
        var repository = new com.feige.v2.infrastructure.db.identity.JooqSchoolPolicyWorkflowRepository(dsl);
        assertThat(repository.draft(school).scheduledAt()).isBefore(java.time.Instant.now());
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT status FROM school_policy_draft WHERE tenant_id=?",String.class,school))
                        .isEqualTo("SUPERSEDED"));
        assertThat(policyVersionFromDb(school)).isEqualTo(2);
        var commands = admin.get(path).body().path("operations");
        assertThat(commands.size()).isEqualTo(5);
        assertThat(commands.get(0).path("operation").asText()).isEqualTo("SCHEDULE");
        assertThat(commands.get(0).path("scheduledAt").asText()).isNotBlank();
        assertThat(commands.get(2).path("operation").asText()).isEqualTo("CANCEL");
        assertThat(admin.get(path).body().path("history").size()).isEqualTo(2);
    }

    @Test
    void differentOperatorsAndSchoolsCanUseTheSameCommandKey() {
        long school = 7366;
        long otherSchool = 7367;
        var first = registerAndLoginAdmin(school);
        var second = registerAndLoginAdmin(school);
        var outside = registerAndLoginAdmin(otherSchool);
        var key = newKey("shared-save");
        var draft = command("SAVE",1,0,"首位经办人保存草稿").put("mode","OFF").put("studentVerificationEnabled",true);
        String path = "/api/v2/admin/schools/"+school+"/access-policy/workspace";
        assertThat(first.postWith(path,key,draft).status()).isEqualTo(200);
        assertThat(second.postWith(path,key,draft.deepCopy().put("expectedDraftVersion",1).put("reason","第二位经办人保存")).status())
                .isEqualTo(200);
        String outsidePath = "/api/v2/admin/schools/"+otherSchool+"/access-policy/workspace";
        assertThat(outside.postWith(outsidePath,key,draft).status()).isEqualTo(200);
        assertThat(first.get(path).body().required("operations").size()).isEqualTo(2);
        assertThat(outside.get(outsidePath).body().required("operations").size()).isOne();
    }

    @Autowired private com.feige.v2.identity.port.VerificationEvidencePort evidence;

    @Test
    void closureDuringStagingPreventsPendingInsertAndReplaysAnEarlierAcceptedApplication() throws Exception {
        long school = 7365;
        Session admin = registerAndLoginAdmin(school);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin,school,"OFF","开放认证受理",codes);
        Session existing = registerAndLogin(school);
        var existingBody = body().put("studentNumber","202611293652").put("verificationType","STUDENT_CARD");
        var key = newKey("application");
        var accepted = existing.postWith("/api/v2/verifications",key,existingBody);
        assertThat(accepted.status()).isEqualTo(201);
        Session delayed = registerAndLogin(school);
        String closeCode = codes.next();
        var staged = new java.util.concurrent.CountDownLatch(1);
        var finish = new java.util.concurrent.CountDownLatch(1);
        ((V2E2EObjectStorageDouble.InMemoryEvidence)evidence).afterStage.put(school,() -> {
            staged.countDown();
            try { if (!finish.await(30,java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("stage barrier timeout"); }
            catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
        });
        var apply = java.util.concurrent.CompletableFuture.supplyAsync(() -> delayed.post("/api/v2/verifications",
                body().put("studentNumber","202611293653").put("verificationType","STUDENT_CARD")));
        try {
            assertThat(staged.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var closed = put("/api/v2/admin/schools/"+school+"/access-policy",admin.accessToken,newKey("close"),
                    body().put("mode","OFF").put("studentVerificationEnabled",false).put("expectedVersion",2)
                            .put("reason","暂停新申请").put("otpCode",closeCode));
            assertThat(closed.status()).isEqualTo(200);
        } finally { finish.countDown(); }
        assertThat(apply.get().code()).isEqualTo("STUDENT_VERIFICATION_DISABLED");
        var replay = existing.postWith("/api/v2/verifications",key,existingBody);
        assertThat(replay.ok()).as("%s",replay.body()).isTrue();
        String acceptedId = accepted.body().required("id").asText();
        assertThat(replay.body().required("id").asText()).isEqualTo(acceptedId);
        assertThat(replay.body().required("replayed").asBoolean()).isTrue();
        assertThat(replay.body().hasNonNull("uploadUrl")).isFalse();
        var reissued = existing.post("/api/v2/verifications/"+acceptedId+"/evidence-upload-url",
                body().put("expectedVersion",accepted.body().required("version").asLong())
                        .put("evidenceVersion",accepted.body().required("evidenceVersion").asLong()));
        assertThat(reissued.ok()).as("%s",reissued.body()).isTrue();
        assertThat(reissued.body().required("uploadUrl").asText()).isNotBlank();
        var deniedGrant = admin.post("/api/v2/admin/users/"+delayed.accountId+"/verification/grant",
                body().put("studentNumber","202611293655").put("reason","线下学生证核验").put("otpCode",codes.next()));
        assertThat(deniedGrant.code()).as("%s",deniedGrant.body()).isEqualTo("STUDENT_VERIFICATION_DISABLED");
        assertThat(existing.postWith("/api/v2/verifications",key,existingBody.deepCopy().put("studentNumber","202611293654")).status()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_verification WHERE tenant_id=?",Integer.class,school)).isOne();
    }

    @Test
    void firstApplicationInitializesMissingSchoolPolicyAndDeclinesIntake() {
        long school = 7371;
        var student = registerAndLogin(school);
        jdbc.update("DELETE FROM school_policy_revision WHERE tenant_id=?",school);
        jdbc.update("DELETE FROM school_access_policy WHERE school_id=?",school);
        var response = student.post("/api/v2/verifications",
                body().put("studentNumber","202611290983").put("verificationType","STUDENT_CARD"));
        assertThat(response.code()).as("%s",response.body()).isEqualTo("STUDENT_VERIFICATION_DISABLED");
        assertThat(jdbc.queryForObject("SELECT policy_version FROM school_access_policy WHERE school_id=?",Long.class,school))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_policy_revision WHERE tenant_id=? AND policy_version=1",
                Integer.class,school)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_verification WHERE tenant_id=?",Integer.class,school)).isZero();
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.feige.v2.identity.port.IdempotentRequestLog requestLog;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void overlappingApplicationsRecheckTheReceiptAfterAnEmptyRead(boolean changedBody) throws Exception {
        long school = changedBody ? 7370 : 7369;
        var admin = registerAndLoginAdmin(school);
        var codes = bindTotp(admin);
        changeAccessPolicy(admin,school,"OFF","开放认证受理",codes);
        var student = registerAndLogin(school);
        var key = newKey("overlap");
        var request = body().put("studentNumber","202611290981").put("verificationType","STUDENT_CARD");
        var retryBody = changedBody ? request.deepCopy().put("studentNumber","202611290982") : request;
        var emptyRead = new java.util.concurrent.CountDownLatch(1);
        var firstCommitted = new java.util.concurrent.CountDownLatch(1);
        var holdOneRead = new java.util.concurrent.atomic.AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(call -> {
            var recorded = (java.util.Optional<?>)call.callRealMethod();
            if (recorded.isEmpty() && holdOneRead.compareAndSet(true,false)) {
                emptyRead.countDown();
                if (!firstCommitted.await(45,java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("first commit timed out");
            }
            return recorded;
        }).when(requestLog).find(org.mockito.ArgumentMatchers.endsWith(":"+key));
        String path = "/api/v2/verifications";
        var retry = java.util.concurrent.CompletableFuture.supplyAsync(() -> student.postWith(path,key,retryBody));
        Response accepted;
        try {
            assertThat(emptyRead.await(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            accepted = student.postWith(path,key,request);
            assertThat(accepted.status()).as("%s",accepted.body()).isEqualTo(201);
            if (changedBody) {
                var closed = put("/api/v2/admin/schools/"+school+"/access-policy",admin.accessToken,newKey("close"),
                        body().put("mode","OFF").put("studentVerificationEnabled",false).put("expectedVersion",2)
                                .put("reason","暂停新认证").put("otpCode",codes.next()));
                assertThat(closed.ok()).as("%s",closed.body()).isTrue();
            }
        } finally {
            firstCommitted.countDown();
        }
        var result = retry.get();
        if (changedBody) {
            assertThat(result.code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
            assertThat(result.status()).isEqualTo(409);
        } else {
            assertThat(result.ok()).as("%s",result.body()).isTrue();
            assertThat(result.body().required("id")).isEqualTo(accepted.body().required("id"));
            assertThat(result.body().required("replayed").asBoolean()).isTrue();
            assertThat(result.body().hasNonNull("uploadUrl")).isFalse();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM student_verification WHERE tenant_id=?",Integer.class,school)).isOne();
    }

    @Test
    void aHundredDisabledSchoolsCannotStarveTheNextScheduledPublication() {
        int first = 7510;
        var actor = com.feige.v2.kernel.id.PublicId.random().value();
        for (int school = first; school <= first + 100; school++) {
            seedSchool(school,"排期测试校"+school);
            jdbc.update("""
                    INSERT INTO school_policy_draft(tenant_id,draft_version,base_version,proposal,status,scheduled_at,actor_id,reason)
                    VALUES (?,1,1,JSON_OBJECT('mode','OFF','studentVerificationEnabled',true,'actions',JSON_OBJECT()),
                    'SCHEDULED','2099-01-01',UUID_TO_BIN(?),'期末申请')
                    """,school,actor);
        }
        jdbc.update("UPDATE school SET status='DISABLED' WHERE id>=? AND id<?",first,first+100);
        jdbc.update("UPDATE school_policy_draft SET scheduled_at='2000-01-01' WHERE tenant_id BETWEEN ? AND ?",first,first+100);
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(policyVersionFromDb(first+100)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_policy_draft WHERE tenant_id>=? AND tenant_id<? AND status='FAILED'",
                    Integer.class,first,first+100)).isEqualTo(100);
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_policy_revision WHERE tenant_id>=? AND tenant_id<? AND policy_version>1",
                Integer.class,first,first+100)).isZero();
        jdbc.update("UPDATE school SET status='ACTIVE' WHERE id=?",first);
        Session admin = registerAndLoginAdmin(first);
        var path = "/api/v2/admin/schools/"+first+"/access-policy/workspace";
        var failed = admin.get(path).body().path("draft");
        assertThat(failed.path("failureCode").asText()).isEqualTo("TENANT_DISABLED");
        assertThat(failed.path("attempts").asInt()).isOne();
        var codes = bindTotp(admin);
        var retry = admin.post(path,command("SCHEDULE",1,failed.path("version").asLong(),"人工重新预约")
                .put("otpCode",codes.next()).put("scheduledAt",java.time.Instant.now().plusSeconds(2).toString()));
        assertThat(retry.status()).as("%s",retry.body()).isEqualTo(200);
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(15)).until(() -> policyVersionFromDb(first)==2);
    }

    @Test
    void bothHistoryStreamsPageThroughOneHundredAndOneVersions() {
        long school = 7364;
        Session admin = registerAndLoginAdmin(school);
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        jdbc.update("UPDATE school_access_policy SET policy_version=101 WHERE school_id=?",school);
        for (int version = 1; version <= 101; version++) {
            if (version > 1) jdbc.update("""
                    INSERT INTO school_policy_revision (tenant_id,policy_version,mode,intake_enabled,action_matrix,source,created_at)
                    VALUES (?,?,'OFF',false,JSON_OBJECT(),'PUBLISHED',UTC_TIMESTAMP(6))
                    """,school,version);
            jdbc.update("""
                    INSERT INTO school_policy_command (tenant_id,actor_id,request_key,request_digest,operation,
                    policy_version,draft_version,reason,created_at) VALUES (?,UUID_TO_BIN(UUID()),?,'fixture','SAVE',?,?,'fixture',UTC_TIMESTAMP(6))
                    """,school,"fixture-"+version,version,version);
        }
        var first = admin.get(path).body();
        assertThat(first.path("history").size()).isEqualTo(100);
        var last = admin.get(path+"?historyBefore=2&operationBefore=2").body();
        assertThat(last.path("history").size()).isEqualTo(1);
        assertThat(last.path("history").get(0).path("version").asLong()).isEqualTo(1);
        assertThat(last.path("operations").size()).isEqualTo(1);
        assertThat(last.path("operations").get(0).path("draftVersion").asLong()).isEqualTo(1);
        assertThat(first.path("nextHistoryBefore").asLong()).isEqualTo(2);
        assertThat(first.path("nextOperationBefore").asLong()).isEqualTo(2);
        assertThat(last.hasNonNull("nextHistoryBefore")).isFalse();
        assertThat(last.hasNonNull("nextOperationBefore")).isFalse();
        for (int index = 0; index < 100; index++) {
            assertThat(first.path("history").get(index).path("version").asInt()).isEqualTo(101-index);
            assertThat(first.path("operations").get(index).path("draftVersion").asInt()).isEqualTo(101-index);
        }
    }

    @Test
    void policyWorkspaceShowsSchoolDefaultsAndProtectsUnwiredRows() {
        long school = 7361L;
        Session admin = registerAndLoginAdmin(school);
        String path = "/api/v2/admin/schools/" + school + "/access-policy/workspace";
        Response response = admin.get(path);
        assertThat(response.status()).as("学校策略工作区").isEqualTo(200);
        assertCompleteActionDirectory(response.body().path("actions"));
        long version = response.body().path("policyVersion").asLong();
        var command = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", 0).put("mode", "VERIFIED_ONLY").put("studentVerificationEnabled", false)
                .put("reason", "验证待接线动作拒绝变更");
        command.putObject("actions").putObject("forum.topic.apply").put("verified", "DENY").put("unverified", "DENY");
        assertThat(admin.post(path, command).status()).isEqualTo(400);
        assertThat(admin.get(path).body().path("policyVersion").asLong()).isEqualTo(version);
        assertThat(admin.get("/api/v2/admin/schools/" + SCHOOL_B + "/access-policy/workspace").status()).isEqualTo(403);
    }

    @Test
    @DisplayName("改学校策略必须过二次因子：未绑定 403、码错 403，两种失败都不留下任何写入")
    void accessPolicyChangeIsGatedBySecondFactor() {
        Session admin = registerAndLoginAdmin(SCHOOL_C);
        long versionBefore = policyVersionFromDb(SCHOOL_C);

        Response noOtp = put("/api/v2/admin/schools/" + SCHOOL_C + "/access-policy", admin.accessToken,
                newKey("policy"), body().put("mode", "VERIFIED_ONLY").put("expectedVersion", versionBefore).put("reason", "E2E：管理员未绑定二次因子"));
        assertThat(noOtp.status()).as("未绑定 MFA 的高风险动作必须拒（信封=%s）", noOtp.body()).isEqualTo(403);
        assertThat(noOtp.code()).isEqualTo("AUTH_MFA_REQUIRED");
        assertPolicyUntouched(SCHOOL_C, "OFF", versionBefore, "未绑定 MFA 被拒之后");

        TotpCodes codes = bindTotp(admin);
        Response badOtp = put("/api/v2/admin/schools/" + SCHOOL_C + "/access-policy", admin.accessToken,
                newKey("policy"), body().put("mode", "VERIFIED_ONLY").put("expectedVersion", versionBefore).put("reason", "E2E：口令不在窗口内")
                        .put("otpCode", codes.unusableCode()));
        // 实测口径：**"没绑"是 403，"绑了但口令不对"是 401**（AUTH_MFA_INVALID 的 httpStatus=401）。
        // 差异要登记，但它不是可利用缺陷：共享请求层的 canRetryOn401 本来就"写请求 401 不重试"
        // （packages/api-core/src/index.ts），所以不会把一次敲错口令变成静默重放；
        // 代价只是错误分类——口令错不等于凭证失效，客户端按 401 去刷令牌是白跑一圈。
        assertThat(badOtp.status()).as("错口令同样拒（信封=%s）", badOtp.body()).isEqualTo(401);
        assertThat(badOtp.code()).isEqualTo("AUTH_MFA_INVALID");
        assertPolicyUntouched(SCHOOL_C, "OFF", versionBefore, "口令错误被拒之后");

        JsonNode updated = changeAccessPolicy(admin, SCHOOL_C, "VERIFIED_ONLY", "E2E：收紧到仅已认证可见", codes);
        assertThat(updated.path("mode").asText()).isEqualTo("VERIFIED_ONLY");
        assertThat(updated.path("studentVerificationEnabled").asBoolean())
                .as("显式开启认证受理").isTrue();
        assertThat(updated.path("policyVersion").asLong()).isEqualTo(versionBefore + 1);
        assertPolicyUntouched(SCHOOL_C, "VERIFIED_ONLY", versionBefore + 1, "二次因子通过之后");
        Response stale = put("/api/v2/admin/schools/" + SCHOOL_C + "/access-policy", admin.accessToken,
                newKey("policy"), body().put("mode", "OFF").put("expectedVersion", versionBefore)
                        .put("reason", "测试使用旧版表单再次提交").put("otpCode", codes.next()));
        assertThat(stale.status()).as("旧表单提交必须报告版本冲突").isEqualTo(409);
        assertPolicyUntouched(SCHOOL_C, "VERIFIED_ONLY", versionBefore + 1, "过期表单之后");
    }

    @Test
    @DisplayName("VERIFIED_ONLY 只放行同校已认证读者；被拒读者拿固定占位，且各桶缓存与判定同向")
    void verifiedOnlyGateSplitsReadersByTheirOwnVerification() {
        Session admin = registerAndLoginAdmin(SCHOOL_D);
        TotpCodes codes = bindTotp(admin);
        long policyVersion = changeAccessPolicy(admin, SCHOOL_D, "VERIFIED_ONLY", "E2E：闸门用例收紧", codes)
                .path("policyVersion").asLong();

        // 作者必须先成为"已认证学生"，闸门才保护得到他这条内容（快照只在写入时冻结一次）。
        Session author = registerAndLogin(SCHOOL_D);
        submitAndApproveVerification(author, admin, codes);
        String tail = "只有放行才该出现的尾巴" + randomHex(12);
        String text = "已认证同学可见的正文，前段是为了把摘要窗口撑开的重复句。"
                + "已认证同学可见的正文，前段是为了把摘要窗口撑开的重复句。" + tail;
        String contentId = publishApprovedText(author, admin, text);

        byte[] contentKey = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                java.util.UUID.fromString(contentId));
        assertThat(jdbc.queryForObject("SELECT author_verification FROM content WHERE id = ?", String.class,
                contentKey))
                .as("作者认证态随写入冻结进行（这是闸门生效的前提）").isEqualTo("VERIFIED");

        Session verifiedReader = registerAndLogin(SCHOOL_D);
        submitAndApproveVerification(verifiedReader, admin, codes);
        Session pendingReader = registerAndLogin(SCHOOL_D);
        assertThat(post("/api/v2/verifications", pendingReader.accessToken, newKey("ver-apply"),
                body().put("studentNumber", "E2E" + randomHex(8).toUpperCase(java.util.Locale.ROOT))
                        .put("verificationType", "STUDENT_CARD")).status()).isEqualTo(201);
        Session unverifiedReader = registerAndLogin(SCHOOL_D);
        Session otherSchoolReader = registerAndLogin(SCHOOL_B);

        // ① 同校 + 已认证：唯一的放行读者类别。
        Response granted = verifiedReader.get("/api/v2/contents/" + contentId);
        assertThat(granted.status()).isEqualTo(200);
        assertThat(granted.body().path("accessGranted").asBoolean()).isTrue();
        assertThat(granted.body().path("body").asText()).isEqualTo(text);
        assertThat(granted.body().path("author").path("verification").asText()).isEqualTo("VERIFIED");
        assertThat(granted.body().path("author").path("masked").asBoolean()).isFalse();

        // ② 同校但未认证（PENDING 与 UNVERIFIED 两类）：请求仍 200，正文换成固定占位。
        assertDeniedPlaceholder(pendingReader, contentId, tail);
        assertDeniedPlaceholder(unverifiedReader, contentId, tail);
        // ③ 跨校：先被可见性范围闸门拒（DENY 的词汇与策略拒同为占位，读者无从分辨内容是否存在）。
        assertDeniedPlaceholder(otherSchoolReader, contentId, tail);

        // 写侧同样过闸门：被拒读者连"点赞"这一格都点不动，且错误码说明的是认证而不是"没权限"。
        Response liked = pendingReader.post("/api/v2/reactions",
                body().put("targetType", "CONTENT").put("targetId", contentId).put("kind", "LIKE"));
        assertThat(liked.status()).as("未认证读者不得对已认证作者的内容互动（信封=%s）", liked.body()).isEqualTo(403);
        assertThat(liked.code()).isEqualTo("STUDENT_VERIFICATION_REQUIRED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_reaction WHERE target_id = ? "
                        + "AND kind = 'LIKE' AND revoked_at IS NULL", Integer.class, contentKey))
                .as("拒绝必须落在写之前，不能留下反应事实").isZero();

        // 缓存分桶（B2 语义）：拒绝投影不落缓存——详情缓存键只有读者类别维度、没有关系维度，
        // FRIENDS_ONLY 场景下"被拒投影"一旦落桶，同桶的放行读者会被毒化成占位（ContentOutletService
        // detail 的落库决策注释）。因此四类读者访问后，缓存里只有放行读者那一桶。
        Map<String, String> buckets = detailBuckets(SCHOOL_D, policyVersion, contentId);
        assertThat(buckets).as("拒绝不落缓存：只有放行读者（同校已认证）产生缓存条目")
                .containsOnlyKeys("VERIFIED_SAME_SCHOOL");
        assertThat(buckets.get("VERIFIED_SAME_SCHOOL")).contains("\"allowed\":true");
        assertThat(buckets.get("VERIFIED_SAME_SCHOOL")).contains(tail);
        // "谁先访问谁定义可见性"的唯一实防：被拒读者先访问过之后，放行桶不被毒化——
        // 放行读者再读一次仍拿全文（若拒绝投影落了共享桶，这里会变成占位）。
        Response reReadAfterDenials = verifiedReader.get("/api/v2/contents/" + contentId);
        assertThat(reReadAfterDenials.status()).isEqualTo(200);
        assertThat(reReadAfterDenials.body().path("body").asText()).isEqualTo(text);
        assertThat(detailBuckets(SCHOOL_D, policyVersion, contentId))
                .as("被拒读者多次访问后仍只有放行一桶").containsOnlyKeys("VERIFIED_SAME_SCHOOL");
    }

    @Test
    @DisplayName("同一条 PUBLIC 内容：VERIFIED_SAME_SCHOOL 拒外校已认证读者，改成 VERIFIED_ONLY 就放行")
    void sameSchoolModeIsStrictlyNarrowerThanVerifiedOnly() {
        // 两校分别开启受理，分别使用本校的帖子阅读模式。
        Session homeAdmin = registerAndLoginAdmin(SCHOOL_E);
        TotpCodes homeCodes = bindTotp(homeAdmin);
        changeAccessPolicy(homeAdmin, SCHOOL_E, "VERIFIED_SAME_SCHOOL", "E2E：收紧到同校已认证", homeCodes);
        Session peerAdmin = registerAndLoginAdmin(SCHOOL_F);
        TotpCodes peerCodes = bindTotp(peerAdmin);
        changeAccessPolicy(peerAdmin, SCHOOL_F, "VERIFIED_ONLY", "E2E：F 校只做认证签发，不参与门槛对照", peerCodes);

        Session author = registerAndLogin(SCHOOL_E);
        submitAndApproveVerification(author, homeAdmin, homeCodes);
        String tail = "只有该放行才出现的尾巴" + randomHex(12);
        String text = "认证作者面向全校外的公开正文，前段是为撑开摘要窗口的重复句。"
                + "认证作者面向全校外的公开正文，前段是为撑开摘要窗口的重复句。" + tail;
        // 必须是 PUBLIC：SCHOOL_ONLY 会让外校读者先撞上可见性范围闸门，认证模式根本没机会被评估。
        String contentId = publishApprovedText(author, homeAdmin, text, "PUBLIC");

        // 外校读者自己也是"已认证学生"——两条模式唯一的差值就在"同不同校"这一格。
        Session outsider = registerAndLogin(SCHOOL_F);
        submitAndApproveVerification(outsider, peerAdmin, peerCodes);
        assertThat(outsider.get("/api/v2/auth/me").body().path("verification").asText())
                .as("对照前提：这位读者在本校确已认证").isEqualTo("VERIFIED");

        assertDeniedPlaceholder(outsider, contentId, tail);
        assertThat(outsider.get("/api/v2/contents/" + contentId).body().path("author").path("verification").asText(""))
                .as("被拒的读者不得从作者侧写里读出\"这人已认证\"这类身份事实").isEmpty();

        // 同一位读者、同一条内容、只换作者学校的策略：判定必须翻过来。
        // 两次读落在不同 policy_version 的键上，所以第二次的放行不可能是"蹭"第一次的缓存。
        long widened = changeAccessPolicy(homeAdmin, SCHOOL_E, "VERIFIED_ONLY", "E2E：放宽到任意已认证", homeCodes)
                .path("policyVersion").asLong();
        Response after = outsider.get("/api/v2/contents/" + contentId);
        assertThat(after.status()).isEqualTo(200);
        assertThat(after.body().path("accessGranted").asBoolean())
                .as("VERIFIED_ONLY 不看学校，已认证就该放行（信封=%s）", after.body()).isTrue();
        assertThat(after.body().path("body").asText()).isEqualTo(text);
        assertThat(detailBuckets(SCHOOL_E, widened, contentId).keySet())
                .as("外校已认证读者单独占一类桶，不能与同校桶混用")
                .containsExactly("VERIFIED_OTHER_SCHOOL");
    }

    // ------------------------------------------------------------------ 本类专用判据

    private static void assertCompleteActionDirectory(JsonNode actions) {
        var actual = java.util.stream.StreamSupport.stream(actions.spliterator(), false)
                .map(row -> row.path("key").asText())
                .toList();
        var expected = java.util.Arrays.stream(com.feige.v2.contracts.access.BusinessAction.values())
                .map(action -> action.key)
                .toList();
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    private void assertDeniedPlaceholder(Session reader, String contentId, String tail) {
        Response denied = reader.get("/api/v2/contents/" + contentId);
        assertThat(denied.status()).as("无权读仍返 200，正文换占位（V2 的拒绝词汇）").isEqualTo(200);
        assertThat(denied.body().has("body")).as("无权读者不得拿到正文字段").isFalse();
        assertThat(denied.body().path("accessGranted").asBoolean()).isFalse();
        assertThat(denied.body().path("excerpt").asText())
                .as("占位是固定文案，不是正文前缀").isEqualTo("[内容因学生认证策略不可见]");
        assertThat(denied.body().toString()).as("整个信封里不得出现正文尾段").doesNotContain(tail);
        // 被拒时作者侧写不得可归因。判据打在"作者标识不得出现"上，而不是 masked 那个布尔：
        // 实测被拒信封里的 author.masked 仍是 false，所以拿它当"已脱敏"的证据会被绕过；
        // 真正能守住这条的是 authorId / handle 有没有被置空（AuthorPresentation.undisclosed）。
        JsonNode author = denied.body().path("author");
        assertThat(author.path("authorId").asText(""))
                .as("无权读者的信封里不得出现作者标识（author 节点=%s）", author).isBlank();
        assertThat(author.path("handle").asText(""))
                .as("作者昵称同样不得回带（author 节点=%s）", author).isBlank();
    }

    /** detail 出口按读者类别归组：key 形状 {@code v2:content:<tenant>:<policyVersion>:<CLASS>:detail:<id>}。 */
    private Map<String, String> detailBuckets(long tenantId, long policyVersion, String contentId) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : redis.keys("v2:content:" + tenantId + ":" + policyVersion + ":*:detail:" + contentId)) {
            String[] parts = key.split(":");
            out.putIfAbsent(parts[4], redis.opsForValue().get(key));
        }
        return out;
    }

    private long policyVersionFromDb(long schoolId) {
        return ((Number) jdbc.queryForMap("SELECT policy_version AS v FROM school_access_policy "
                + "WHERE school_id = ?", schoolId).get("v")).longValue();
    }

    private void assertPolicyUntouched(long schoolId, String expectedMode, long expectedVersion, String when) {
        Map<String, Object> row = jdbc.queryForMap("SELECT mode, policy_version AS v FROM school_access_policy "
                + "WHERE school_id = ?", schoolId);
        assertThat(String.valueOf(row.get("mode"))).as(when + "：库里的模式").isEqualTo(expectedMode);
        assertThat(((Number) row.get("v")).longValue()).as(when + "：策略版本未推进").isEqualTo(expectedVersion);
    }
}
