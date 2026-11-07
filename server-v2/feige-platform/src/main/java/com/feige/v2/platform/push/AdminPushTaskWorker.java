package com.feige.v2.platform.push;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.AdminPushTargetGateway;
import com.feige.v2.platform.port.AdminPushTaskRepository;
import com.feige.v2.platform.port.NotificationFactGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;

/**
 * 运营推送异步分发 worker：把 {@code admin_push_task} 的 PENDING 行跑完。
 *
 * <p>每批领单一个任务 → 按 {@code target_type} 分批枚举收件人 → 逐人走
 * {@link NotificationApplicationService#notifyRecipient}（kind=SYSTEM_ANNOUNCEMENT）。
 * 站内信事实是必达出口：成功落库即 delivered。
 *
 * <p>跳过（skipped）的如实口径：
 * <ul>
 *   <li>用户关了系统公告总开关（announcement_enabled=0）——用户退订，不投；</li>
 *   <li>当日已达 {@link AdminPushTask#DAILY_CAP_PER_USER} 条运营推送——防滥用限流；</li>
 *   <li>幂等重复（重跑命中同一任务已落的事实）。</li>
 * </ul>
 * 订阅消息/服务号由既有渠道适配器按 {@code notification_channel_config} 三路开关与用户
 * 微信授权状态尽力而为：通道关闭或未绑定 = 适配器 fail-closed 降级，不计失败（那不是错误）。
 *
 * <p>租约与游标：多副本只有一个 CAS 赢家占单；每批投递后库侧累加三列计数并推进
 * cursor_account。租约被回收时（addOutcomeCounts 返回 false）本副本立即停手——
 * 新持有者从旧游标重跑，通知唯一键 (recipient_id, dedupe_key) 兜底二次幂等。
 */
public final class AdminPushTaskWorker {

    /** 运营推送使用的通知 kind（V111 渠道配置种子行已有 SYSTEM_ANNOUNCEMENT）。 */
    public static final String KIND = "SYSTEM_ANNOUNCEMENT";
    private static final ZoneId SERVER_ZONE = ZoneId.of("Asia/Shanghai");

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(AdminPushTaskWorker.class);

    private final AdminPushTaskRepository tasks;
    private final AdminPushTargetGateway targets;
    private final NotificationApplicationService notifications;
    private final NotificationPreferenceGateway preferences;
    private final NotificationFactGateway facts;
    private final TimeProvider time;
    private final int batchSize;
    private final Duration staleAfter;

    public AdminPushTaskWorker(AdminPushTaskRepository tasks,
                               AdminPushTargetGateway targets,
                               NotificationApplicationService notifications,
                               NotificationPreferenceGateway preferences,
                               NotificationFactGateway facts,
                               TimeProvider time,
                               int batchSize,
                               Duration staleAfter) {
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.targets = Objects.requireNonNull(targets, "targets");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.preferences = Objects.requireNonNull(preferences, "preferences");
        this.facts = Objects.requireNonNull(facts, "facts");
        this.time = Objects.requireNonNull(time, "time");
        if (batchSize < 1 || batchSize > 500) {
            throw new IllegalArgumentException("推送批次必须落在 1~500");
        }
        this.batchSize = batchSize;
        this.staleAfter = Objects.requireNonNull(staleAfter, "staleAfter");
    }

    /** 一次批次汇总（调度壳打日志用）。 */
    public record BatchSummary(int claimed, int succeeded, int failed, int requeued) {
        public static BatchSummary empty() {
            return new BatchSummary(0, 0, 0, 0);
        }
    }

    /** 领取并执行一批 PENDING 任务；坏任务落 FAILED 不拖垮其它任务。 */
    public BatchSummary runDueBatch(String workerId, int limit) {
        Objects.requireNonNull(workerId, "workerId");
        int claimed = 0;
        int succeeded = 0;
        int failed = 0;
        for (AdminPushTask queued : tasks.listByState(AdminPushTask.STATE_PENDING, limit)) {
            String leaseToken = workerId + ":" + java.util.UUID.randomUUID();
            if (!tasks.claimForRun(queued.id(), leaseToken, time.now())) {
                continue; // 被其它副本抢走：不算失败
            }
            claimed++;
            try {
                drain(queued.id(), queued, leaseToken);
                succeeded++;
            } catch (RuntimeException ex) {
                failed++;
                failQuietly(queued.id(), leaseToken, ex);
            }
        }
        return new BatchSummary(claimed, succeeded, failed, 0);
    }

    /** 崩溃恢复：RUNNING 超过 staleAfter 仍无终态的行收回 PENDING。 */
    public int reclaimStale() {
        Instant threshold = time.now().minus(staleAfter);
        int requeued = 0;
        for (AdminPushTask stale : tasks.listByState(AdminPushTask.STATE_RUNNING, Integer.MAX_VALUE)) {
            if (stale.runningAt() == null || stale.runningAt().isAfter(threshold)) {
                continue;
            }
            if (tasks.requeue(stale.id(), stale.leaseToken(), time.now())) {
                requeued++;
            }
        }
        return requeued;
    }

    // ---------------------------------------------------------------- 内部

    private void drain(PublicId taskId, AdminPushTask seed, String leaseToken) {
        AdminPushTargetGateway.Filter filter = new AdminPushTargetGateway.Filter(
                seed.targetType(), seed.tenantId(),
                java.util.Set.copyOf(schoolIdsOf(seed)), java.util.Set.copyOf(tiersOf(seed)));
        PublicId cursor = seed.cursorAccount();
        long delivered = 0;
        long skipped = 0;
        long failed = 0;
        while (true) {
            List<AdminPushTargetGateway.Recipient> batch = targets.listBatch(filter, cursor, batchSize);
            if (batch.isEmpty()) {
                break;
            }
            for (AdminPushTargetGateway.Recipient recipient : batch) {
                Outcome result = dispatchOne(taskId, seed, recipient);
                switch (result) {
                    case DELIVERED -> delivered++;
                    case SKIPPED -> skipped++;
                    case FAILED -> failed++;
                }
            }
            PublicId nextCursor = batch.get(batch.size() - 1).accountId();
            boolean recorded = tasks.addOutcomeCounts(taskId, leaseToken,
                    delivered, skipped, failed, nextCursor, time.now());
            if (!recorded) {
                // 租约已失效：本副本停手。计数已累计进本次批次内存值，但新持有者会从
                // 旧游标重跑——通知唯一键保证不会给同一用户发第二条站内信。
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("推送任务租约已失效: " + taskId.value());
            }
            delivered = 0;
            skipped = 0;
            failed = 0;
            cursor = nextCursor;
            if (batch.size() < batchSize) {
                break;
            }
        }
        if (!tasks.finish(taskId, leaseToken, AdminPushTask.STATE_DONE, null, time.now())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("推送任务终态提交冲突: " + taskId.value());
        }
    }

    /** 单个收件人的投递裁决：三态互斥。 */
    private Outcome dispatchOne(PublicId taskId, AdminPushTask task,
                                AdminPushTargetGateway.Recipient recipient) {
        // 1) 频率上限：单用户每日 N 条运营推送（跨任务累计，Asia/Shanghai 自然日）
        Instant todayStart = time.now().atZone(SERVER_ZONE).toLocalDate()
                .atStartOfDay(SERVER_ZONE).toInstant();
        int todaySent = facts.countAdminPushesSince(recipient.accountId(), todayStart);
        if (todaySent >= AdminPushTask.DAILY_CAP_PER_USER) {
            return Outcome.SKIPPED;
        }
        // 2) 用户退订：系统公告总开关关闭 = 跳过（尊重用户设置，不投）
        if (!preferences.userSettingsOf(recipient.accountId()).announcementEnabled()) {
            return Outcome.SKIPPED;
        }
        // 3) 走既有通知编排：站内信必达落事实；外部通道按开关/授权尽力而为
        NotificationApplicationService.NotificationCommand command =
                new NotificationApplicationService.NotificationCommand(
                        recipient.homeSchoolId(), recipient.accountId(), null,
                        "ADMIN_PUSH", KIND, "PUSH_TASK", taskId, null,
                        com.feige.v2.platform.notification.NotificationFact.ADMIN_PUSH_EVENT_PREFIX
                                + taskId.value(),
                        task.title(), task.body(), null, null, null,
                        EnumSet.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                                NotificationDelivery.Channel.WECHAT_OFFICIAL),
                        null, null);
        try {
            NotificationApplicationService.NotificationOutcome outcome =
                    notifications.notifyRecipient(command);
            return switch (outcome.status()) {
                case SENT, IN_APP_ONLY -> Outcome.DELIVERED;
                case SUPPRESSED, DUPLICATE -> Outcome.SKIPPED;
            };
        } catch (RuntimeException ex) {
            // 站内信事实都没落下来：如实记失败，不让一个坏收件人拖垮整批。
            // P2：异常现场必须留痕（此前被吞成裸 FAILED 计数，DB 抖动 = 该收件人永久
            // 漏推且事后无日志可查，与"站内信事实是必达出口"的类注释不符）。
            LOG.warn("运营推送单收件人投递失败（任务={} 收件人={}）: {}", taskId, recipient.accountId(),
                    ex.getMessage(), ex);
            return Outcome.FAILED;
        }
    }

    private void failQuietly(PublicId taskId, String leaseToken, Exception ex) {
        String reason = ex.getMessage() == null || ex.getMessage().isBlank()
                ? ex.getClass().getSimpleName() : ex.getMessage();
        try {
            tasks.finish(taskId, leaseToken, AdminPushTask.STATE_FAILED,
                    reason.length() > 500 ? reason.substring(0, 500) : reason, time.now());
        } catch (RuntimeException suppressed) {
            // 任务已被回收/迁移：本次执行作废，不做二次伤害
        }
    }

    /** 从 target_scope JSON 反解学校集合（校级管理员任务的 scopeJson 恒为 {}）。 */
    private static List<Long> schoolIdsOf(AdminPushTask task) {
        return parseScopeList(task.targetScopeJson(), "schoolIds").stream()
                .map(String::trim).filter(s -> !s.isEmpty()).map(Long::valueOf).toList();
    }

    private static List<String> tiersOf(AdminPushTask task) {
        if (!AdminPushTask.TYPE_TIER.equals(task.targetType())) {
            return List.of();
        }
        return parseScopeList(task.targetScopeJson(), "tiers");
    }

    /** 极简 scopeJson 抽取：{"schoolIds":[1,2]} / {"tiers":["A","B"]}。避免引入 JSON 库依赖。 */
    private static List<String> parseScopeList(String json, String key) {
        int at = json.indexOf('"' + key + '"');
        if (at < 0) {
            return List.of();
        }
        int open = json.indexOf('[', at);
        int close = json.indexOf(']', open);
        if (open < 0 || close < 0) {
            return List.of();
        }
        String inside = json.substring(open + 1, close).trim();
        if (inside.isEmpty()) {
            return List.of();
        }
        List<String> values = new java.util.ArrayList<>();
        for (String piece : inside.split(",")) {
            String cleaned = piece.trim().replace("\"", "");
            if (!cleaned.isEmpty()) {
                values.add(cleaned);
            }
        }
        return values;
    }

    /** 单收件人三态（互斥）：DELIVERED=站内信已落库 / SKIPPED=退订或超频 / FAILED=异常未落库。 */
    private enum Outcome {
        DELIVERED,
        SKIPPED,
        FAILED
    }
}
