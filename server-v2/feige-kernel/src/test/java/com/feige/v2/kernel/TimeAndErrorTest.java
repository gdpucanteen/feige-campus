package com.feige.v2.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.Test;

class TimeAndErrorTest {

    @Test
    void mutableClockDrivesDomainTime() {
        TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(Instant.parse("2026-09-18T10:00:00Z"));
        assertThat(clock.nowEpochSecond()).isEqualTo(Instant.parse("2026-09-18T10:00:00Z").getEpochSecond());
        clock.advance(Duration.ofMinutes(15));
        assertThat(clock.isAfter(Instant.parse("2026-09-18T10:10:00Z"))).isTrue();
        clock.set(Instant.parse("2026-09-18T09:00:00Z"));
        assertThat(clock.isAfter(Instant.parse("2026-09-18T10:10:00Z"))).isFalse();
    }

    @Test
    void errorCodesAreStableWithinTheirRange() {
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(code.number()).as("错误码 %s 编号", code.name()).isPositive();
            assertThat(code.httpStatus()).as("错误码 %s HTTP 状态", code.name()).isBetween(200, 599);
            assertThat(code.message()).as("错误码 %s 文案", code.name()).isNotBlank();
            assertThat(code.code()).isEqualTo(code.name());
        }
        assertThat(ErrorCode.STUDENT_VERIFICATION_REQUIRED.httpStatus()).isEqualTo(403);
        assertThat(ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.retryable()).isTrue();
        assertThat(ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID.retryable()).isFalse();
        assertThat(ErrorCode.CLIENT_UPGRADE_REQUIRED.httpStatus()).isEqualTo(426);
    }

    @Test
    void exceptionCarriesErrorCodeAndDetail() {
        V2Exception ex = ErrorCode.LEDGER_IMBALANCE.of("借 100 分 / 贷 99 分");
        assertThat(ex.errorCode()).isEqualTo(ErrorCode.LEDGER_IMBALANCE);
        assertThat(ex.httpStatus()).isEqualTo(500);
        assertThat(ex.detail()).contains("借");
        assertThat(ex).hasMessage("借 100 分 / 贷 99 分");
    }
}
