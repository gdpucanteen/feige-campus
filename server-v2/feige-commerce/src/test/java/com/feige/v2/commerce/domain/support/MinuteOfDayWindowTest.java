package com.feige.v2.commerce.domain.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * "一把尺子"（P3-29）的单元断言。
 *
 * <p>这个类存在的理由本身就是缺陷：同一代码库里原有<b>两把</b>"当日分钟是否在窗口内"的实现，
 * 语义不一致——校园门支持跨零点/零宽、边界半开；骑手门 {@code from > to} 恒 false、边界闭区间。
 * 运维按 SQL 配一个 22:00–06:00 的夜班窗口，骑手侧判成"永关"：骑手永久无法接单，
 * 而页面只说"此刻不在可服务时段内"——既没有"你的时段配成了永关窗口"的提示，也没有地方能改。
 *
 * <p>抽成共享值对象之后，两处语义必须同源；这组断言就是那把尺子的规格说明。
 */
class MinuteOfDayWindowTest {

    private static final MinuteOfDayWindow UNRESTRICTED = MinuteOfDayWindow.UNRESTRICTED;

    @Test
    @DisplayName("两端皆空 = 不限制：历史行（从未配置过的骑手档案）就是这个值")
    void nullBothEndsIsUnrestricted() {
        assertThat(UNRESTRICTED.unrestricted()).isTrue();
        assertThat(UNRESTRICTED.covers(0)).isTrue();
        assertThat(UNRESTRICTED.covers(1439)).isTrue();
        assertThat(UNRESTRICTED.zeroWidth()).isFalse();
    }

    @Test
    @DisplayName("同日窗口半开 [from, to)：from 命中、to 不命中（闭区间会让 10:00 既在 08–10 又在 10–12）")
    void sameDayWindowIsHalfOpen() {
        MinuteOfDayWindow window = MinuteOfDayWindow.of(LocalTime.of(8, 0), LocalTime.of(10, 0));

        assertThat(window.covers(LocalTime.of(7, 59))).isFalse();
        assertThat(window.covers(LocalTime.of(8, 0))).isTrue();
        assertThat(window.covers(LocalTime.of(9, 59))).isTrue();
        assertThat(window.covers(LocalTime.of(10, 0))).isFalse();
        assertThat(window.covers(LocalTime.of(10, 1))).isFalse();
    }

    @Test
    @DisplayName("跨零点窗口 [from, 24:00) ∪ [00:00, to)：夜班 22:00–06:00 在 02:00 必须命中")
    void crossMidnightWindowCoversBothSides() {
        MinuteOfDayWindow night = MinuteOfDayWindow.of(LocalTime.of(22, 0), LocalTime.of(6, 0));

        assertThat(night.covers(LocalTime.of(21, 59))).isFalse();
        assertThat(night.covers(LocalTime.of(22, 0))).isTrue();
        assertThat(night.covers(LocalTime.of(23, 59))).isTrue();
        assertThat(night.covers(LocalTime.of(0, 0))).isTrue();
        assertThat(night.covers(LocalTime.of(5, 59))).isTrue();
        assertThat(night.covers(LocalTime.of(6, 0))).isFalse();
    }

    @Test
    @DisplayName("零宽窗口（from == to）永不命中：写入侧必须 400，不能静静收下")
    void zeroWidthWindowNeverCovers() {
        MinuteOfDayWindow zero = MinuteOfDayWindow.of(LocalTime.of(9, 0), LocalTime.of(9, 0));

        assertThat(zero.zeroWidth()).isTrue();
        assertThat(zero.covers(LocalTime.of(9, 0))).isFalse();
        assertThat(zero.covers(0)).isFalse();
        assertThat(zero.covers(1439)).isFalse();
    }

    @Test
    @DisplayName("单端窗口：只配 from = [from, 24:00)，只配 to = [00:00, to)")
    void oneSidedWindowsAreHalfOpenOnTheMissingSide() {
        MinuteOfDayWindow fromOnly = MinuteOfDayWindow.of(LocalTime.of(22, 0), null);
        assertThat(fromOnly.covers(LocalTime.of(21, 59))).isFalse();
        assertThat(fromOnly.covers(LocalTime.of(23, 59))).isTrue();

        MinuteOfDayWindow toOnly = MinuteOfDayWindow.of(null, LocalTime.of(6, 0));
        assertThat(toOnly.covers(LocalTime.of(0, 0))).isTrue();
        assertThat(toOnly.covers(LocalTime.of(5, 59))).isTrue();
        assertThat(toOnly.covers(LocalTime.of(6, 0))).isFalse();
    }

    @Test
    @DisplayName("越界分钟一律 IllegalArgumentException：不静默夹到边界（夹边界会让配错的窗口看起来生效）")
    void outOfRangeMinutesThrow() {
        assertThatThrownBy(() -> new MinuteOfDayWindow(-1, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MinuteOfDayWindow(100, 1440)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MinuteOfDayWindow.UNRESTRICTED.covers(1440))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("toString 把跨零点标出来：运维在错误信息里要能看出「这不是配错了，是夜班」")
    void toStringMarksCrossMidnight() {
        assertThat(MinuteOfDayWindow.of(LocalTime.of(22, 0), LocalTime.of(6, 0)).toString())
                .isEqualTo("22:00–06:00（跨零点）");
        assertThat(MinuteOfDayWindow.of(LocalTime.of(8, 0), LocalTime.of(10, 0)).toString())
                .isEqualTo("08:00–10:00");
        assertThat(UNRESTRICTED.toString()).isEqualTo("不限制");
    }

    @Test
    @DisplayName("of(LocalTime) 截断秒与纳秒：写入侧已要求整分钟，这里只做归一")
    void ofTruncatesSubMinute() {
        MinuteOfDayWindow window = MinuteOfDayWindow.of(LocalTime.of(8, 0, 30), LocalTime.of(10, 0, 15));

        assertThat(window.fromMinute()).isEqualTo(8 * 60);
        assertThat(window.toMinute()).isEqualTo(10 * 60);
    }
}
