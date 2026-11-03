package com.feige.v2.identity.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 邀请排行榜的统计窗口（V140）。
 *
 * <p><b>滚动窗口，不是自然周/自然月</b>：{@code WEEK} 是"截至此刻往回 7×24 小时"。
 * 刻意不复用每日任务那套 Asia/Shanghai 自然日口径——排行榜每刷新一次都在动，
 * "周一 00:00 清零"那种整点重置会让学生在周日晚看到自己的成绩凭空归零，而滚动窗口
 * 只需要一句解释："近 7 天"。契约与前端文案都必须按这个口径写，不许出现"本周"字样。
 *
 * <p>{@link #ALL} 的截止时刻取 {@link Instant#EPOCH} 而不是 {@code null}：端口只有一条
 * {@code created_at >= ?} 的形状，用一个恒真的下界换掉整条空值分支，仓储里就不会出现
 * "忘了判空于是全表扫"这种只有并发才暴露的写法。
 */
public enum InviteLeaderboardWindow {

    WEEK(Duration.ofDays(7)),
    MONTH(Duration.ofDays(30)),
    ALL(null);

    /** 全量窗口的下界：1970-01-01T00:00Z，任何真实兑换时刻都不早于它。 */
    public static final Instant ALL_TIME_CUTOFF = Instant.EPOCH;

    private final Duration span;

    InviteLeaderboardWindow(Duration span) {
        this.span = span;
    }

    /** 窗口长度；{@code ALL} 回 {@code null}，供契约与前端标注"不限时段"，不参与 SQL 判定。 */
    public Duration span() {
        return span;
    }

    /** 本窗口的下界（含）：{@code created_at >= cutoff} 才计入。 */
    public Instant cutoff(Instant now) {
        Instant value = java.util.Objects.requireNonNull(now, "now");
        return span == null ? ALL_TIME_CUTOFF : value.minus(span);
    }

    /**
     * 请求参数解析：大小写不敏感、去空白。
     *
     * <p>认不出的值按 400 拒绝而不是悄悄回落到某个默认窗口——回落会让"我查的是周榜还是总榜"
     * 这件事在客户端不可观测，一个拼错的窗口名就会拿到看起来完全正常的错误数据。
     */
    public static InviteLeaderboardWindow parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("排行榜窗口只能是 WEEK、MONTH 或 ALL");
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("排行榜窗口只能是 WEEK、MONTH 或 ALL，收到的是 " + raw.trim());
        }
    }
}
