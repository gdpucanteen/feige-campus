package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentDetailView;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.OutletProjection;
import com.feige.v2.content.domain.AccessPurpose;
import com.feige.v2.content.domain.ContentInteractionAction;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 主执行文档 §5.2 的验收矩阵：学校开启认证后，未认证用户不得读取认证用户发布内容的
 * 正文、评论、回复、转发附言、搜索摘要、通知正文、WS 正文与 AI 摘要。
 *
 * <p>三档策略 ×（匿名访客 / 未认证 / 待审 / 已驳回 / 已过期 / 已撤销 / 同校已认证 /
 * 异校已认证 / 作者本人 / 平台管理员审核视角），每个组合断言八个出口口径一致。
 */
@DisplayName("§5.2 学生认证内容可见性验收矩阵")
class StudentContentVisibilityTest {

    private static final String SECRET = ContentFixtures.SECRET_BODY;
    private static final String SECRET_TEXT = SECRET;
    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final PublicId SAME_SCHOOL_READER = id("c1");
    private static final PublicId OTHER_SCHOOL_READER = id("c2");
    private static final PublicId PLATFORM_ADMIN = PublicId.parse(ContentFixtures.PLATFORM_ADMIN_ID);

    /** 读者身份：每档策略下的预期写在枚举里，便于评审"预期"而不是实现。 */
    enum ReaderCase {
        ANONYMOUS, UNVERIFIED, PENDING, REJECTED, EXPIRED, REVOKED,
        VERIFIED_SAME_SCHOOL, VERIFIED_OTHER_SCHOOL, AUTHOR_SELF, PLATFORM_ADMIN_REVIEW;

        /** 用户侧出口（详情/列表/搜索摘要/分享/评论/通知/WS/AI）是否允许。 */
        boolean userReadAllowed(SchoolAccessPolicyMode mode) {
            return switch (mode) {
                case OFF -> true;
                case VERIFIED_ONLY -> this == VERIFIED_SAME_SCHOOL || this == VERIFIED_OTHER_SCHOOL
                        || this == AUTHOR_SELF;
                case VERIFIED_SAME_SCHOOL -> this == VERIFIED_SAME_SCHOOL || this == AUTHOR_SELF;
            };
        }

        /** 审核视角单独判定：平台管理员在审计留痕下可读，但普通出口不得复用这一结论。 */
        boolean auditReadAllowed(SchoolAccessPolicyMode mode) {
            return this == PLATFORM_ADMIN_REVIEW || this == AUTHOR_SELF || userReadAllowed(mode);
        }
    }

    static Stream<Arguments> matrix() {
        return Arrays.stream(SchoolAccessPolicyMode.values())
                .flatMap(mode -> Arrays.stream(ReaderCase.values()).map(reader -> Arguments.of(mode, reader)));
    }

    @ParameterizedTest(name = "策略 {0} × 读者 {1}")
    @MethodSource("matrix")
    @DisplayName("八个出口对同一读者给出同一结论，拒绝时只出现占位文案")
    void eightOutletsAgreeForEveryCombination(SchoolAccessPolicyMode mode, ReaderCase reader) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(mode);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess viewer = viewerOf(world, reader);
        boolean allowed = reader.userReadAllowed(mode);

        assertDetail(world, viewer, contentId, allowed);
        assertList(world, viewer, allowed);
        assertProjection("搜索摘要", world.outlets.searchSummary(viewer, contentId), allowed);
        assertComments(world, viewer, contentId, allowed);
        assertProjection("通知正文", world.outlets.notificationBody(viewer, contentId), allowed);
        assertProjection("WS 正文", world.outlets.realtimeBody(viewer, contentId), allowed);
        assertProjection("AI 摘要", world.outlets.aiSummaryInput(viewer, contentId), allowed);
    }

    @ParameterizedTest(name = "审核视角 {0} × {1}")
    @MethodSource("matrix")
    @DisplayName("审核视角在审计理由下可读原文，普通出口仍按读者身份判定")
    void auditViewIsSeparateFromUserRead(SchoolAccessPolicyMode mode, ReaderCase reader) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(mode);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess viewer = viewerOf(world, reader);

        ContentDetailView audited = world.outlets.detail(viewer, contentId, AccessPurpose.ADMIN_REVIEW,
                "争议工单 #4711");
        assertThat(audited.body().allowed())
                .as("审核视角在 %s × %s 下的预期", mode, reader)
                .isEqualTo(reader.auditReadAllowed(mode));
        if (audited.body().allowed() && !reader.userReadAllowed(mode)) {
            assertThat(audited.body().text()).contains(SECRET);
            assertThat(world.outlets.notificationBody(viewer, contentId).allowed())
                    .as("普通通知出口不得复用审核判定")
                    .isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(SchoolAccessPolicyMode.class)
    @DisplayName("读不到源内容的人不能转发：转发附言不能成为绕过认证的旁路")
    void repostRequiresReadingTheSource(SchoolAccessPolicyMode mode) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(mode);
        PublicId sourceId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        PublicId reposter = id("d1");
        world.authors.register(reposter, "转发同学", ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED);
        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(reposter, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null, "repostkey01");
        ContentCommands.Repost cmd = new ContentCommands.Repost(sourceId, ContentFixtures.SECRET_NOTE,
                PublicId.parse(ContentFixtures.BOARD_ID), List.of(), List.of(),
                ContentVisibilitySnapshot.Visibility.PUBLIC, false);

        if (mode == SchoolAccessPolicyMode.OFF) {
            PublicId repostId = world.service.repost(writer.context(), cmd).contentId();
            world.approve(repostId);
            assertThat(world.outlets.repostNoteView(viewerOf(world, ReaderCase.UNVERIFIED), repostId).text())
                    .isEqualTo(ContentFixtures.SECRET_NOTE);
            // 源内容正文只以摘要形式出现在转发视图里。
            assertThat(world.outlets.repostNoteView(viewerOf(world, ReaderCase.UNVERIFIED), repostId).text())
                    .doesNotContain(SECRET);
        } else {
            assertThatThrownBy(() -> world.service.repost(writer.context(), cmd))
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
            assertThat(world.contents.findRecordById(sourceId)).isPresent();
        }
    }

    @Test
    @DisplayName("索引未重建 + ES 忽略 policy filter 时，应用层仍逐条判定；重算后文档不再含正文")
    void searchDegradeStillEnforced() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        assertThat(world.search.docs.get(contentId.value()).excerpt()).contains(SECRET);

        // 学校临时开启闸门，但索引还没被 worker 重建：文档里仍是明文摘要。
        world.useMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        world.search.ignorePolicyFilter = true;
        ViewerAccess unverified = viewerOf(world, ReaderCase.UNVERIFIED);
        CursorPage<ContentListItem> hits = world.outlets.search(unverified,
                new com.feige.v2.content.port.SearchIndexPort.Query(ContentFixtures.SCHOOL_A, SECRET, null, null, 10));
        assertThat(hits.items()).as("降级链路必须逐条判定").isEmpty();

        CursorPage<ContentListItem> verifiedHits = world.outlets.search(viewerOf(world, ReaderCase.VERIFIED_SAME_SCHOOL),
                new com.feige.v2.content.port.SearchIndexPort.Query(ContentFixtures.SCHOOL_A, SECRET, null, null, 10));
        assertThat(verifiedHits.items()).hasSize(1);

        var recomputed = world.outlets.indexDocument(contentId);
        assertThat(recomputed.hiddenFromUnverified()).isTrue();
        assertThat(recomputed.excerpt()).doesNotContain(SECRET);
        assertThat(recomputed.exposedAuthorId()).isEqualTo(AUTHOR.value());
    }

    @ParameterizedTest
    @EnumSource(SchoolAccessPolicyMode.class)
    @DisplayName("缓存 key 含 tenantId + policyVersion + viewerVerificationClass")
    void cacheKeyCarriesPolicyVersion(SchoolAccessPolicyMode mode) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(mode);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        long version = world.accessPolicy.policyOf(ContentFixtures.SCHOOL_A).policyVersion();
        ViewerAccess unverified = viewerOf(world, ReaderCase.UNVERIFIED);
        ViewerAccess verified = viewerOf(world, ReaderCase.VERIFIED_SAME_SCHOOL);

        String unverifiedKey = world.keys.detail(ContentFixtures.SCHOOL_A, version, unverified, contentId);
        String verifiedKey = world.keys.detail(ContentFixtures.SCHOOL_A, version, verified, contentId);
        assertThat(unverifiedKey)
                .contains(":" + ContentFixtures.SCHOOL_A + ":")
                .contains(":" + version + ":")
                .contains(ViewerClass.UNVERIFIED.name());
        assertThat(verifiedKey).contains(ViewerClass.VERIFIED_SAME_SCHOOL.name());
        assertThat(unverifiedKey).isNotEqualTo(verifiedKey);
        assertThat(world.keys.detail(ContentFixtures.SCHOOL_A, version + 1, unverified, contentId))
                .as("策略版本一变 key 必变")
                .isNotEqualTo(unverifiedKey);
    }

    @Test
    @DisplayName("策略从 OFF 升级为 VERIFIED_SAME_SCHOOL 后，无权读者吃不到旧缓存里的正文")
    void policyVersionChangeInvalidatesStaleProjection() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        long versionOne = world.accessPolicy.policyOf(ContentFixtures.SCHOOL_A).policyVersion();
        ViewerAccess unverified = viewerOf(world, ReaderCase.UNVERIFIED);
        ViewerAccess verified = viewerOf(world, ReaderCase.VERIFIED_SAME_SCHOOL);

        // OFF 档：两类读者都放行，各自类别下都写了投影缓存。
        assertThat(world.outlets.detail(unverified, contentId).body().text()).contains(SECRET);
        assertThat(world.outlets.detail(verified, contentId).body().text()).contains(SECRET);
        String unverifiedKey = world.keys.detail(ContentFixtures.SCHOOL_A, versionOne, unverified, contentId);
        assertThat(world.cache.entries).containsKey(unverifiedKey);

        world.useMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        long versionTwo = world.accessPolicy.policyOf(ContentFixtures.SCHOOL_A).policyVersion();
        assertThat(versionTwo).isGreaterThan(versionOne);
        assertThat(world.keys.detail(ContentFixtures.SCHOOL_A, versionTwo, unverified, contentId))
                .as("新策略下 key 已换代，旧条目不可能被命中")
                .isNotEqualTo(unverifiedKey);

        ContentDetailView afterUpgrade = world.outlets.detail(unverified, contentId);
        assertThat(afterUpgrade.body().allowed()).isFalse();
        assertThat(afterUpgrade.body().text()).isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(afterUpgrade.body().text()).doesNotContain(SECRET);

        var change = world.service.handleAccessPolicyChange(ContentFixtures.SCHOOL_A, versionOne, versionTwo,
                null, 20);
        assertThat(change.evictedKeys()).isPositive();
        assertThat(change.reindexedContentIds()).contains(contentId);
        assertThat(world.cache.entries.keySet()).noneMatch(key -> key.contains(":" + versionOne + ":"));
    }

    @Test
    @DisplayName("缓存命中路径不丢作者认证状态：实名与匿名作者的 verification 第二次读取仍在")
    void cacheHitPreservesAuthorVerification() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        ViewerAccess verified = viewerOf(world, ReaderCase.VERIFIED_SAME_SCHOOL);

        // 实名作者：第一次读走"未命中"写缓存，第二次读必须从缓存重建出同一认证状态。
        PublicId named = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ContentDetailView firstRead = world.outlets.detail(verified, named);
        assertThat(firstRead.servedFromCache()).as("首读必须未命中").isFalse();
        assertThat(firstRead.author().verification()).isEqualTo(VerificationStatus.VERIFIED);

        String cacheKey = firstRead.cacheKey();
        assertThat(world.cache.entries.get(cacheKey).authorVerification()).isEqualTo("VERIFIED");

        ContentDetailView secondRead = world.outlets.detail(verified, named);
        assertThat(secondRead.servedFromCache()).as("二读必须命中缓存").isTrue();
        assertThat(secondRead.author().exposedAuthorId()).isEqualTo(AUTHOR);
        assertThat(secondRead.author().handle()).isNotNull();
        assertThat(secondRead.author().verification())
                .as("缓存命中路径丢了 verification 等于列表页认证标消失")
                .isEqualTo(VerificationStatus.VERIFIED);

        // 匿名作者：缓存里的作者本来就是脱敏形态，认证状态同样必须随投影往返存活。
        PublicId anonAuthorId = id("c3");
        PublicId anon = world.publishVerifiedAuthorPost(anonAuthorId, true,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        world.outlets.detail(verified, anon);
        ContentDetailView anonCached = world.outlets.detail(verified, anon);
        assertThat(anonCached.servedFromCache()).isTrue();
        assertThat(anonCached.author().masked()).isTrue();
        assertThat(anonCached.author().verification()).isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    @DisplayName("列表出口的作者呈现带认证状态：详情与列表同一份 AuthorPresentation")
    void listItemsCarryAuthorVerification() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.publishVerifiedAuthorPost(AUTHOR, false, ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess verified = viewerOf(world, ReaderCase.VERIFIED_SAME_SCHOOL);

        CursorPage<ContentListItem> page = world.service.profileFeed(verified, ContentFixtures.SCHOOL_A, AUTHOR,
                null, 20);
        assertThat(page.items()).hasSize(1);
        ContentListItem item = page.items().get(0);
        assertThat(item.author().verification())
                .as("列表页认证标取自与详情同一份冻结快照")
                .isEqualTo(VerificationStatus.VERIFIED);
        assertThat(item.excerpt().allowed()).isTrue();
    }

    @Test
    @DisplayName("异校管理员无审核作用域；越权审核回落普通判定")
    void crossSchoolAdminCannotReview() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess foreignAdmin = ContentFixtures.viewer(id("e1"), ActorRole.SCHOOL_ADMIN,
                ContentFixtures.SCHOOL_B, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_B);

        ContentDetailView view = world.outlets.detail(foreignAdmin, contentId, AccessPurpose.ADMIN_REVIEW,
                "误操作尝试");
        assertThat(view.body().allowed()).isFalse();
        assertThat(view.body().denial()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        assertThat(view.body().text()).isEqualTo(AccessDecision.MASKED_EXCERPT);
    }

    @Test
    @DisplayName("无跨校授权的平台管理员不能审核读取或管理异校内容")
    void platformRoleAloneDoesNotGrantCrossSchoolModeration() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess unscopePlatformAdmin = ContentFixtures.viewer(PLATFORM_ADMIN, ActorRole.PLATFORM_ADMIN,
                ContentFixtures.SCHOOL_B, VerificationStatus.UNVERIFIED, null);
        var content = world.contents.findById(contentId).orElseThrow();

        assertThat(world.outlets.detail(unscopePlatformAdmin, contentId, AccessPurpose.ADMIN_REVIEW,
                "跨校审核请求").body().allowed()).isFalse();
        assertThat(world.accessPolicy.canInteract(unscopePlatformAdmin, content,
                ContentInteractionAction.MODERATE).allowed()).isFalse();
    }

    @Test
    @DisplayName("未授权审核请求不得借审核意图读取异校未发布草稿")
    void unauthorizedReviewCannotReadDraft() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        world.authors.register(AUTHOR, "草稿作者", ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED);
        PublicId draft = world.service.publish(new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null, "draftscope01").context(),
                new ContentCommands.Publish(ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), SECRET_TEXT, List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, false,
                        null, null)).contentId();
        ViewerAccess unauthorized = ContentFixtures.viewer(PLATFORM_ADMIN, ActorRole.PLATFORM_ADMIN,
                ContentFixtures.SCHOOL_B, VerificationStatus.UNVERIFIED, null);

        assertThat(world.outlets.detail(unauthorized, draft, AccessPurpose.ADMIN_REVIEW,
                "跨校审核请求").body().allowed()).isFalse();
    }

    @Test
    @DisplayName("显式跨校授权的平台管理员可以审核与管理异校内容")
    void explicitlyScopedPlatformAdminCanModerate() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ActiveTenant tenant = new ActiveTenant(PLATFORM_ADMIN, ContentFixtures.SCHOOL_B,
                ContentFixtures.SCHOOL_B, ActorRole.PLATFORM_ADMIN, 1L,
                Set.of(ActiveTenant.PLATFORM_SCOPE));
        CommandContext command = new CommandContext(tenant, VerificationStatus.UNVERIFIED, null,
                IdempotencyKey.of("moderatescope01"), "trace-1");
        ViewerAccess viewer = command.viewerAccess(1L);

        assertThat(world.outlets.detail(viewer, contentId, AccessPurpose.ADMIN_REVIEW,
                "跨校审核请求").body().allowed()).isTrue();
        assertThat(world.service.moderate(command, contentId, ContentApplicationService.Moderation.PIN,
                "显式授权跨校置顶").contentId()).isEqualTo(contentId);
    }

    @Test
    @DisplayName("审核视角缺少审计理由直接拒绝：不能靠角色名默认放行")
    void reviewWithoutJustificationFails() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess admin = ContentFixtures.viewer(PLATFORM_ADMIN, ActorRole.PLATFORM_ADMIN,
                ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null);

        assertThatThrownBy(() -> world.outlets.detail(admin, contentId, AccessPurpose.ADMIN_REVIEW, "  "))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("SCHOOL_ONLY 内容对校外读者按租户拒绝，同校未认证读者可读（作者未过闸门时不叠加）")
    void schoolOnlyVisibility() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.OFF);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY);
        ViewerAccess outsider = ContentFixtures.viewer(SAME_SCHOOL_READER, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_B, VerificationStatus.UNVERIFIED, null);

        ContentDetailView denied = world.outlets.detail(outsider, contentId);
        assertThat(denied.body().allowed()).isFalse();
        assertThat(denied.body().denial()).isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThat(world.outlets.detail(viewerOf(world, ReaderCase.UNVERIFIED), contentId).body().text())
                .contains(SECRET);
    }

    @Test
    @DisplayName("P2-14 回归：被拒详情不泄漏元数据——板块/发布时刻置空，话题/媒体不解析")
    void deniedDetailBlanksOptionalMetadata() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess unverified = viewerOf(world, ReaderCase.UNVERIFIED);

        ContentDetailView denied = world.outlets.detail(unverified, contentId);
        assertThat(denied.body().allowed()).isFalse();
        assertThat(denied.boardId()).as("板块归属不外泄").isNull();
        assertThat(denied.publishedAt()).as("发布时刻不外泄").isNull();
        assertThat(denied.topics()).as("话题面不解析不外泄").isEmpty();
        assertThat(denied.sourceContentId()).as("转发源不外泄").isNull();

        // 允许读的路径不受影响：元数据照常下发
        ContentDetailView allowed = world.outlets.detail(viewerOf(world, ReaderCase.VERIFIED_SAME_SCHOOL), contentId);
        assertThat(allowed.body().allowed()).isTrue();
        assertThat(allowed.boardId()).as("允许读的路径板块照常").isEqualTo(PublicId.parse(ContentFixtures.BOARD_ID));
    }

    @Test
    @DisplayName("未认证作者的内容不受闸门保护：闸门只保护认证用户")
    void unverifiedAuthorContentStaysReadable() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        PublicId amateur = id("f1");
        PublicId contentId = world.publishPublished(amateur, VerificationStatus.UNVERIFIED, null, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC, SECRET_TEXT);

        assertThat(world.outlets.detail(viewerOf(world, ReaderCase.UNVERIFIED), contentId).body().text())
                .contains(SECRET);
    }

    @Test
    @DisplayName("被认证策略拒绝时不产生 VIEW 事实，但留下 DENIED_READ 审计痕迹")
    void deniedReadIsAuditedButNotCounted() {
        ContentFixtures.World world = new ContentFixtures.World();
        world.useMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        PublicId contentId = world.publishVerifiedAuthorPost(AUTHOR, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC);
        ViewerAccess unverified = viewerOf(world, ReaderCase.UNVERIFIED);

        AccessDecision decision = world.accessPolicy.canRead(unverified,
                world.contents.findById(contentId).orElseThrow().visibility());
        assertThat(decision.allowed()).isFalse();
        world.outlets.recordView(unverified, contentId, decision);
        assertThat(world.facts.tally(contentId, com.feige.v2.content.domain.ContentFactKind.VIEW)).isZero();
        assertThat(world.facts.tally(contentId, com.feige.v2.content.domain.ContentFactKind.DENIED_READ)).isZero();
        assertThat(world.facts.all).anySatisfy(fact -> {
            assertThat(fact.kind()).isEqualTo(com.feige.v2.content.domain.ContentFactKind.DENIED_READ);
            assertThat(fact.counted()).isFalse();
        });
    }

    // ------------------------------------------------------------------ 断言助手

    private static void assertDetail(ContentFixtures.World world, ViewerAccess viewer, PublicId contentId,
                                     boolean allowed) {
        ContentDetailView view = world.outlets.detail(viewer, contentId);
        assertThat(view.body().allowed()).as("详情出口").isEqualTo(allowed);
        assertThat(view.body().text()).isEqualTo(allowed ? SECRET_TEXT : AccessDecision.MASKED_EXCERPT);
        if (!allowed) {
            assertThat(view.body().text()).doesNotContain(SECRET);
            assertThat(view.body().denial()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
            assertThat(view.body().exposedAuthorId()).isNull();
            assertThat(view.comments()).isEmpty();
            assertThat(view.lostAndFound()).isNull();
        }
    }

    private static void assertList(ContentFixtures.World world, ViewerAccess viewer, boolean allowed) {
        CursorPage<ContentListItem> page = world.service.profileFeed(viewer, ContentFixtures.SCHOOL_A, AUTHOR,
                null, 20);
        assertThat(page.items()).as("列表出口").hasSize(allowed ? 1 : 0);
    }

    private static void assertComments(ContentFixtures.World world, ViewerAccess viewer, PublicId contentId,
                                       boolean allowed) {
        List<ContentDetailView.CommentView> comments = world.outlets.commentThread(viewer, contentId, null);
        assertThat(comments).as("评论/楼中楼出口").hasSize(allowed ? 1 : 0);
        comments.forEach(comment -> {
            assertThat(comment.body().allowed()).isEqualTo(allowed);
            assertThat(comment.body().text())
                    .isEqualTo(allowed ? ContentFixtures.SECRET_COMMENT : AccessDecision.MASKED_EXCERPT);
        });
    }

    private static void assertProjection(String outlet, OutletProjection projection, boolean allowed) {
        assertThat(projection.allowed()).as("%s 出口", outlet).isEqualTo(allowed);
        assertThat(projection.text()).as("%s 出口文本", outlet)
                .isEqualTo(allowed ? SECRET_TEXT : AccessDecision.MASKED_EXCERPT);
        if (!allowed) {
            assertThat(projection.text()).doesNotContain(SECRET);
            assertThat(projection.denial()).as("%s 出口错误码", outlet)
                    .isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
            assertThat(projection.exposedAuthorId()).isNull();
            assertThat(projection.authorHandle()).isNull();
        }
    }

    private static ViewerAccess viewerOf(ContentFixtures.World world, ReaderCase reader) {
        return switch (reader) {
            case ANONYMOUS -> ViewerAccess.anonymous(ContentFixtures.SCHOOL_A, 1L);
            case UNVERIFIED -> ContentFixtures.viewer(SAME_SCHOOL_READER, ActorRole.STUDENT,
                    ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null);
            case PENDING -> ContentFixtures.viewer(SAME_SCHOOL_READER, ActorRole.STUDENT,
                    ContentFixtures.SCHOOL_A, VerificationStatus.PENDING, null);
            case REJECTED -> ContentFixtures.viewer(SAME_SCHOOL_READER, ActorRole.STUDENT,
                    ContentFixtures.SCHOOL_A, VerificationStatus.REJECTED, null);
            case EXPIRED -> ContentFixtures.viewer(SAME_SCHOOL_READER, ActorRole.STUDENT,
                    ContentFixtures.SCHOOL_A, VerificationStatus.EXPIRED, null);
            case REVOKED -> ContentFixtures.viewer(SAME_SCHOOL_READER, ActorRole.STUDENT,
                    ContentFixtures.SCHOOL_A, VerificationStatus.REVOKED, null);
            case VERIFIED_SAME_SCHOOL -> ContentFixtures.viewer(SAME_SCHOOL_READER, ActorRole.STUDENT,
                    ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
            case VERIFIED_OTHER_SCHOOL -> ContentFixtures.viewer(OTHER_SCHOOL_READER, ActorRole.STUDENT,
                    ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_B);
            case AUTHOR_SELF -> ContentFixtures.viewer(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                    VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
            case PLATFORM_ADMIN_REVIEW -> ContentFixtures.viewer(PLATFORM_ADMIN, ActorRole.PLATFORM_ADMIN,
                    ContentFixtures.SCHOOL_A, VerificationStatus.UNVERIFIED, null);
        };
    }

    private static PublicId id(String tail) {
        return PublicId.parse("01991306-7c39-7000-8000-0000000000" + tail);
    }
}
