package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.user.service.MinorProtectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MinorProtectionServiceTest {
    @Mock private BbsConfigService config;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    private MinorProtectionService service;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(values);
        service = new MinorProtectionService(config, redis);
    }

    @Test
    void modeAndMinorFlagRespectConfiguration() {
        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("true", "1", "false", null);
        assertTrue(service.isMinorModeEnabled());
        assertTrue(service.isMinorModeEnabled());
        assertFalse(service.isMinorModeEnabled());
        assertFalse(service.isMinorModeEnabled());

        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("true");
        when(config.getConfigValue("minor_user:u1", null)).thenReturn("1");
        assertTrue(service.isMinor("u1"));
        when(config.getConfigValue("minor_user:u1", null)).thenReturn("0");
        assertFalse(service.isMinor("u1"));

        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("false");
        assertFalse(service.isMinor("u1"));
    }

    @Test
    void paymentValidationEnforcesSingleAndDailyLimitsAndRollsBack() {
        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("true");
        when(config.getConfigValue("minor_user:u1", null)).thenReturn("1");
        when(config.getConfigValue("minor_single_payment_limit", null)).thenReturn("100");
        assertThrows(BusinessException.class, () -> service.validatePayment("u1", 101));

        when(config.getConfigValue("minor_single_payment_limit", null)).thenReturn("");
        when(config.getConfigValue("minor_daily_payment_limit", null)).thenReturn("250");
        when(values.increment(anyString(), eq(200L))).thenReturn(200L);
        service.validatePayment("u1", 200);
        verify(redis).expire(anyString(), any());

        when(values.increment(anyString(), eq(100L))).thenReturn(300L);
        assertThrows(BusinessException.class, () -> service.validatePayment("u1", 100));
        verify(values).increment(anyString(), eq(-100L));

        when(values.increment(anyString(), eq(50L))).thenThrow(new RuntimeException("redis down"));
        service.validatePayment("u1", 50);

        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("false");
        service.validatePayment("u1", 10000);
    }

    @Test
    void contentFilterAndModeSummaryUseDefaultsAndParsedValues() {
        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("true");
        when(config.getConfigValue("minor_user:u1", null)).thenReturn("1");
        when(config.getConfigValue("minor_content_filter_level", null)).thenReturn("2");
        assertEquals(2, service.getContentFilterLevel("u1"));
        when(config.getConfigValue("minor_content_filter_level", null)).thenReturn("bad");
        assertEquals(1, service.getContentFilterLevel("u1"));
        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("false");
        assertEquals(0, service.getContentFilterLevel("u1"));

        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("1");
        when(config.getConfigValue("minor_single_payment_limit", null)).thenReturn("500");
        when(config.getConfigValue("minor_daily_payment_limit", null)).thenReturn("900");
        when(config.getConfigValue("minor_curfew_start", null)).thenReturn("");
        when(config.getConfigValue("minor_curfew_end", null)).thenReturn(null);
        when(config.getConfigValue("minor_content_filter_level", null)).thenReturn("2");
        Map<String, Object> summary = service.getMinorModeConfig();
        assertEquals(true, summary.get("enabled"));
        assertEquals(500, summary.get("singlePaymentLimit"));
        assertEquals(900, summary.get("dailyPaymentLimit"));
        assertEquals("22:00", summary.get("curfewStart"));
        assertEquals("06:00", summary.get("curfewEnd"));
        assertEquals(2, summary.get("contentFilterLevel"));
    }

    @Test
    void timeRestrictionAndMinorMarkHandleCurfewAndNonMinor() {
        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("true");
        when(config.getConfigValue("minor_user:u1", null)).thenReturn("1");
        LocalTime now = LocalTime.now();
        String start = now.minusMinutes(5).format(DateTimeFormatter.ofPattern("HH:mm"));
        String end = now.plusMinutes(5).format(DateTimeFormatter.ofPattern("HH:mm"));
        when(config.getConfigValue("minor_curfew_start", null)).thenReturn(start);
        when(config.getConfigValue("minor_curfew_end", null)).thenReturn(end);
        assertThrows(BusinessException.class, () -> service.validateTimeRestriction("u1"));

        when(config.getConfigValue("minor_mode_enabled", null)).thenReturn("false");
        service.validateTimeRestriction("u1");

        service.setMinorMark("u1", true);
        service.setMinorMark("u1", false);
        verify(config).saveOrUpdateConfig(eq("minor_user:u1"), eq("1"), eq(null), anyString());
        verify(config).saveOrUpdateConfig(eq("minor_user:u1"), eq("0"), eq(null), anyString());
    }
}
