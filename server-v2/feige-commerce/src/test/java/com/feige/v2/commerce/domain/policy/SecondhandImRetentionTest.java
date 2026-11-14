package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** IM 留存策略：保留天数 1~365 可自定义（默认 90），到期是否销毁也是可配置项。 */
class SecondhandImRetentionTest {

    @Test
    void acceptsConfigurableDaysAcrossTheWholeRange() {
        assertThatCode(() -> new SecondhandGlobalSettings.ImRetention(1, true).validate()).doesNotThrowAnyException();
        assertThatCode(() -> new SecondhandGlobalSettings.ImRetention(30, true).validate()).doesNotThrowAnyException();
        assertThatCode(() -> new SecondhandGlobalSettings.ImRetention(90, true).validate()).doesNotThrowAnyException();
        assertThatCode(() -> new SecondhandGlobalSettings.ImRetention(365, false).validate()).doesNotThrowAnyException();
    }

    @Test
    void acceptsDestructionDisabledAsAnExplicitChoice() {
        assertThatCode(() -> new SecondhandGlobalSettings.ImRetention(90, false).validate()).doesNotThrowAnyException();
        assertThatCode(() -> new SecondhandGlobalSettings.ImRetention(30, false).validate()).doesNotThrowAnyException();
    }

    @Test
    void rejectsDaysOutsideOneToThreeSixtyFive() {
        assertThatThrownBy(() -> new SecondhandGlobalSettings.ImRetention(0, true).validate())
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandGlobalSettings.ImRetention(-7, true).validate())
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandGlobalSettings.ImRetention(366, true).validate())
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecondhandGlobalSettings.ImRetention(3650, false).validate())
                .isInstanceOf(RuntimeException.class);
    }
}
