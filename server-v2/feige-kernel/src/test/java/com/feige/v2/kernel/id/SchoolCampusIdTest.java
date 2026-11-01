package com.feige.v2.kernel.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 学校级校区标识：确定性、跨租户不撞、仍是合法 UUIDv7。 */
class SchoolCampusIdTest {

    @Test
    @DisplayName("同一租户恒定；不同租户不同；输出通过 PublicId 的 v7 校验")
    void deterministicAndDistinct() {
        PublicId first = SchoolCampusId.of(77L);
        PublicId again = SchoolCampusId.of(77L);
        PublicId other = SchoolCampusId.of(78L);

        assertThat(again).isEqualTo(first);
        assertThat(other).isNotEqualTo(first);
        assertThat(first.value()).isNotEqualTo(other.value());
        assertThat(PublicId.isValid(first.value())).isTrue();
        assertThat(PublicId.parse(first.value())).isEqualTo(first);
    }

    @Test
    @DisplayName("非法租户 ID 在派生处拒绝，不产出占位标识")
    void rejectsOutOfRangeTenant() {
        assertThatThrownBy(() -> SchoolCampusId.of(0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SchoolCampusId.of(-1L)).isInstanceOf(IllegalArgumentException.class);
    }
}
