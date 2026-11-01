package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 等级进度：与服务端门槛同源，页面不再硬编码假百分比。 */
class GrowthLevelTest {

    @Test
    @DisplayName("级内进度按门槛跨度计算：LV1 99 分=99%，升到 LV2 后从 0 重新开始")
    void progressWithinLevel() {
        assertThat(GrowthLevel.of(0L)).isEqualTo(GrowthLevel.LV1);
        assertThat(GrowthLevel.LV1.progressPercent(0L)).isZero();
        assertThat(GrowthLevel.LV1.progressPercent(99L)).isEqualTo(99);

        assertThat(GrowthLevel.of(100L)).isEqualTo(GrowthLevel.LV2);
        assertThat(GrowthLevel.LV2.progressPercent(100L)).isZero();
        // LV2 门槛 100 → LV3 门槛 300：450 分已越过 LV3，进度按当前级 LV3 计算
        assertThat(GrowthLevel.of(450L)).isEqualTo(GrowthLevel.LV3);
        assertThat(GrowthLevel.LV3.progressPercent(450L)).isEqualTo(50);
    }

    @Test
    @DisplayName("满级恒 100%；pointsToNext 与 next() 同源")
    void maxLevelAndNextConsistency() {
        assertThat(GrowthLevel.LV10.next()).isNull();
        assertThat(GrowthLevel.LV10.pointsToNext(9_999L)).isZero();
        assertThat(GrowthLevel.LV10.progressPercent(9_999L)).isEqualTo(100);

        assertThat(GrowthLevel.LV1.next()).isEqualTo(GrowthLevel.LV2);
        assertThat(GrowthLevel.LV1.pointsToNext(0L)).isEqualTo(100L);
        assertThat(GrowthLevel.LV1.pointsToNext(40L)).isEqualTo(60L);
    }
}
