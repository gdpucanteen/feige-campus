package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** IM 留存策略：平台固定保留 90 天，到期自动销毁，后台不可关闭或改写。 */
class SecondhandImRetentionTest {

    @Test
    void acceptsOnlyFixedNinetyDayAutomaticDestruction() {
        new SecondhandGlobalSettings.ImRetention(90, true).validate();
    }

    @Test
    void rejectsAnyRetentionOverrideOrDestructionDisable() {
        assertThatThrownBy(() -> new SecondhandGlobalSettings.ImRetention(30, true).validate())
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandGlobalSettings.ImRetention(365, true).validate())
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandGlobalSettings.ImRetention(90, false).validate())
                .isInstanceOf(RuntimeException.class);
    }
}