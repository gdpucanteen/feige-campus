package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.ZoneOffset;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 契约 {@code DateOnly}（YYYY-MM-DD）到 {@link Instant} 的唯一换算点。
 *
 * <p>为什么按 UTC 日末：数据库与领域统一存 UTC 时刻，日期选择器只给"哪一天"。
 * 取 UTC 23:59:59.999999999 让"有效期至 2027-06-30"在 UTC 日轴上确实覆盖 6 月 30 日；
 * 管理端表格也按同一 UTC 日轴切出日期显示，避免浏览器时区把截止日整体推到第二天。
 * 管理员传入的日期若因此落在过去，应用服务会以 400 拒绝（不会静默改成默认值）。
 */
final class AdminDateOnly {

    private AdminDateOnly() {
    }

    static Instant endOfDay(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(value.trim());
            return date.atTime(23, 59, 59, 999_999_999).atZone(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("日期必须为 YYYY-MM-DD：" + value);
        }
    }
}
