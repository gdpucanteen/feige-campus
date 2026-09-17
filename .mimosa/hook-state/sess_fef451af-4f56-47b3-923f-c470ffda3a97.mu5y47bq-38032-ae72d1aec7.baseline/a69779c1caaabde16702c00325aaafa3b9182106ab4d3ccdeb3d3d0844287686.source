package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.impl.EduSystemServiceImpl;
import com.feige.service.domain.course.util.ZhengfangRsaEncryptor;
import com.feige.service.domain.user.service.MinorProtectionService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Batch13: 全量后剩余真实可达分支。
 * 1) ZhengfangRsaEncryptor 真实 RSA 失败 → 包装为 IllegalStateException（L62-63）；
 * 2) MinorProtectionService 跨午夜时段分支（L141）；
 * 3) EduSystem fetchCaptchaBase64 真实网络失败（L321-322）。
 */
public class ServiceGapBatch13Test {

    private static final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    // ==================== 1. ZhengfangRsaEncryptor — 真实 RSA 密钥失败 ====================
    @Test
    void zhengfang_encrypt_rsaFailureWrapped() {
        // 64 位 modulus 远小于 RSA 最低要求 → KeyFactory.generatePublic 抛 InvalidKeySpecException
        // → 被 catch (Exception e) 包装为 IllegalStateException（真实异常路径）
        byte[] tinyModulus = new byte[8]; // 64-bit
        java.util.Random rnd = new java.util.Random(42);
        rnd.nextBytes(tinyModulus);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                ZhengfangRsaEncryptor.encrypt("password",
                        Base64.getEncoder().encodeToString(tinyModulus),
                        Base64.getEncoder().encodeToString(new byte[]{1, 0, 1})));
        assertTrue(ex.getMessage().contains("RSA 加密失败"));
    }

    // ==================== 2. MinorProtectionService — 跨午夜时段分支 ====================
    private MinorProtectionService newMinorSvc(BbsConfigService cfg) {
        return new MinorProtectionService(cfg, redis);
    }

    @Test
    void minorProtection_validateTimeRestriction_midnightCrossing() throws Exception {
        BbsConfigService cfg = mock(BbsConfigService.class);
        when(cfg.getConfigValue("minor_mode_enabled", null)).thenReturn("1");
        when(cfg.getConfigValue("minor_user:u1", null)).thenReturn("1");
        when(cfg.getConfigValue("minor_curfew_start", null)).thenReturn("00:00");
        when(cfg.getConfigValue("minor_curfew_end", null)).thenReturn("00:00");
        MinorProtectionService svc = newMinorSvc(cfg);
        // start.isBefore(end) == false → 跨午夜分支：!now.isBefore(00:00) 恒 true → 禁用
        BusinessException ex = assertThrows(BusinessException.class, () -> svc.validateTimeRestriction("u1"));
        assertTrue(ex.getMessage().contains("禁用时段"));
    }

    // ==================== 3. EduSystem — fetchCaptchaBase64 网络失败 ====================
    @Test
    void edu_fetchCaptchaBase64_networkFailureReturnsNull() throws Exception {
        java.net.ServerSocket ss = new java.net.ServerSocket(0);
        int port = ss.getLocalPort();
        ss.close(); // 端口随即关闭 → 连接被拒 → IOException → catch → null
        EduSystemServiceImpl svc = new EduSystemServiceImpl(new EduSystemProperties(),
                mock(CourseImportService.class), mock(StringRedisTemplate.class),
                new com.fasterxml.jackson.databind.ObjectMapper());
        okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(5))
                .readTimeout(java.time.Duration.ofSeconds(5)).build();
        Method m = EduSystemServiceImpl.class.getDeclaredMethod("fetchCaptchaBase64",
                okhttp3.OkHttpClient.class, String.class);
        m.setAccessible(true);
        assertNull(m.invoke(svc, client, "http://127.0.0.1:" + port + "/captcha"));
    }
}
