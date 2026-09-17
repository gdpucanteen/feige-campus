package com.feige.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TotpUtilsTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final TotpUtils totp = new TotpUtils(redis);

    @Test
    void generateSecret_isBase32AndTwentyBytes() {
        String secret = totp.generateSecret();

        assertEquals(32, secret.length());
        assertTrue(secret.matches("[A-Z2-7]+=*"));
        assertEquals(0, secret.length() % 8);
    }

    @Test
    void generateOtpAuthUrl_containsConfiguredAccountAndParameters() {
        String url = totp.generateOtpAuthUrl("JBSWY3DPEHPK3PXP", "admin", "Feige Campus");

        assertEquals("otpauth://totp/Feige Campus:admin?secret=JBSWY3DPEHPK3PXP&issuer=Feige Campus&algorithm=SHA1&digits=6&period=30", url);
    }

    @Test
    void generateCode_matchesRfc6238TestVector() throws Exception {
        String rfcSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

        assertEquals("287082", generateCode(rfcSecret, 59 / 30));
        assertEquals("081804", generateCode(rfcSecret, 1111111109L / 30));
    }

    @Test
    void verifyCode_rejectsNullMalformedAndReplayCode() throws Exception {
        assertFalse(totp.verifyCode(null, "123456"));
        assertFalse(totp.verifyCode("JBSWY3DPEHPK3PXP", null));
        assertFalse(totp.verifyCode("JBSWY3DPEHPK3PXP", "12345"));

        long currentWindow = System.currentTimeMillis() / 1000 / 30;
        String code = generateCode("JBSWY3DPEHPK3PXP", currentWindow);
        // BUG-5修复: setIfAbsent 原子占位失败（key 已存在）即视为重放
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class))).thenReturn(false);
        assertFalse(totp.verifyCode("JBSWY3DPEHPK3PXP", code));
    }

    @Test
    void verifyCode_acceptsCurrentWindowAndMarksCodeForReplayProtection() throws Exception {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        long currentWindow = System.currentTimeMillis() / 1000 / 30;
        String code = generateCode("JBSWY3DPEHPK3PXP", currentWindow);

        assertTrue(totp.verifyCode("JBSWY3DPEHPK3PXP", code));
        // BUG-5修复: TTL=90s（TOTP_PERIOD*3），原子 setIfAbsent 占位
        verify(values).setIfAbsent("totp:used:JBSWY3DPEHPK3PXP:" + currentWindow, "1", 90L, TimeUnit.SECONDS);
    }

    @Test
    void verifyCode_acceptsAdjacentTimeWindow() throws Exception {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        long currentWindow = System.currentTimeMillis() / 1000 / 30;
        String code = generateCode("JBSWY3DPEHPK3PXP", currentWindow - 1);

        assertTrue(totp.verifyCode("JBSWY3DPEHPK3PXP", code));
        verify(values).setIfAbsent("totp:used:JBSWY3DPEHPK3PXP:" + (currentWindow - 1), "1", 90L, TimeUnit.SECONDS);
    }

    @Test
    void verifyCode_invalidBase32ReturnsFalse() {
        assertFalse(totp.verifyCode("!!!", "123456"));
    }

    private String generateCode(String secret, long window) throws Exception {
        Method method = TotpUtils.class.getDeclaredMethod("generateCode", String.class, long.class);
        method.setAccessible(true);
        return (String) method.invoke(totp, secret, window);
    }
}
