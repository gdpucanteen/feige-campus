package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("邀请码领域规则（V133）")
class InviteCodeTest {

    private static final Instant T0 = Instant.parse("2026-10-31T00:00:00Z");
    private static final long TENANT = 101L;

    private static InviteCode code(int used, Instant expiresAt) {
        Instant created = expiresAt == null ? T0 : expiresAt.minusSeconds(3600);
        return new InviteCode(PublicId.random(), TENANT, PublicId.random(), "ABCD2345", InviteCode.ACTIVE,
                20, used, expiresAt, created, created, 1L);
    }

    @Test
    @DisplayName("可兑换：有效、未过期、未用尽；用掉一次后次数与版本一起推进")
    void usableAndUsed() {
        InviteCode active = InviteCode.create(PublicId.random(), TENANT, PublicId.random(), "ABCD2345", 2,
                T0.plusSeconds(3600), T0);

        assertThat(active.usableAt(T0)).isTrue();
        assertThat(active.unusableReason(T0)).isNull();
        InviteCode used = active.withUse(T0.plusSeconds(1));
        assertThat(used.usedCount()).isEqualTo(1);
        assertThat(used.version()).isEqualTo(active.version() + 1);
        assertThat(used.withUse(T0.plusSeconds(2)).usableAt(T0.plusSeconds(2))).isFalse();
    }

    @Test
    @DisplayName("过期/用尽/作废三类不可用各自点名原因，而不是笼统 409")
    void unusableReasons() {
        assertThat(code(0, T0.minusSeconds(1)).unusableReason(T0)).contains("过期");
        assertThat(code(20, null).unusableReason(T0)).contains("次数");
        InviteCode disabled = code(0, null).disabled(T0);
        assertThat(disabled.unusableReason(T0)).contains("作废");
        assertThatThrownBy(() -> disabled.withUse(T0))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("格式与取值范围在构造期守住：8 位 Crockford、次数 1~1000、过期晚于创建")
    void invariants() {
        assertThatThrownBy(() -> InviteCode.create(PublicId.random(), TENANT, PublicId.random(), "ABCD234",
                20, null, T0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InviteCode.create(PublicId.random(), TENANT, PublicId.random(), "ABCD234U",
                20, null, T0)).as("U 不在 Crockford 字母表").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InviteCode.create(PublicId.random(), TENANT, PublicId.random(), "ABCD2345",
                0, null, T0)).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> InviteCode.create(PublicId.random(), TENANT, PublicId.random(), "ABCD2345",
                20, T0.minusSeconds(1), T0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("兑换事实：不能邀请自己，奖励且积分不得为负")
    void redemptionInvariants() {
        PublicId inviter = PublicId.random();
        assertThatThrownBy(() -> new InviteRedemption(PublicId.random(), TENANT, PublicId.random(), inviter,
                inviter, 30, 10, T0))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> new InviteRedemption(PublicId.random(), TENANT, PublicId.random(), inviter,
                PublicId.random(), -1, 10, T0))
                .isInstanceOf(V2Exception.class);
    }
}
