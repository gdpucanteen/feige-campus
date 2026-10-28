package com.feige.v2.platform.push;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 运营推送任务（V126 {@code admin_push_task}）。
 *
 * <p>状态机与 {@code admin_export_job} 同型：
 * <pre>
 *   PENDING → RUNNING（CAS 占单 + lease_token）→ DONE
 *                                          ↘ FAILED（原因落 failure_reason）
 *   RUNNING（worker 崩溃遗留）→（running_at 超过 staleAfter）→ PENDING 重排队
 * </pre>
 *
 * <p>统计三列的语义边界（绝不假装送达）：
 * <ul>
 *   <li>{@code deliveredCount}：站内信事实成功落库的收件人数（站内信是必达出口）；</li>
 *   <li>{@code skippedCount}：用户退订（announcement_enabled=0）/ 当日已达频率上限 /
 *       幂等重复（同一任务重跑命中）；</li>
 *   <li>{@code failedCount}：站内信事实异常未落库（非预期）。</li>
 * </ul>
 * 订阅消息/服务号是 best-effort 投影：通道开关关闭或模板未配置时渠道适配器 fail-closed
 * 降级为仅站内信，其成败不计入这三列——它不该把"用户没开订阅"记成失败。
 */
public record AdminPushTask(
        PublicId id,
        Long tenantId,
        PublicId requestedBy,
        String title,
        String body,
        String targetType,
        String targetScopeJson,
        String state,
        PublicId cursorAccount,
        long totalTargets,
        long deliveredCount,
        long skippedCount,
        long failedCount,
        String leaseToken,
        Instant runningAt,
        String failureReason,
        Instant startedAt,
        Instant finishedAt,
        Instant createdAt) {

    public static final String TYPE_ALL = "ALL";
    public static final String TYPE_SCHOOLS = "SCHOOLS";
    public static final String TYPE_TIER = "TIER";

    public static final String STATE_PENDING = "PENDING";
    public static final String STATE_RUNNING = "RUNNING";
    public static final String STATE_DONE = "DONE";
    public static final String STATE_FAILED = "FAILED";

    /** 内容长度上限：标题与通知事实（<=120）一致；正文 2000 是运营文案的合理边界。 */
    public static final int MAX_TITLE_LENGTH = 120;
    public static final int MAX_BODY_LENGTH = 2000;

    /** 防滥用：单用户每日最多收到的运营推送条数（跨任务累计）。 */
    public static final int DAILY_CAP_PER_USER = 3;

    public AdminPushTask {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(body, "body");
        if (title.isBlank() || title.length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("推送标题必须非空且不超过 " + MAX_TITLE_LENGTH + " 字符");
        }
        if (body.isBlank() || body.length() > MAX_BODY_LENGTH) {
            throw new IllegalArgumentException("推送正文必须非空且不超过 " + MAX_BODY_LENGTH + " 字符");
        }
        if (!TYPE_ALL.equals(targetType) && !TYPE_SCHOOLS.equals(targetType) && !TYPE_TIER.equals(targetType)) {
            throw new IllegalArgumentException("未知目标范围类型: " + targetType);
        }
        Objects.requireNonNull(targetScopeJson, "targetScopeJson");
        Objects.requireNonNull(state, "state");
    }
}
