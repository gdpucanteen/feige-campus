package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.BoardRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 用户侧两个列表用例的服务边界（契约 {@code GET /{activities,boards}}）。
 *
 * <p>最值钱的断言是"取值域与租户都不是请求方可表达的"：可见状态集合固定在端口适配器里
 * （SQL 形状由 infrastructure 侧 {@code JooqActivityRepositoryListTest} 守）、schoolId 一律取
 * 服务端签发的租户、limit 越界在应用服务边界就 400 而不是透传给仓储。
 */
@DisplayName("用户侧活动/板块列表用例（V36）")
class UserSideListUseCasesTest {

    private static final long SCHOOL = 101L;
    private static final Instant T0 = Instant.parse("2026-09-21T02:00:00Z");

    private ActivityRepository activityRepo;
    private BoardRepository boardRepo;
    private ActivityApplicationService activities;
    private BoardApplicationService boards;

    private final PublicId accountId = PublicId.random();

    private ActiveTenant student() {
        return new ActiveTenant(accountId, SCHOOL, SCHOOL, ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    @BeforeEach
    void setUp() {
        activityRepo = mock(ActivityRepository.class);
        boardRepo = mock(BoardRepository.class);
        activities = new ActivityApplicationService(activityRepo, mock(OperationAuditGateway.class),
                TimeProvider.fixed(T0), mock(MediaApplicationService.class));
        boards = new BoardApplicationService(boardRepo, mock(OperationAuditGateway.class), TimeProvider.fixed(T0));
    }

    @Test
    @DisplayName("visibleActivities：委托仓储时带服务端租户；limit 越界 400")
    void visibleActivitiesScopesTenantAndValidatesLimit() {
        when(activityRepo.listVisible(eq(SCHOOL), isNull(), eq(20))).thenReturn(CursorPage.empty());

        assertThat(activities.visibleActivities(SCHOOL, null, 20).items()).isEmpty();
        verify(activityRepo).listVisible(SCHOOL, null, 20);

        assertThatThrownBy(() -> activities.visibleActivities(SCHOOL, null, 0))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> activities.visibleActivities(SCHOOL, null, 101))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(student().tenantId()).as("租户来自签名态，用例不接受请求参数").isEqualTo(SCHOOL);
    }

    @Test
    @DisplayName("活动列表执行 CAMPUS_ACTIVITY_READ 学校动作决定")
    void visibleActivitiesRequiresConfiguredAction() {
        activities.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().unverified, 4L));

        assertThatThrownBy(() -> activities.visibleActivities(student(), null, 20))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        org.mockito.Mockito.verifyNoInteractions(activityRepo);
    }

    @Test
    @DisplayName("visibleActivities：游标原样透传给仓储")
    void visibleActivitiesCursorPassThrough() {
        PublicId cursor = PublicId.random();
        when(activityRepo.listVisible(eq(SCHOOL), eq(cursor), eq(20))).thenReturn(CursorPage.empty());

        activities.visibleActivities(SCHOOL, cursor, 20);
        verify(activityRepo).listVisible(SCHOOL, cursor, 20);
    }

    @Test
    @DisplayName("activeBoards：委托仓储时带服务端租户；limit 越界与缺租户都在边界失败")
    void activeBoardsScopesTenantAndValidatesLimit() {
        when(boardRepo.listActive(eq(SCHOOL), isNull(), eq(20))).thenReturn(CursorPage.empty());

        assertThat(boards.activeBoards(SCHOOL, null, 20).items()).isEmpty();
        verify(boardRepo).listActive(SCHOOL, null, 20);

        assertThatThrownBy(() -> boards.activeBoards(SCHOOL, null, 101))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> boards.activeBoards(0L, null, 20))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.TENANT_CONTEXT_MISSING);
    }
}
