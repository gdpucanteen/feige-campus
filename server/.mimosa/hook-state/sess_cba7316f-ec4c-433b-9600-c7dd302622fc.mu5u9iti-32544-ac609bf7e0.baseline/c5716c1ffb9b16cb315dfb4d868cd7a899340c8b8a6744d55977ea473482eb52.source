package com.feige.common;

import com.fasterxml.jackson.core.JsonGenerator;
import com.feige.common.config.ImageUrlSerializer;
import com.feige.common.exception.BusinessException;
import com.feige.common.exception.GlobalExceptionHandler;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.SecurityUtils;
import com.feige.common.security.TotpUtils;
import com.feige.common.utils.MessageUtils;
import com.feige.common.utils.SnowflakeIdGenerator;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.beans.TypeMismatchException;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 补充覆盖 topup：JwtUtils.postConstruct / TotpUtils.base32Encode 补齐 /
 * Snowflake 同毫秒序列回绕 / resolveI18nMessage 全分支 / SecurityUtils 生产密钥校验 /
 * MessageUtils 已注入路径 / ImageUrlSerializer CDN 替换命中
 */
class CommonCoverageTopupTest {

    @AfterEach
    void resetStatics() {
        ReflectionTestUtils.setField(SecurityUtils.class, "environment", null);
        ReflectionTestUtils.setField(MessageUtils.class, "sharedMessageSource", null);
        ReflectionTestUtils.setField(ImageUrlSerializer.class, "sharedCdnMapping", new HashMap<>());
    }

    // ---------- JwtUtils ----------

    @Test
    void jwtUtils_postConstruct_logsInit() throws Exception {
        JwtUtils jwt = new JwtUtils(
                "test-access-secret-key-1234567890",
                "test-refresh-secret-key-different-0987654321",
                1800, 604800, "feige-campus", "feige-api");
        Method m = JwtUtils.class.getDeclaredMethod("postConstruct");
        m.setAccessible(true);
        m.invoke(jwt); // should not throw
    }

    @Test
    void jwtUtils_shortSecret_throws() {
        assertThrows(IllegalStateException.class, () ->
                new JwtUtils("short", "test-refresh-secret-key-different-0987654321", 1, 1, "i", "a"));
        assertThrows(IllegalStateException.class, () ->
                new JwtUtils("test-access-secret-key-1234567890", null, 1, 1, "i", "a"));
        assertThrows(IllegalStateException.class, () ->
                new JwtUtils("", "test-refresh-secret-key-different-0987654321", 1, 1, "i", "a"));
    }

    // ---------- TotpUtils ----------

    @Test
    void totp_base32Encode_paddingAndBoundaryLengths() throws Exception {
        TotpUtils totp = new TotpUtils(mock(StringRedisTemplate.class));
        Method m = TotpUtils.class.getDeclaredMethod("base32Encode", byte[].class);
        m.setAccessible(true);

        String oneByte = (String) m.invoke(totp, new Object[]{new byte[]{0x41}});
        assertEquals(8, oneByte.length());
        assertTrue(oneByte.endsWith("======"));

        String twentyOne = (String) m.invoke(totp, new Object[]{new byte[21]});
        assertEquals(40, twentyOne.length());

        String empty = (String) m.invoke(totp, new Object[]{new byte[0]});
        assertEquals("", empty);
    }

    // ---------- SnowflakeIdGenerator ----------

    @Test
    void snowflake_manyIdsInSameMillisecond_remainMonotonic() {
        long prev = SnowflakeIdGenerator.nextId();
        for (int i = 0; i < 6000; i++) {
            long id = SnowflakeIdGenerator.nextId();
            assertTrue(id > prev, "id must be strictly increasing");
            prev = id;
        }
        assertNotNull(SnowflakeIdGenerator.nextIdStr());
        assertTrue(SnowflakeIdGenerator.nextIdStr().length() > 0);
    }

    // ---------- GlobalExceptionHandler.resolveI18nMessage 全分支 ----------

    @Test
    void handler_unknownCode_preservesCustomMessage() throws Exception {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        BusinessException ex = new BusinessException(599, "自定义错误");
        Method m = GlobalExceptionHandler.class.getDeclaredMethod("resolveI18nMessage", BusinessException.class);
        m.setAccessible(true);
        assertEquals("自定义错误", m.invoke(handler, ex));
    }

    @Test
    void handler_unknownCodeNullMessage_fallsBackToSystemKey() throws Exception {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        BusinessException ex = new BusinessException(599, null);
        Method m = GlobalExceptionHandler.class.getDeclaredMethod("resolveI18nMessage", BusinessException.class);
        m.setAccessible(true);
        assertEquals("common.system_error", m.invoke(handler, ex));
    }

    @Test
    void handler_systemErrorWithMessage_returnsRawMessage() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRequestURI()).thenReturn("/api/x");
        BusinessException ex = new BusinessException(500, "数据库连接失败");
        ResponseEntity<CommonResult<?>> resp = handler.handleBusinessException(ex, req);
        assertEquals("数据库连接失败", resp.getBody().getMessage());
    }

    @Test
    void handler_systemErrorNullMessage_fallsBackToRetryKey() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRequestURI()).thenReturn("/api/x");
        BusinessException ex = new BusinessException(500, null);
        ResponseEntity<CommonResult<?>> resp = handler.handleBusinessException(ex, req);
        assertEquals("common.system_error_retry", resp.getBody().getMessage());
    }

    @Test
    void handler_typeMismatchHandlers() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        MethodArgumentTypeMismatchException e1 =
                new MethodArgumentTypeMismatchException("abc", Integer.class, "age", null, null);
        CommonResult<?> r1 = handler.handleMethodArgumentTypeMismatch(e1);
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), r1.getCode());

        TypeMismatchException e2 = new TypeMismatchException("abc", Integer.class);
        CommonResult<?> r2 = handler.handleTypeMismatchException(e2);
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), r2.getCode());
    }

    // ---------- MessageUtils 已注入路径 ----------

    @Test
    void messageUtils_withInjectedSource_translates() {
        MessageSource ms = mock(MessageSource.class);
        when(ms.getMessage(anyString(), any(), anyString(), any(Locale.class)))
                .thenReturn("翻译文本");
        ReflectionTestUtils.setField(MessageUtils.class, "sharedMessageSource", ms);

        assertEquals("翻译文本", MessageUtils.get("some.key"));
        assertEquals("翻译文本", MessageUtils.get("some.key", Locale.ENGLISH, "arg"));
    }

    // ---------- SecurityUtils.validateSecret 生产环境分支 ----------

    @Test
    void securityUtils_devSecretInProd_throws() {
        Environment env = mock(Environment.class);
        when(env.getActiveProfiles()).thenReturn(new String[]{"prod"});
        ReflectionTestUtils.setField(SecurityUtils.class, "environment", env);

        assertThrows(IllegalStateException.class,
                () -> SecurityUtils.validateSecret("dev-hmac-secret-do-not-use-in-production", "jwt.access-secret"));
    }

    @Test
    void securityUtils_devSecretNotProd_noThrow() {
        Environment env = mock(Environment.class);
        when(env.getActiveProfiles()).thenReturn(new String[]{"dev"});
        ReflectionTestUtils.setField(SecurityUtils.class, "environment", env);
        assertDoesNotThrow(() ->
                SecurityUtils.validateSecret("dev-hmac-secret-do-not-use-in-production", "jwt.access-secret"));
    }

    // ---------- ImageUrlSerializer CDN 替换命中 ----------

    @Test
    void imageUrlSerializer_replacesOssHostWithCdn() throws Exception {
        Map<String, String> mapping = new HashMap<>();
        mapping.put("https://oss.example.com", "https://cdn.example.com");
        ReflectionTestUtils.setField(ImageUrlSerializer.class, "sharedCdnMapping", mapping);

        ImageUrlSerializer serializer = new ImageUrlSerializer();
        JsonGenerator gen = mock(JsonGenerator.class);
        serializer.serialize("https://oss.example.com/a/b.jpg", gen, null);
        verify(gen).writeString("https://cdn.example.com/a/b.jpg");
    }
}
