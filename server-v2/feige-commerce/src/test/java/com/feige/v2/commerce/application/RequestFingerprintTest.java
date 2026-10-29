package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 幂等请求指纹：同体稳定、异体可区分、重放比较只拒绝"同键不同体"。 */
class RequestFingerprintTest {

    private final PublicId id = PublicId.random();

    @Test
    @DisplayName("同一业务字段重复计算结果相同；长度前缀消除拼接歧义")
    void samePartsProduceSameDigest() {
        String first = RequestFingerprint.of(id, Money.ofCnyMinor(100), List.of("ab", "c"));
        String second = RequestFingerprint.of(id, Money.ofCnyMinor(100), List.of("ab", "c"));
        String ambiguous = RequestFingerprint.of(id, Money.ofCnyMinor(100), List.of("a", "bc"));

        assertThat(first).hasSize(64).isEqualTo(second);
        assertThat(ambiguous).as("不同集合不得因拼接相同而撞指纹").isNotEqualTo(first);
    }

    @Test
    @DisplayName("换金额/地址/媒体集合都改变指纹")
    void differentBusinessFieldsProduceDifferentDigest() {
        String base = RequestFingerprint.of(id, "宿舍楼", Money.ofCnyMinor(100));
        assertThat(RequestFingerprint.of(id, "宿舍楼", Money.ofCnyMinor(101))).isNotEqualTo(base);
        assertThat(RequestFingerprint.of(id, "图书馆", Money.ofCnyMinor(100))).isNotEqualTo(base);
        assertThat(RequestFingerprint.of(id, "宿舍楼", Money.ofCnyMinor(100), List.of(id)))
                .isNotEqualTo(base);
    }

    @Test
    @DisplayName("重放比较：已写入指纹且不同 → 409；历史 NULL 指纹放行")
    void replayComparison() {
        String expected = RequestFingerprint.of(id, "body");
        IdempotentCommandRepository.Claim same = claim(expected);
        RequestFingerprint.requireSame(same, expected);

        assertThatThrownBy(() -> RequestFingerprint.requireSame(same, RequestFingerprint.of(id, "other")))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED));

        RequestFingerprint.requireSame(claim(null), RequestFingerprint.of(id, "anything"));
    }

    private IdempotentCommandRepository.Claim claim(String fingerprint) {
        return new IdempotentCommandRepository.Claim("k", id, 1L, "act", id, Instant.EPOCH, null, fingerprint);
    }
}
