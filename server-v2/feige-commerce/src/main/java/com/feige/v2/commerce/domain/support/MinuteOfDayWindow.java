package com.feige.v2.commerce.domain.support;

import java.time.LocalTime;
import java.util.Objects;

/**
 * 当日分钟窗口（0~1439）的<b>唯一</b>判定实现：半开区间 {@code [from, to)}，
 * {@code from > to} 表示跨零点（{@code [from,1439] ∪ [0,to)}），{@code from == to} 是零宽窗口（永不命中），
 * 两端皆空表示不限制。
 *
 * <p>存在理由（P3-29）：同一代码库里原有<b>两把尺子</b>判"当日分钟是否在窗口内"——
 * 校园服务区域门（{@code ZoneRow#coversMinuteOfDay}）明确支持跨零点与零宽、边界是半开；
 * 骑手可服务时段门（{@code JooqRiderEligibility#withinServiceWindow}）对 {@code from > to}
 * <b>恒返回 false</b>、边界是闭区间。运维若按 SQL 配一个 22:00–06:00 的夜班窗口，骑手会
 * <b>永久无法接单</b>，而页面只显示"此刻不在可服务时段内"——既没有"你的时段配成了永关窗口"的提示，
 * 也没有任何地方能改。两处语义对齐到本类之后，"夜班窗口"与"永关窗口"才是两个可区分的配置。
 *
 * <p>时间轴：一律 UTC 当日分钟（与 {@code RiderServiceDay} / {@code ErrandCampusZoneService} 同一条）。
 * 系统目前没有学校时区事实，任何"本地日"都是猜；换真时区必须所有读者一起换。
 */
public record MinuteOfDayWindow(Integer fromMinute, Integer toMinute) {

    /** 不限制：两端皆空。历史行（从未配置过的骑手档案）就是这个值。 */
    public static final MinuteOfDayWindow UNRESTRICTED = new MinuteOfDayWindow(null, null);

    public MinuteOfDayWindow {
        if (fromMinute != null && (fromMinute < 0 || fromMinute > 1439)) {
            throw new IllegalArgumentException("起始分钟必须落在 0~1439，收到 " + fromMinute);
        }
        if (toMinute != null && (toMinute < 0 || toMinute > 1439)) {
            throw new IllegalArgumentException("结束分钟必须落在 0~1439，收到 " + toMinute);
        }
    }

    /** 由当日时刻构造（秒与纳秒被截断到分钟——写入侧已要求整分钟，这里只做归一）。 */
    public static MinuteOfDayWindow of(LocalTime from, LocalTime to) {
        return new MinuteOfDayWindow(from == null ? null : from.getHour() * 60 + from.getMinute(),
                to == null ? null : to.getHour() * 60 + to.getMinute());
    }

    /** 该当日分钟是否落在窗口内。 */
    public boolean covers(int minuteOfDay) {
        if (minuteOfDay < 0 || minuteOfDay > 1439) {
            throw new IllegalArgumentException("当日分钟必须落在 0~1439，收到 " + minuteOfDay);
        }
        if (fromMinute == null && toMinute == null) {
            return true;
        }
        if (toMinute == null) {
            return minuteOfDay >= fromMinute;
        }
        if (fromMinute == null) {
            return minuteOfDay < toMinute;
        }
        if (fromMinute <= toMinute) {
            // 同日窗口：半开 [from, to)；from == to 时区间为空（零宽 = 永不命中）
            return minuteOfDay >= fromMinute && minuteOfDay < toMinute;
        }
        // 跨零点：from 到 23:59 加上 00:00 到 to
        return minuteOfDay >= fromMinute || minuteOfDay < toMinute;
    }

    /** 该时刻（按 UTC 取当日分钟）是否落在窗口内。 */
    public boolean covers(LocalTime at) {
        Objects.requireNonNull(at, "at");
        return covers(at.getHour() * 60 + at.getMinute());
    }

    /** 两端皆空 = 不限制（与 {@link #UNRESTRICTED} 同义，供可读性）。 */
    public boolean unrestricted() {
        return fromMinute == null && toMinute == null;
    }

    /** 零宽窗口：起止相同。它等于"永关"，写入侧必须拒绝而不是静静收下。 */
    public boolean zeroWidth() {
        return fromMinute != null && fromMinute.equals(toMinute);
    }

    @Override
    public String toString() {
        if (unrestricted()) {
            return "不限制";
        }
        return (fromMinute == null ? "00:00" : format(fromMinute)) + "–"
                + (toMinute == null ? "24:00" : format(toMinute))
                + (fromMinute != null && toMinute != null && fromMinute > toMinute ? "（跨零点）" : "");
    }

    private static String format(int minute) {
        return "%02d:%02d".formatted(minute / 60, minute % 60);
    }
}
