package com.feige.v2.platform.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.port.AdminPushTargetGateway;
import com.feige.v2.platform.port.AdminPushTaskRepository;
import com.feige.v2.platform.port.NotificationFactGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway.UserNotificationSettings;
import com.feige.v2.platform.port.V2PlatformTestFakes;

/**
 * 运营推送 worker 的逐收件人三态裁决：站内信事实落库=delivered；用户关公告开关或当日达上限=skipped；
 * notifyRecipient 抛异常=failed（绝不假装送达）。加上 CAS 占单/租约回收两条状态机判据。
 */
@DisplayName("运营推送 worker：如实三态统计 + 租约状态机")
class AdminPushTaskWorkerTest {

    private static final Instant T0 = Instant.parse("2026-10-28T01:00:00Z");
    private static final long SCHOOL_A = 101L;

    private FakePushTasks tasks;
    private FakeTargets targets;
    private NotificationApplicationService notifications;
    private V2PlatformTestFakes.FakePreferences preferences;
    private V2PlatformTestFakes.FakeNotificationFacts facts;
    private MutableTime time;
    private AdminPushTaskWorker worker;

    @BeforeEach
    void setUp() {
        tasks = new FakePushTasks();
        targets = new FakeTargets();
        notifications = mock(NotificationApplicationService.class);
        preferences = new V2PlatformTestFakes.FakePreferences();
        facts = new V2PlatformTestFakes.FakeNotificationFacts();
        time = new MutableTime(T0);
        worker = new AdminPushTaskWorker(tasks, targets, notifications, preferences, facts,
                time, 10, Duration.ofMinutes(30));
    }

    private AdminPushTask pendingTask() {
        AdminPushTask task = new AdminPushTask(PublicId.random(), Long.valueOf(SCHOOL_A), PublicId.random(),
                "双十一活动通知", "全场满减", AdminPushTask.TYPE_ALL, "{}",
                AdminPushTask.STATE_PENDING, null, 0L, 0L, 0L, 0L, null, null, null, null, null, T0);
        tasks.insert(task);
        return task;
    }

    private static AdminPushTargetGateway.Recipient recipient(long seed) {
        return new AdminPushTargetGateway.Recipient(PublicId.random(), SCHOOL_A);
    }

    @Test
    @DisplayName("正常分发：站内信事实落库计 delivered，任务 DONE")
    void deliversToOptedInUsers() {
        AdminPushTask task = pendingTask();
        AdminPushTargetGateway.Recipient alice = recipient(1);
        AdminPushTargetGateway.Recipient bob = recipient(2);
        targets.rows.add(alice);
        targets.rows.add(bob);
        when(notifications.notifyRecipient(any())).thenReturn(
                NotificationApplicationService.NotificationOutcome.inAppOnly(PublicId.random(),
                        alice.accountId(), false));

        AdminPushTaskWorker.BatchSummary summary = worker.runDueBatch("w1", 5);

        assertThat(summary.claimed()).isEqualTo(1);
        assertThat(summary.succeeded()).isEqualTo(1);
        AdminPushTask done = tasks.rows.get(task.id());
        assertThat(done.state()).isEqualTo(AdminPushTask.STATE_DONE);
        assertThat(done.deliveredCount()).isEqualTo(2L);
        assertThat(done.skippedCount()).isZero();
        assertThat(done.failedCount()).isZero();
    }

    @Test
    @DisplayName("用户关了系统公告总开关 → 该收件人计 skipped，不调通知编排")
    void skippedWhenAnnouncementOptedOut() {
        AdminPushTask task = pendingTask();
        AdminPushTargetGateway.Recipient alice = recipient(1);
        targets.rows.add(alice);
        preferences.upsertUserSettings(alice.accountId(),
                new UserNotificationSettings(true, true, true, true, false, null, null));

        AdminPushTaskWorker.BatchSummary summary = worker.runDueBatch("w1", 5);

        assertThat(summary.succeeded()).isEqualTo(1);
        AdminPushTask done = tasks.rows.get(task.id());
        assertThat(done.skippedCount()).isEqualTo(1L);
        assertThat(done.deliveredCount()).isZero();
    }

    @Test
    @DisplayName("当日已达 3 条运营推送上限 → 该收件人计 skipped（防滥用限流）")
    void skippedWhenDailyCapReached() {
        AdminPushTask task = pendingTask();
        AdminPushTargetGateway.Recipient alice = recipient(1);
        targets.rows.add(alice);
        // 当日已有 3 条 admin-push 事实
        for (int i = 0; i < AdminPushTask.DAILY_CAP_PER_USER; i += 1) {
            PublicId taskRef = PublicId.random();
            facts.appendIfAbsent(new com.feige.v2.platform.notification.NotificationFact(
                    PublicId.random(), SCHOOL_A, alice.accountId(),
                    "system:ADMIN_PUSH:PUSH_TASK:" + taskRef.value(),
                    "SYSTEM_ANNOUNCEMENT", "t", "b", null, false,
                    "PUSH_TASK", taskRef,
                    com.feige.v2.platform.notification.NotificationFact.ADMIN_PUSH_EVENT_PREFIX + taskRef.value(),
                    null, T0));
        }

        worker.runDueBatch("w1", 5);

        AdminPushTask done = tasks.rows.get(task.id());
        assertThat(done.skippedCount()).isEqualTo(1L);
        assertThat(done.deliveredCount()).isZero();
    }

    @Test
    @DisplayName("notifyRecipient 抛异常 → 该收件人计 failed，任务整体仍完成（不假装送达）")
    void failedWhenNotificationThrows() {
        AdminPushTask task = pendingTask();
        AdminPushTargetGateway.Recipient alice = recipient(1);
        targets.rows.add(alice);
        when(notifications.notifyRecipient(any())).thenThrow(new RuntimeException("db down"));

        AdminPushTaskWorker.BatchSummary summary = worker.runDueBatch("w1", 5);

        assertThat(summary.succeeded()).isEqualTo(1);
        AdminPushTask done = tasks.rows.get(task.id());
        assertThat(done.failedCount()).isEqualTo(1L);
        assertThat(done.state()).isEqualTo(AdminPushTask.STATE_DONE);
    }

    @Test
    @DisplayName("崩溃恢复：RUNNING 超租约 → 收回 PENDING，重跑后 DONE")
    void reclaimsStaleRunningAndReruns() {
        AdminPushTask task = pendingTask();
        targets.rows.add(recipient(1));
        when(notifications.notifyRecipient(any())).thenReturn(
                NotificationApplicationService.NotificationOutcome.inAppOnly(PublicId.random(),
                        targets.rows.get(0).accountId(), false));
        tasks.claimForRun(task.id(), "old-lease", T0);

        assertThat(worker.reclaimStale()).isZero();
        time.advance(Duration.ofMinutes(31));
        assertThat(worker.reclaimStale()).isEqualTo(1);
        assertThat(tasks.rows.get(task.id()).state()).isEqualTo(AdminPushTask.STATE_PENDING);

        worker.runDueBatch("w2", 5);
        assertThat(tasks.rows.get(task.id()).state()).isEqualTo(AdminPushTask.STATE_DONE);
        assertThat(tasks.rows.get(task.id()).deliveredCount()).isEqualTo(1L);
    }

    // ------------------------------------------------------------------ 假件

    /** 内存仓储：claimForRun / finish 都按租约 CAS。 */
    static final class FakePushTasks implements AdminPushTaskRepository {

        final Map<PublicId, AdminPushTask> rows = new LinkedHashMap<>();

        @Override
        public boolean insert(AdminPushTask task) {
            return rows.putIfAbsent(task.id(), task) == null;
        }

        @Override
        public Optional<AdminPushTask> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public List<AdminPushTask> listRecent(Long tenantId, int limit) {
            return List.copyOf(rows.values());
        }

        @Override
        public List<AdminPushTask> listByState(String state, int limit) {
            return rows.values().stream().filter(row -> row.state().equals(state)).limit(limit).toList();
        }

        @Override
        public synchronized boolean claimForRun(PublicId id, String leaseToken, Instant now) {
            AdminPushTask row = rows.get(id);
            if (row == null || !AdminPushTask.STATE_PENDING.equals(row.state())) {
                return false;
            }
            rows.put(id, new AdminPushTask(row.id(), row.tenantId(), row.requestedBy(), row.title(), row.body(),
                    row.targetType(), row.targetScopeJson(), AdminPushTask.STATE_RUNNING, row.cursorAccount(),
                    row.totalTargets(), row.deliveredCount(), row.skippedCount(), row.failedCount(),
                    leaseToken, now, null, now, null, row.createdAt()));
            return true;
        }

        @Override
        public synchronized boolean addOutcomeCounts(PublicId id, String leaseToken,
                                                    long deliveredDelta, long skippedDelta, long failedDelta,
                                                    PublicId newCursor, Instant now) {
            AdminPushTask row = rows.get(id);
            if (row == null || !leaseToken.equals(row.leaseToken())) {
                return false;
            }
            rows.put(id, new AdminPushTask(row.id(), row.tenantId(), row.requestedBy(), row.title(), row.body(),
                    row.targetType(), row.targetScopeJson(), row.state(), newCursor,
                    row.totalTargets(), row.deliveredCount() + deliveredDelta,
                    row.skippedCount() + skippedDelta, row.failedCount() + failedDelta,
                    leaseToken, row.runningAt(), null, row.startedAt(), row.finishedAt(), row.createdAt()));
            return true;
        }

        @Override
        public synchronized boolean finish(PublicId id, String leaseToken, String state,
                                           String failureReason, Instant now) {
            AdminPushTask row = rows.get(id);
            if (row == null || !leaseToken.equals(row.leaseToken())) {
                return false;
            }
            rows.put(id, new AdminPushTask(row.id(), row.tenantId(), row.requestedBy(), row.title(), row.body(),
                    row.targetType(), row.targetScopeJson(), state, row.cursorAccount(),
                    row.totalTargets(), row.deliveredCount(), row.skippedCount(), row.failedCount(),
                    null, null, failureReason, row.startedAt(), now, row.createdAt()));
            return true;
        }

        @Override
        public synchronized boolean requeue(PublicId id, String currentLeaseToken, Instant now) {
            AdminPushTask row = rows.get(id);
            if (row == null || !currentLeaseToken.equals(row.leaseToken())) {
                return false;
            }
            rows.put(id, new AdminPushTask(row.id(), row.tenantId(), row.requestedBy(), row.title(), row.body(),
                    row.targetType(), row.targetScopeJson(), AdminPushTask.STATE_PENDING, row.cursorAccount(),
                    row.totalTargets(), row.deliveredCount(), row.skippedCount(), row.failedCount(),
                    null, null, null, row.startedAt(), row.finishedAt(), row.createdAt()));
            return true;
        }
    }

    /** 固定名单的目标枚举：忽略 filter/cursor，按注入顺序分批。 */
    static final class FakeTargets implements AdminPushTargetGateway {

        final List<Recipient> rows = new ArrayList<>();
        private int offset;

        @Override
        public List<Recipient> listBatch(Filter filter, PublicId cursorAccount, int limit) {
            int end = Math.min(rows.size(), offset + limit);
            if (offset >= end) {
                return List.of();
            }
            List<Recipient> batch = List.copyOf(rows.subList(offset, end));
            offset = end;
            return batch;
        }

        @Override
        public long estimate(Filter filter) {
            return rows.size();
        }
    }

    /** 可拨动的时钟。 */
    static final class MutableTime implements TimeProvider {

        private Instant now;

        MutableTime(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant now() {
            return now;
        }
    }
}
