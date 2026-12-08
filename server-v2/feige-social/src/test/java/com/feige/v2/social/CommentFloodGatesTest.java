package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.port.SensitiveWordScanPort;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 评论防注水三闸（2026-10-24）：
 * <ol>
 *   <li>冷却间隔——同一作者两次发表间隔小于阈值 429（RATE_LIMITED）；<b>幂等重放不撞闸</b>；</li>
 *   <li>每日上限——按 UTC 日计数（含已删行）达上限 429；</li>
 *   <li>评论机审——本地敏感词命中 COMMENT_REJECTED，不落库；开关关闭时同词照常发表。</li>
 * </ol>
 * 台架时钟固定（TimeProvider.fixed），间隔闸用"上次发言时刻在未来"的方式驱动而不是等真实时间。
 */
@DisplayName("评论防注水：冷却 / 每日上限 / 机审")
class CommentFloodGatesTest {

    private static final PublicId CONTENT = SocialFixtures.id("c1");
    private static final String SECRET_COMMENT = SocialFixtures.SECRET_COMMENT;

    private final SocialFixtures.World world = new SocialFixtures.World();

    /** 可变供给器：每个用例自带设置（公共台架的 settings 是 final 且默认关闸）。 */
    private final AtomicReference<SocialOperationSettings> settingsRef = new AtomicReference<>(
            new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90), 50, 5,
                    10, 200, 1));

    private final AtomicReference<SensitiveWordScanPort> scanPortRef =
            new AtomicReference<SensitiveWordScanPort>(null);

    private CommentApplicationService service() {
        NotificationApplicationService notifications = new NotificationApplicationService(
                world.notifications, world.contentAccess, world.contentSummaries, world.realtime, world.events,
                (tenantId, recipientId, action) -> false, settingsRef::get, world.time);
        CommentApplicationService service = new CommentApplicationService(world.comments, world.contentAccess,
                world.actors, world.idempotency, notifications,
                (tenantId, actorId, mediaIds) -> { }, settingsRef::get, world.time, UnitOfWork.passthrough(),
                new UserBlockApplicationService(world.userBlocks, world.actors, world.time));
        service.setSensitiveWordScanPort(scanPortRef.get());
        return service;
    }

    /** 预置一条"上次发言就在现在"的评论：让冷却闸在固定时钟下可判定。 */
    private void seedLastCommentNow() {
        SocialCommandContext ctx = world.verifiedCommenter("seedflood001");
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 0, 0));
        service().post(ctx, CONTENT, SECRET_COMMENT, false);
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 10, 200, 1));
    }

    @Test
    @DisplayName("冷却间隔：同一作者间隔不足 429；间隔闸不拦幂等重放")
    void cooldownBlocksSecondPostButNotReplay() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        SocialCommandContext ctx = world.verifiedCommenter("floodcool001");
        seedLastCommentNow();

        // 间隔 10s，上次发言就是"现在"（固定时钟）：第二次发表撞 RATE_LIMITED
        assertThatThrownBy(() -> service().post(world.verifiedCommenter("floodcool002"), CONTENT,
                        SECRET_COMMENT, false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RATE_LIMITED);
        assertThat(world.comments.rowsSize()).as("被拒的评论不落库").isEqualTo(1);

        // 幂等重放（同键同作者）必须无条件放行：重放在闸之前。
        // scope 键含幂等键值（SocialCommandContext.scopedKey），所以重放必须用与种子发言同一个键。
        CommentApplicationService.CommentView replay = service().post(
                world.verifiedCommenter("seedflood001"), CONTENT, SECRET_COMMENT, false);
        assertThat(replay).isNotNull();
        assertThat(world.comments.rowsSize()).as("重放不产生第二行").isEqualTo(1);
    }

    @Test
    @DisplayName("冷却间隔关闭（0）：同一作者连发不受限")
    void cooldownOffAllowsBurst() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 0, 0));
        for (int index = 0; index < 3; index++) {
            service().post(world.verifiedCommenter("floodburst00" + index), CONTENT, SECRET_COMMENT, false);
        }
        assertThat(world.comments.rowsSize()).isEqualTo(3);
    }

    @Test
    @DisplayName("每日上限：含已删行计数，达上限 429（删评不能洗掉产出）")
    void dailyLimitCountsDeletedRows() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        // 上限 2：先发 2 条（第 2 条后删除），第 3 条必须被拒。
        // 每条评论用不同幂等键（同键是重放，不产生第二行）。
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 2, 0));
        CommentApplicationService svc = service();
        PublicId first = svc.post(world.verifiedCommenter("flooddaily001"), CONTENT, SECRET_COMMENT, false)
                .commentId();
        CommentApplicationService.CommentView second = svc.post(world.verifiedCommenter("flooddaily002"),
                CONTENT, SECRET_COMMENT, false);
        svc.delete(world.verifiedCommenter("flooddaily002"), second.commentId());
        assertThat(world.comments.findById(second.commentId())).isPresent();

        assertThatThrownBy(() -> svc.post(world.verifiedCommenter("flooddaily003"), CONTENT,
                        SECRET_COMMENT, false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RATE_LIMITED);
        assertThat(world.comments.findById(first)).isPresent();
    }

    @Test
    @DisplayName("评论机审：敏感词命中 COMMENT_REJECTED 不落库；开关关闭同词照常发表")
    void machineReviewRejectsSensitiveWord() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        scanPortRef.set((tenantId, text) -> text.contains("违禁词")
                ? Optional.of("违禁词")
                : Optional.empty());

        // 开（默认）：命中即拒，不落库
        assertThatThrownBy(() -> service().post(world.verifiedCommenter("floodmach001"), CONTENT,
                        "这句话有违禁词", false))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.COMMENT_REJECTED);
        assertThat(world.comments.rowsSize()).as("被机审拒绝的评论不落库").isEqualTo(0);

        // 未命中的正文照常发表
        service().post(world.verifiedCommenter("floodmach002"), CONTENT, SECRET_COMMENT, false);
        assertThat(world.comments.rowsSize()).isEqualTo(1);

        // 关（0）：同词照常发表（治理走举报/人工）
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 0, 0));
        service().post(world.verifiedCommenter("floodmach003"), CONTENT, "这句话有违禁词", false);
        assertThat(world.comments.rowsSize()).isEqualTo(2);
    }

    @Test
    @DisplayName("机审端口缺席：跳过扫描（fail-safe 方向是少过滤，绝不因词表缺失而不能评论）")
    void missingScanPortSkipsReview() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        scanPortRef.set(null);
        service().post(world.verifiedCommenter("floodnop001"), CONTENT, "任何文本", false);
        assertThat(world.comments.rowsSize()).isEqualTo(1);
    }

    @Test
    @DisplayName("治理视角：adminThread 不过滤状态、正文给原文（含已删楼层的原始文本）")
    void adminThreadReturnsAllStatuses() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 0, 0));
        CommentApplicationService svc = service();
        // 两条不同键的评论（同键是重放），第二条删除后治理视角应同时给出 VISIBLE 与 DELETED 行
        CommentApplicationService.CommentView visible = svc.post(world.verifiedCommenter("floodadmin001"),
                CONTENT, SECRET_COMMENT, false);
        CommentApplicationService.CommentView deleted = svc.post(world.verifiedCommenter("floodadmin002"),
                CONTENT, SECRET_COMMENT, false);
        svc.delete(world.verifiedCommenter("floodadmin002"), deleted.commentId());

        var page = svc.adminThread(SocialFixtures.SCHOOL_A, CONTENT, null, 20);
        assertThat(page.items()).hasSize(2);
        var deletedRow = page.items().stream()
                .filter(row -> row.commentId().equals(deleted.commentId())).findFirst().orElseThrow();
        assertThat(deletedRow.status()).isEqualTo("DELETED");
        assertThat(deletedRow.body()).as("治理视角给原文，不是读者占位文案")
                .isEqualTo(SECRET_COMMENT);
        assertThat(visible.commentId()).isNotEqualTo(deleted.commentId());
    }

    @Test
    @DisplayName("治理视角：作者给真实 ID，匿名评论带 anonymous 标志")
    void adminThreadExposesRealAuthor() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 0, 0));
        world.comments.insert(com.feige.v2.social.domain.Comment.post(
                com.feige.v2.kernel.id.PublicId.random(), CONTENT, SocialFixtures.SCHOOL_A,
                SocialFixtures.VERIFIED_COMMENTER, true, com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, SECRET_COMMENT, world.time.now()));

        var page = service().adminThread(SocialFixtures.SCHOOL_A, CONTENT, null, 20);
        assertThat(page.items()).hasSize(1);
        var row = page.items().get(0);
        assertThat(row.anonymous()).isTrue();
        assertThat(row.authorId()).isEqualTo(SocialFixtures.VERIFIED_COMMENTER);
    }

    @Test
    @DisplayName("时间口径：每日计数按 UTC 日起点（Instant 截断到 DAYS）")
    void dailyWindowUsesUtcDayStart() {
        world.openContent(CONTENT, SocialFixtures.CONTENT_OWNER);
        Instant now = world.time.now();
        settingsRef.set(new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 200, 0));
        service().post(world.verifiedCommenter("floodutc001"), CONTENT, SECRET_COMMENT, false);
        long count = world.comments.countAuthoredSince(SocialFixtures.SCHOOL_A,
                SocialFixtures.VERIFIED_COMMENTER, now.truncatedTo(java.time.temporal.ChronoUnit.DAYS));
        assertThat(count).isEqualTo(1);
    }
}
