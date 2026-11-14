package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 限时封禁的聚合不变量与到期语义。
 *
 * <p>三条要钉死的事实：
 * <ol>
 *   <li>{@code bannedUntil=null} 就是永久封禁——不另立 "banned" 布尔；</li>
 *   <li>到期后 {@code effectiveStatus(now)} 立即是 ACTIVE，登录不再被拦，不依赖批量任务；</li>
 *   <li>只有 DISABLED 能带 {@code bannedUntil}；未到期/已到期都不能由 {@code expireBan} 误放。</li>
 * </ol>
 */
@DisplayName("账号限时封禁：到期判定与状态落库")
class AccountBanExpiryTest {

    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");
    private static final PublicId OPERATOR = PublicId.random();

    private static Account active() {
        return Account.register(PublicId.random(), PublicId.random(), 17L, "小明", T0);
    }

    @Test
    @DisplayName("限时封禁记录到期时刻；到期前仍被拦，到期后 effectiveStatus 立即放行")
    void timedBanExpiresOnReadPath() {
        Account banned = active().disableUntil(OPERATOR, "刷屏", T0.plusSeconds(3600), T0);
        assertThat(banned.status()).isEqualTo(AccountStatus.DISABLED);
        assertThat(banned.bannedUntil()).isEqualTo(T0.plusSeconds(3600));
        assertThat(banned.bannedNow(T0)).isTrue();

        assertThatThrownBy(() -> banned.requireActive(T0.plusSeconds(3599)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.ACCOUNT_DISABLED));

        assertThat(banned.effectiveStatus(T0.plusSeconds(3601))).isEqualTo(AccountStatus.ACTIVE);
        assertThat(banned.bannedNow(T0.plusSeconds(3601))).isFalse();
        // 读路径放行：即使 status 列还没被批量任务落成 ACTIVE，登录也不该继续被拒。
        banned.requireActive(T0.plusSeconds(3601));
    }

    @Test
    @DisplayName("永久封禁 bannedUntil 为 NULL，effectiveStatus 恒为 DISABLED")
    void permanentBanHasNoExpiry() {
        Account banned = active().disable(OPERATOR, "诈骗", T0);
        assertThat(banned.status()).isEqualTo(AccountStatus.DISABLED);
        assertThat(banned.bannedUntil()).isNull();
        assertThat(banned.bannedNow(T0.plusSeconds(365L * 24 * 3600))).isTrue();
        assertThat(banned.effectiveStatus(T0.plusSeconds(365L * 24 * 3600)))
                .isEqualTo(AccountStatus.DISABLED);
    }

    @Test
    @DisplayName("expireBan 只接受已到期的限时封禁，落 ACTIVE 并清空到期与操作者")
    void expireBanOnlyAcceptsDueTimedBan() {
        Account banned = active().disableUntil(OPERATOR, "刷屏", T0.plusSeconds(60), T0);

        assertThatThrownBy(() -> banned.expireBan(T0.plusSeconds(30)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT));

        Account expired = banned.expireBan(T0.plusSeconds(61));
        assertThat(expired.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(expired.bannedUntil()).isNull();
        assertThat(expired.statusChangedBy()).isNull();
        assertThat(expired.statusReason()).isEqualTo("封禁到期自动解封");
        assertThat(expired.version()).isEqualTo(banned.version() + 1);

        Account permanent = active().disable(OPERATOR, "诈骗", T0);
        assertThatThrownBy(() -> permanent.expireBan(T0.plusSeconds(365L * 24 * 3600)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("构造不变量：非 DISABLED 账号不得带 bannedUntil")
    void activeAccountCannotCarryBanExpiry() {
        assertThatThrownBy(() -> new Account(PublicId.random(), PublicId.random(), 17L, "小明",
                AccountStatus.ACTIVE, null, null, T0, T0, null, null, null, T0.plusSeconds(60),
                null, null, null, 1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("封禁到期");
    }

    @Test
    @DisplayName("重复封禁：已到期的限时封禁可再次封禁，未到期则 409")
    void rebannAfterExpiryOnly() {
        Account banned = active().disableUntil(OPERATOR, "刷屏", T0.plusSeconds(60), T0);

        assertThatThrownBy(() -> banned.disableUntil(OPERATOR, "再犯", T0.plusSeconds(120), T0.plusSeconds(30)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT));

        Account rebanned = banned.disableUntil(OPERATOR, "再犯", T0.plusSeconds(120), T0.plusSeconds(61));
        assertThat(rebanned.bannedUntil()).isEqualTo(T0.plusSeconds(120));
        assertThat(rebanned.statusReason()).isEqualTo("再犯");
    }
}
