package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("排行榜窗口与成绩行（V140）：滚动下界、词表封闭、成绩行守门")
class InviteLeaderboardWindowTest {

    private static final Instant T0 = Instant.parse("2026-10-31T00:00:00Z");

    @Test
    @DisplayName("窗口是滚动下界：WEEK/MONTH 各往回整 7/30 天，跨度写死在枚举里")
    void windowsAreRollingSpans() {
        assertThat(InviteLeaderboardWindow.WEEK.cutoff(T0)).isEqualTo(T0.minus(Duration.ofDays(7)));
        assertThat(InviteLeaderboardWindow.MONTH.cutoff(T0)).isEqualTo(T0.minus(Duration.ofDays(30)));
        assertThat(InviteLeaderboardWindow.WEEK.span()).isEqualTo(Duration.ofDays(7));
        assertThat(InviteLeaderboardWindow.MONTH.span()).isEqualTo(Duration.ofDays(30));
        assertThat(InviteLeaderboardWindow.ALL.span()).as("ALL 不限时段，跨度概念上不存在").isNull();
    }

    @Test
    @DisplayName("ALL 用 EPOCH 当下界而不是 null：端口只有一条 created_at >= ? 的形状")
    void allWindowUsesEpochFloor() {
        assertThat(InviteLeaderboardWindow.ALL.cutoff(T0)).isEqualTo(Instant.EPOCH);
        assertThat(InviteLeaderboardWindow.ALL.cutoff(T0).isBefore(T0)).as("恒真下界：不早于它的兑换全收").isTrue();
    }

    @Test
    @DisplayName("解析容忍大小写与空白，但词表外的值一律拒（不静默回落成默认窗口）")
    void parseAcceptsOnlyTheVocabulary() {
        assertThat(InviteLeaderboardWindow.parse("week")).isEqualTo(InviteLeaderboardWindow.WEEK);
        assertThat(InviteLeaderboardWindow.parse(" Month ")).isEqualTo(InviteLeaderboardWindow.MONTH);
        assertThat(InviteLeaderboardWindow.parse("ALL")).isEqualTo(InviteLeaderboardWindow.ALL);

        // 回落会让"我查的是周榜还是总榜"在客户端不可观测：拼错必须当场响，而不是拿到一份
        // 看着完全正常的错数据。
        assertThatThrownBy(() -> InviteLeaderboardWindow.parse("DAY")).isInstanceOf(V2Exception.class)
                .hasMessageContaining("WEEK");
        assertThatThrownBy(() -> InviteLeaderboardWindow.parse(null)).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> InviteLeaderboardWindow.parse("   ")).isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("成绩行至少 1 人：0 人不是'名次 0 的行'，而是根本没有行")
    void rankRequiresPositiveCount() {
        assertThatThrownBy(() -> new InviterRank(PublicId.random(), 0, T0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("至少要有 1 次");
        assertThatThrownBy(() -> new InviterRank(PublicId.random(), -1, T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InviterRank(PublicId.random(), 1, null))
                .as("首次达成时刻是并列排序的依据，不许缺")
                .isInstanceOf(NullPointerException.class);
        assertThat(new InviterRank(PublicId.random(), 1, T0).invitedCount()).isEqualTo(1);
    }
}
