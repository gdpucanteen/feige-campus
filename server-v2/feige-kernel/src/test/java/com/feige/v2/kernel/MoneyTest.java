package com.feige.v2.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void addsAndComparesInMinorUnits() {
        Money a = Money.ofCnyMinor(12_99);
        Money b = Money.ofCnyMinor(7_01);
        assertThat(a.add(b)).isEqualTo(Money.ofCnyMinor(20_00));
        assertThat(a).isLessThan(b.add(Money.ofCnyMinor(6_00)));
        assertThat(a.decimal()).isEqualByComparingTo("12.99");
    }

    @Test
    void rejectsMixedCurrencyArithmetic() {
        assertThatThrownBy(() -> Money.ofCnyMinor(100).add(Money.ofMinor(100, "USD")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("币种不一致");
    }

    @Test
    void rejectsNegativeResultOnPlainSubtract() {
        assertThatThrownBy(() -> Money.ofCnyMinor(100).subtract(Money.ofCnyMinor(101)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("余额不足");
        assertThat(Money.ofCnyMinor(100).subtractOrNegative(Money.ofCnyMinor(101)))
                .isEqualTo(Money.ofCnyMinor(-1));
    }

    @Test
    void detectsLongOverflow() {
        assertThatThrownBy(() -> Money.ofCnyMinor(Long.MAX_VALUE).add(Money.ofCnyMinor(1)))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.ofCnyMinor(Long.MAX_VALUE).multiply(2))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.ofDecimal(new BigDecimal("1".repeat(20)), Money.CNY))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void roundsDecimalInputToMinorUnits() {
        // 对外金额一律 HALF_UP 到分，与微信/天阙渠道口径一致
        assertThat(Money.parseDecimal("0.004", Money.CNY)).isEqualTo(Money.ofCnyMinor(0));
        assertThat(Money.parseDecimal("0.005", Money.CNY)).isEqualTo(Money.ofCnyMinor(1));
        assertThat(Money.parseDecimal("12.345", Money.CNY)).isEqualTo(Money.ofCnyMinor(12_35));
    }

    @Test
    void splitsWithoutLosingRemainder() {
        Money[] parts = Money.ofCnyMinor(100).split(3);
        assertThat(parts).hasSize(3);
        assertThat(parts[0]).isEqualTo(Money.ofCnyMinor(34));
        assertThat(parts[1]).isEqualTo(Money.ofCnyMinor(33));
        assertThat(parts[0].add(parts[1]).add(parts[2])).isEqualTo(Money.ofCnyMinor(100));
        assertThatThrownBy(() -> Money.ofCnyMinor(100).split(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesCurrencyFormat() {
        assertThatThrownBy(() -> Money.ofMinor(1, "rmb")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.ofMinor(1, "CNYY")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.ofMinor(1, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void negationKeepsCurrencyAndSign() {
        Money ledgerSide = Money.ofCnyMinor(500).negate();
        assertThat(ledgerSide.isNegative()).isTrue();
        assertThat(ledgerSide.add(Money.ofCnyMinor(500))).isEqualTo(Money.ZERO_CNY);
    }
}
