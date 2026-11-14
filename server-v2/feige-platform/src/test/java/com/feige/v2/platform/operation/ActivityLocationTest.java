package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * V155 验收：活动地点从"契约有、表没有"变成真实可存字段。
 *
 * <p>这条用例的价值不在"能写进去"，而在钉住四个边界：
 * <ol>
 *   <li>{@code location} 真落库、真回显（不是被服务层静默吞掉）；</li>
 *   <li>空白地点归一为 {@code null}（空串会在客户端渲染成空标签，而不是「—」）；</li>
 *   <li>超过 200 字是请求错误 400，不是 INSERT 时的 500；</li>
 *   <li>封面自 V161 起是真实列：非空值必须通过媒体门禁后落库并回显，不再假装不支持。</li>
 * </ol>
 */
@DisplayName("活动地点/封面：V155/V161 真实列与边界")
class ActivityLocationTest {

    private static final Instant T0 = Instant.parse("2026-11-07T00:00:00Z");
    private static final long SCHOOL = V2PlatformTestFakes.SCHOOL_A;

    private FakeActivities activities;
    private MediaApplicationService media;
    private ActivityApplicationService service;
    private ActiveTenant admin;

    @BeforeEach
    void setUp() {
        activities = new FakeActivities();
        media = mock(MediaApplicationService.class);
        service = new ActivityApplicationService(activities, new V2PlatformTestFakes.FakeAudit(),
                TimeProvider.fixed(T0), media);
        admin = new ActiveTenant(V2PlatformTestFakes.id(), SCHOOL, SCHOOL, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
    }

    @Test
    @DisplayName("地点落库并回显；前后空白被裁掉")
    void locationIsStoredAndReturned() {
        Activity created = service.create(admin, command("  大学生活动中心 301  ", null));

        assertThat(created.location()).isEqualTo("大学生活动中心 301");
        assertThat(activities.rows.get(created.id()).location()).isEqualTo("大学生活动中心 301");
    }

    @Test
    @DisplayName("空白地点归一为 null，而不是空字符串")
    void blankLocationBecomesNull() {
        Activity created = service.create(admin, command("   ", null));

        assertThat(created.location()).isNull();
        assertThat(activities.rows.get(created.id()).location()).isNull();
    }

    @Test
    @DisplayName("地点超过 200 字是 400 VALIDATION_FAILED，且不落库")
    void tooLongLocationIsValidationFailed() {
        String tooLong = "地".repeat(Activity.MAX_LOCATION_CHARS + 1);

        assertThatThrownBy(() -> service.create(admin, command(tooLong, null)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED))
                .hasMessageContaining("活动地点超长");
        assertThat(activities.rows).isEmpty();
    }

    @Test
    @DisplayName("V161 封面：非空 coverMediaId 通过媒体门禁后真落库并回显")
    void coverMediaIdIsStoredAndReturned() {
        PublicId cover = PublicId.random();

        Activity created = service.create(admin, command(null, cover));

        assertThat(created.coverMediaId()).isEqualTo(cover);
        assertThat(activities.rows.get(created.id()).coverMediaId()).isEqualTo(cover);
        verify(media).requireAdminApprovedMedia(admin, cover);
    }

    @Test
    @DisplayName("V161 封面：编辑时换图/清空都真落库（null 即清空，不是缺席=不改）")
    void updateCopyReplacesAndClearsCover() {
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        Activity created = service.create(admin, command(null, first));

        service.updateCopy(admin, created.id(),
                new ActivityApplicationService.UpdateActivityCopy("校园歌手大赛", "介绍", "地点", second));
        assertThat(activities.rows.get(created.id()).coverMediaId()).isEqualTo(second);

        service.updateCopy(admin, created.id(),
                new ActivityApplicationService.UpdateActivityCopy("校园歌手大赛", "介绍", "地点", null));
        assertThat(activities.rows.get(created.id()).coverMediaId()).isNull();
    }

    @Test
    @DisplayName("V158 介绍：创建时真落库，客户端才有内容可渲染")
    void descriptionIsStoredOnCreate() {
        Activity created = service.create(admin, new ActivityApplicationService.CreateActivity(
                "校园歌手大赛", "  本周五晚 19:00 开始  ", "大礼堂", 50, 0L, "CNY",
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), null, null));

        assertThat(created.description()).isEqualTo("本周五晚 19:00 开始");
        assertThat(activities.rows.get(created.id()).description()).isEqualTo("本周五晚 19:00 开始");
    }

    @Test
    @DisplayName("V158 编辑：标题/介绍/地点三格落库，时间/容量/票价原样不动")
    void updateCopyOnlyTouchesTextFields() {
        Activity created = service.create(admin, command("旧地点", null));

        Activity updated = service.updateCopy(admin, created.id(),
                new ActivityApplicationService.UpdateActivityCopy("新标题", "新的活动介绍", "新地点", null));

        Activity stored = activities.rows.get(created.id());
        assertThat(stored.title()).isEqualTo("新标题");
        assertThat(stored.description()).isEqualTo("新的活动介绍");
        assertThat(stored.location()).isEqualTo("新地点");
        assertThat(stored.capacity()).isEqualTo(created.capacity());
        assertThat(stored.fee()).isEqualTo(created.fee());
        assertThat(stored.startsAt()).isEqualTo(created.startsAt());
        assertThat(stored.version()).isEqualTo(created.version() + 1);
        assertThat(updated.version()).isEqualTo(created.version() + 1);
    }

    @Test
    @DisplayName("V159 取消：开场前 OPEN → CANCELLED；重复取消幂等，不再推进版本")
    void cancelBeforeStartAndIdempotently() {
        Activity created = service.create(admin, command(null, null));

        Activity cancelled = service.cancel(admin, created.id());
        assertThat(cancelled.state()).isEqualTo(Activity.STATE_CANCELLED);
        assertThat(activities.rows.get(created.id()).state()).isEqualTo(Activity.STATE_CANCELLED);
        assertThat(activities.rows.get(created.id()).version()).isEqualTo(created.version() + 1);

        Activity replay = service.cancel(admin, created.id());
        assertThat(replay.state()).isEqualTo(Activity.STATE_CANCELLED);
        assertThat(activities.rows.get(created.id()).version()).as("重试不再推进版本").isEqualTo(created.version() + 1);
    }

    @Test
    @DisplayName("V159 取消：已开始的活动 409，不能单方面作废已履约场次")
    void cancelAfterStartIsConflict() {
        Activity started = new Activity(V2PlatformTestFakes.id(), SCHOOL, "已经开始的活动", null, null,
                Activity.KIND_SIGNUP, 10, 0, 0, com.feige.v2.kernel.money.Money.ofMinor(0, "CNY"),
                T0.minusSeconds(3600), T0.plusSeconds(3600), T0.minusSeconds(3600), Activity.STATE_OPEN, 1L,
                null, null);
        activities.rows.put(started.id(), started);

        assertThatThrownBy(() -> service.cancel(admin, started.id()))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("V158 编辑：空白地点/介绍归一为 null，清空后用户端不再渲染")
    void updateCopyBlankTextBecomesNull() {
        Activity created = service.create(admin, new ActivityApplicationService.CreateActivity(
                "校园歌手大赛", "旧介绍", "旧地点", 50, 0L, "CNY",
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), null, null));

        service.updateCopy(admin, created.id(),
                new ActivityApplicationService.UpdateActivityCopy("校园歌手大赛", "   ", "   ", null));

        Activity stored = activities.rows.get(created.id());
        assertThat(stored.description()).isNull();
        assertThat(stored.location()).isNull();
    }

    @Test
    @DisplayName("V162 结算后编辑：409，封账后文案与封面进入只读")
    void updateCopyAfterSettleIsConflict() {
        Activity created = service.create(admin, command("大学生活动中心 301", null));
        activities.rows.put(created.id(), activities.rows.get(created.id()).settled(T0.plusSeconds(100_000)));

        assertThatThrownBy(() -> service.updateCopy(admin, created.id(),
                new ActivityApplicationService.UpdateActivityCopy("改标题", "改介绍", "改地点", null)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("已结算")
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(activities.rows.get(created.id()).title()).isEqualTo("校园歌手大赛");
    }

    private static ActivityApplicationService.CreateActivity command(String location, PublicId cover) {
        return new ActivityApplicationService.CreateActivity("校园歌手大赛", "本周五晚", location, 50, 0L, "CNY",
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), null, cover);
    }

    private static final class FakeActivities implements ActivityRepository {

        private final Map<PublicId, Activity> rows = new HashMap<>();

        @Override
        public boolean insert(Activity activity) {
            rows.put(activity.id(), activity);
            return true;
        }

        @Override
        public Optional<Activity> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public boolean updateCopy(Activity activity, long expectedVersion) {
            Activity current = rows.get(activity.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(activity.id(), activity.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public boolean updateState(Activity activity, long expectedVersion) {
            Activity current = rows.get(activity.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(activity.id(), activity.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public CursorPage<Activity> listVisible(long tenantId, PublicId cursor, int limit) {
            return new CursorPage<>(java.util.List.of(), null, false);
        }

        @Override
        public long countSignedUp(PublicId activityId) {
            return 0L;
        }

        @Override
        public int closeExpired(Instant now, int limit) {
            return 0;
        }
    }
}
