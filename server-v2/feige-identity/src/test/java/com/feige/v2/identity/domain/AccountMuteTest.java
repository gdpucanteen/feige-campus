package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

/**
 * 账号禁言/解禁领域规则（V92）：只压发内容，不动 status；与封禁 DISABLED 正交。
 */
class AccountMuteTest {

    private final Instant now = Instant.parse("2026-10-17T08:00:00Z");

    private Account activeAccount() {
        return Account.register(PublicId.random(), PublicId.random(), 42L, "肥哥", now);
    }

    @Test
    void muteSetsExpiryAndReasonAndIncrementsVersion() {
        Account acc = activeAccount();
        PublicId admin = PublicId.random();
        Instant until = now.plus(2, ChronoUnit.HOURS);

        Account muted = acc.mute(admin, "刷屏", until, now);

        assertThat(muted.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(muted.mutedUntil()).isEqualTo(until);
        assertThat(muted.muteReason()).isEqualTo("刷屏");
        assertThat(muted.version()).isEqualTo(acc.version() + 1);
    }

    @Test
    void requireNotMutedThrowsWithRemainingTimeAndClearsAfterUnmute() {
        Account acc = activeAccount();
        PublicId admin = PublicId.random();
        Account muted = acc.mute(admin, "辱骂他人", now.plus(90, ChronoUnit.MINUTES), now);

        assertThatThrownBy(() -> muted.requireNotMuted(now))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.ACCOUNT_MUTED))
                .hasMessageContaining("禁言");

        Account unmuted = muted.unmute(admin, "误判澄清", now.plus(1, ChronoUnit.MINUTES));
        assertThat(unmuted.mutedUntil()).isNull();
        assertThat(unmuted.muteReason()).isNull();
        unmuted.requireNotMuted(now); // 不抛
    }

    @Test
    void expiredMuteDoesNotBlock() {
        Account acc = activeAccount();
        Account expired = acc.mute(PublicId.random(), "旧违规", now.minusSeconds(1), now.minusSeconds(60));
        expired.requireNotMuted(now); // 已到期，不抛
        assertThat(expired.mutedNow(now)).isFalse();
    }

    @Test
    void muteRejectsPastExpiryAndBlankReason() {
        Account acc = activeAccount();
        assertThatThrownBy(() -> acc.mute(PublicId.random(), "原因", now.minusSeconds(1), now))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> acc.mute(PublicId.random(), "  ", now.plusSeconds(60), now))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void muteAndBanComposeIndependently() {
        Account acc = activeAccount();
        PublicId admin = PublicId.random();
        Account muted = acc.mute(admin, "刷屏", now.plusSeconds(3600), now);
        Account mutedThenBanned = muted.disable(admin, "屡教不改", now.plusSeconds(1));

        // 拉黑后禁言事实仍保留；解禁后禁言仍在
        assertThat(mutedThenBanned.status()).isEqualTo(AccountStatus.DISABLED);
        assertThat(mutedThenBanned.mutedUntil()).isNotNull();
        Account unbanned = mutedThenBanned.enable(admin, "解除封禁", now.plusSeconds(2));
        assertThat(unbanned.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThatThrownBy(() -> unbanned.requireNotMuted(now.plusSeconds(2))).isInstanceOf(V2Exception.class);
    }
}
