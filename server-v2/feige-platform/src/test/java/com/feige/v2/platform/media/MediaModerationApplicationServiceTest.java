package com.feige.v2.platform.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.moderation.ModerationApplicationService;
import com.feige.v2.platform.moderation.ModerationItem;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 媒体审核台的接线断言：待审队列只列 MEDIA、决策把"结案审核条目"与"回写媒体审核态"两件事连起来，
 * 且<b>鉴权先于副作用</b>——鉴权失败的路径绝不允许已经把媒体改成 APPROVED。
 */
@DisplayName("媒体审核台：队列只列 MEDIA，决策串起条目结案与审核态回写")
class MediaModerationApplicationServiceTest {

    private static final Instant T0 = Instant.parse("2026-10-13T02:00:00Z");
    private static final long TENANT = V2PlatformTestFakes.SCHOOL_A;

    private final PublicId reviewer = V2PlatformTestFakes.id();
    private final ActiveTenant schoolAdmin = new ActiveTenant(reviewer, TENANT, TENANT,
            ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    private final ActiveTenant plainModerator = new ActiveTenant(reviewer, TENANT, TENANT,
            ActorRole.MODERATOR, 1L, Set.of());
    private final ActiveTenant student = new ActiveTenant(reviewer, TENANT, TENANT,
            ActorRole.STUDENT, 1L, Set.of());

    private V2PlatformTestFakes.FakeModerationQueue queue;
    private V2PlatformTestFakes.FakeAudit audit;
    private MediaApplicationService media;
    private MediaModerationApplicationService service;

    @BeforeEach
    void setUp() {
        queue = new V2PlatformTestFakes.FakeModerationQueue();
        audit = new V2PlatformTestFakes.FakeAudit();
        var moderation = new ModerationApplicationService(queue, new V2PlatformTestFakes.FakeReports(),
                new V2PlatformTestFakes.RecordingEvents(), audit, TimeProvider.mutable(T0));
        media = mock(MediaApplicationService.class);
        service = new MediaModerationApplicationService(moderation, media);
    }

    private ModerationItem enqueue(PublicId mediaId, ModerationItem.Machine machine) {
        ModerationItem item = ModerationItem.queued(V2PlatformTestFakes.id(), TENANT,
                MediaApplicationService.TARGET_TYPE_MEDIA, mediaId, "media.image", machine, T0);
        queue.insert(item);
        return item;
    }

    private MediaObject mediaRow(PublicId mediaId, String state, boolean quarantine) {
        return new MediaObject(mediaId, TENANT, V2PlatformTestFakes.id(), "k/" + mediaId.value(),
                "image/jpeg", 128L, "sha", "image/jpeg", state, quarantine, null, T0, null, false, 2L);
    }

    @Test
    @DisplayName("待审队列只列 MEDIA：内容待办不得挤占媒体审核台的页")
    void pendingQueueOnlyListsMedia() {
        PublicId mediaId = V2PlatformTestFakes.id();
        enqueue(mediaId, ModerationItem.Machine.REVIEW);
        queue.insert(ModerationItem.queued(V2PlatformTestFakes.id(), TENANT, "CONTENT",
                V2PlatformTestFakes.id(), "spam.v1", ModerationItem.Machine.REVIEW, T0));

        CursorPage<ModerationItem> page = service.pendingQueue(schoolAdmin, ModerationItem.Machine.REVIEW, null, 20);

        assertThat(page.items()).extracting(ModerationItem::targetId).containsExactly(mediaId);
        assertThat(page.items()).allMatch(item -> "MEDIA".equals(item.targetType()));
    }

    @Test
    @DisplayName("通过：条目结案（APPROVE）且媒体回写 APPROVED，两件事都发生")
    void approveClosesItemAndWritesMedia() {
        PublicId mediaId = V2PlatformTestFakes.id();
        ModerationItem item = enqueue(mediaId, ModerationItem.Machine.REVIEW);
        MediaObject approved = mediaRow(mediaId, MediaObject.APPROVED, false);
        when(media.applyModerationResult(eq(mediaId), eq(true))).thenReturn(approved);

        MediaModerationApplicationService.Decided result = service.decide(schoolAdmin, mediaId, true, "确认是校园实拍图", ActorRole.SCHOOL_ADMIN, 7L);

        assertThat(result.media()).isSameAs(approved);
        // 回执要向管理员交代"结掉了哪一条"：条目 ID 必须随结果一起出来，
        // 否则交付层只能编一个（审计行 ID 拿不到，条目 ID 是唯一的追溯凭据）。
        assertThat(result.item().id()).isEqualTo(item.id());
        verify(media).applyModerationResult(mediaId, true);
        ModerationItem closed = queue.rows.get(item.id());
        assertThat(closed.closed()).as("审核条目必须结案").isTrue();
        assertThat(closed.decision()).isEqualTo(ModerationItem.Human.APPROVE);
        assertThat(closed.reviewerId()).isEqualTo(reviewer);
        assertThat(audit.entries).as("人工审核必须留痕（审核人可追溯）").hasSize(1);
        assertThat(audit.entries.get(0).action()).isEqualTo("MODERATION_APPROVE");
    }

    @Test
    @DisplayName("驳回：媒体回写 REJECTED（置隔离），条目结案 REJECT")
    void rejectWritesRejectedAndQuarantines() {
        PublicId mediaId = V2PlatformTestFakes.id();
        ModerationItem item = enqueue(mediaId, ModerationItem.Machine.REVIEW);
        MediaObject rejected = mediaRow(mediaId, MediaObject.REJECTED, true);
        when(media.applyModerationResult(eq(mediaId), eq(false))).thenReturn(rejected);

        MediaModerationApplicationService.Decided result = service.decide(schoolAdmin, mediaId, false, "含他人隐私信息", ActorRole.SCHOOL_ADMIN, 7L);

        assertThat(result.media().quarantine()).isTrue();
        assertThat(result.item().id()).isEqualTo(item.id());
        verify(media).applyModerationResult(mediaId, false);
        assertThat(queue.rows.get(item.id()).decision()).isEqualTo(ModerationItem.Human.REJECT);
        assertThat(audit.entries.get(0).action()).isEqualTo("MODERATION_REJECT");
    }

    @Test
    @DisplayName("队列里没有 OPEN 条目：RESOURCE_NOT_FOUND，且绝不静默放行媒体")
    void missingQueueItemIsNotFound() {
        PublicId mediaId = V2PlatformTestFakes.id();

        assertThatThrownBy(() -> service.decide(schoolAdmin, mediaId, true, "看着没问题", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        verify(media, never()).applyModerationResult(any(), anyBoolean());
    }

    @Test
    @DisplayName("鉴权先于副作用：非行政角色决策失败时媒体绝不能已被改动")
    void authorizationPrecedesSideEffect() {
        PublicId mediaId = V2PlatformTestFakes.id();
        enqueue(mediaId, ModerationItem.Machine.REVIEW);

        assertThatThrownBy(() -> service.decide(student, mediaId, true, "我是学生但想放行", ActorRole.STUDENT, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        verify(media, never()).applyModerationResult(any(), anyBoolean());
        assertThat(queue.rows.values()).allMatch(ModerationItem::open);
    }

    @Test
    @DisplayName("机审 BLOCK 只有校级/平台管理员可放行：版主放行被拒且媒体未被改动")
    void blockOverrideNeedsSchoolAdmin() {
        PublicId mediaId = V2PlatformTestFakes.id();
        enqueue(mediaId, ModerationItem.Machine.BLOCK);

        assertThatThrownBy(() -> service.decide(plainModerator, mediaId, true, "我觉得没事", ActorRole.MODERATOR, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        assertThat(queue.rows.values()).allMatch(ModerationItem::open);
        verify(media, never()).applyModerationResult(any(), anyBoolean());
    }

    @Test
    @DisplayName("理由校验沿用队列口径：太短即 VALIDATION_FAILED，媒体未被改动")
    void blankReasonIsRejected() {
        PublicId mediaId = V2PlatformTestFakes.id();
        enqueue(mediaId, ModerationItem.Machine.REVIEW);

        assertThatThrownBy(() -> service.decide(schoolAdmin, mediaId, true, "ok", ActorRole.SCHOOL_ADMIN, 7L))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        verify(media, never()).applyModerationResult(any(), anyBoolean());
    }
}
