package com.feige.v2.commerce.domain.policy;

import java.time.Instant;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/** 校园历史匿名内容过渡期提醒策略；逾期动作不会重新公开作者身份。 */
public record SecondhandLegacyNoticePolicy(boolean enabled, int reminderIntervalHours,
                                           int maxReminderCount, int responseWindowDays,
                                           OverdueAction overdueAction) {

    public static final int MIN_INTERVAL_HOURS = 1;
    public static final int MAX_INTERVAL_HOURS = 720;
    public static final int MAX_REMINDER_COUNT = 10;
    public static final int MAX_RESPONSE_WINDOW_DAYS = 365;

    public static final SecondhandLegacyNoticePolicy DEFAULTS = new SecondhandLegacyNoticePolicy(
            true, 168, 3, 30, OverdueAction.KEEP_PRIVATE);

    public SecondhandLegacyNoticePolicy {
        Invariant.check(reminderIntervalHours >= MIN_INTERVAL_HOURS
                        && reminderIntervalHours <= MAX_INTERVAL_HOURS,
                ErrorCode.VALIDATION_FAILED,
                "历史匿名提醒间隔必须在 1~" + MAX_INTERVAL_HOURS + " 小时之间");
        Invariant.check(maxReminderCount >= 1 && maxReminderCount <= MAX_REMINDER_COUNT,
                ErrorCode.VALIDATION_FAILED, "历史匿名提醒次数必须在 1~" + MAX_REMINDER_COUNT + " 次之间");
        Invariant.check(responseWindowDays >= 1 && responseWindowDays <= MAX_RESPONSE_WINDOW_DAYS,
                ErrorCode.VALIDATION_FAILED,
                "历史匿名内容处理期必须在 1~" + MAX_RESPONSE_WINDOW_DAYS + " 天之间");
        Invariant.check(overdueAction != null, ErrorCode.VALIDATION_FAILED, "请选择逾期处置方式");
    }

    /** 是否可以发送下一次提醒。{@code sentCount} 只统计已成功落库的通知，首次提醒计入次数上限。 */
    public boolean reminderDue(int sentCount, Instant firstSentAt, Instant lastSentAt, Instant now) {
        Invariant.check(sentCount >= 0, ErrorCode.VALIDATION_FAILED, "已发送提醒次数不能为负数");
        if (!enabled || sentCount >= maxReminderCount) return false;
        if (sentCount == 0) return true;
        Invariant.check(firstSentAt != null && lastSentAt != null, ErrorCode.VALIDATION_FAILED,
                "已有提醒记录时必须提供首次与最近发送时刻");
        if (!now.isBefore(firstSentAt.plusSeconds(responseWindowDays * 86_400L))) return false;
        return !now.isBefore(lastSentAt.plusSeconds(reminderIntervalHours * 3_600L));
    }

    /** 首次通知后的处理期限；尚未发送提醒时返回空。 */
    public java.util.Optional<Instant> responseDeadline(Instant firstSentAt) {
        return firstSentAt == null ? java.util.Optional.empty()
                : java.util.Optional.of(firstSentAt.plusSeconds(responseWindowDays * 86_400L));
    }

    public enum OverdueAction {
        /** 作者未选择时继续保持非公开，内容保留且作者仍可自行删除。 */
        KEEP_PRIVATE,
        /** 到期后执行软删除；密文保留用于审计，不会公开身份。 */
        SOFT_DELETE
    }
}
