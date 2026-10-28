package com.feige.v2.kernel.text;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PhoneMaskTest {

    @Test
    void mask_nullOrEmpty_returnsNull() {
        assertThat(PhoneMask.mask(null)).isNull();
        assertThat(PhoneMask.mask("")).isNull();
    }

    @Test
    void mask_11DigitMobile_reservesFirst3AndLast4() {
        assertThat(PhoneMask.mask("13812345678")).isEqualTo("138****5678");
    }

    @Test
    void mask_longerThan11_reservesFirst3AndLast2() {
        assertThat(PhoneMask.mask("8613812345678")).isEqualTo("861****78");
    }

    @Test
    void mask_shortNumber_fullMask() {
        assertThat(PhoneMask.mask("12345")).isEqualTo("***");
        assertThat(PhoneMask.mask("123456")).isEqualTo("123****56");
    }
}
