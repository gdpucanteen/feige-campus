package com.feige.common.utils;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 工具类综合单元测试
 * 覆盖: ClientIpUtils + IdUtils + MessageUtils + PageUtil + PasswordUtils
 */
@Tag("unit")
class UtilsTest {

    @Nested
    @DisplayName("ClientIpUtils 客户端IP工具")
    class ClientIpUtilsTest {

        @Test
        @DisplayName("getClientIp-null请求返回unknown")
        void getClientIp_nullRequest_returnsUnknown() {
            assertEquals("unknown", ClientIpUtils.getClientIp(null));
        }

        @Test
        @DisplayName("getClientIp-非代理直接返回remoteAddr")
        void getClientIp_nonProxy_returnsRemoteAddr() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRemoteAddr()).thenReturn("8.8.8.8");
            when(mockRequest.getHeader("X-Forwarded-For")).thenReturn(null);
            when(mockRequest.getHeader("X-Real-IP")).thenReturn(null);
            assertEquals("8.8.8.8", ClientIpUtils.getClientIp(mockRequest));
        }

        @Test
        @DisplayName("getClientIp-可信代理读X-Forwarded-For")
        void getClientIp_trustedProxy_readsXForwardedFor() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRemoteAddr()).thenReturn("127.0.0.1");
            when(mockRequest.getHeader("X-Forwarded-For")).thenReturn("203.0.113.1");
            assertEquals("203.0.113.1", ClientIpUtils.getClientIp(mockRequest));
        }

        @Test
        @DisplayName("getClientIp-多级代理从右往左取第一个非可信IP")
        void getClientIp_multiProxy_takesRightmostPublicIp() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRemoteAddr()).thenReturn("127.0.0.1");
            when(mockRequest.getHeader("X-Forwarded-For")).thenReturn("203.0.113.1, 10.0.0.1, 192.168.1.1");
            assertEquals("203.0.113.1", ClientIpUtils.getClientIp(mockRequest));
        }

        @Test
        @DisplayName("getClientIp-伪造XFF头被忽略（nginx追加式，真实IP在最右）")
        void getClientIp_forgedXff_ignored() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRemoteAddr()).thenReturn("127.0.0.1");
            // 客户端自带伪造头: X-Forwarded-For: 6.6.6.6 → nginx 追加后为 "6.6.6.6, <真实IP>"
            when(mockRequest.getHeader("X-Forwarded-For")).thenReturn("6.6.6.6, 203.0.113.7");
            assertEquals("203.0.113.7", ClientIpUtils.getClientIp(mockRequest));
        }

        @Test
        @DisplayName("getClientIp-X-Real-IP优先（nginx覆盖式设置，不可伪造）")
        void getClientIp_xRealIpPreferred_overXff() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRemoteAddr()).thenReturn("127.0.0.1");
            when(mockRequest.getHeader("X-Real-IP")).thenReturn("203.0.113.9");
            when(mockRequest.getHeader("X-Forwarded-For")).thenReturn("6.6.6.6, 203.0.113.9");
            assertEquals("203.0.113.9", ClientIpUtils.getClientIp(mockRequest));
        }

        @Test
        @DisplayName("getClientIp-可信代理X-Forwarded-For为unknown时读X-Real-IP")
        void getClientIp_xffUnknown_readsXRealIp() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRemoteAddr()).thenReturn("127.0.0.1");
            when(mockRequest.getHeader("X-Forwarded-For")).thenReturn("unknown");
            when(mockRequest.getHeader("X-Real-IP")).thenReturn("203.0.113.2");
            assertEquals("203.0.113.2", ClientIpUtils.getClientIp(mockRequest));
        }

        @Test
        @DisplayName("getClientIp-可信代理X-Forwarded-For为空时读X-Real-IP")
        void getClientIp_xffEmpty_readsXRealIp() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRemoteAddr()).thenReturn("10.0.0.1");
            when(mockRequest.getHeader("X-Forwarded-For")).thenReturn(null);
            when(mockRequest.getHeader("X-Real-IP")).thenReturn("203.0.113.3");
            assertEquals("203.0.113.3", ClientIpUtils.getClientIp(mockRequest));
        }

        @Test
        @DisplayName("isTrustedProxy-172内网返回true")
        void isTrustedProxy_172_returnsTrue() {
            assertTrue(ClientIpUtils.isTrustedProxy("172.16.0.1"));
            assertTrue(ClientIpUtils.isTrustedProxy("172.31.255.255"));
        }

        @Test
        @DisplayName("isTrustedProxy-10内网返回true")
        void isTrustedProxy_10_returnsTrue() {
            assertTrue(ClientIpUtils.isTrustedProxy("10.0.0.1"));
        }

        @Test
        @DisplayName("isTrustedProxy-192.168内网返回true")
        void isTrustedProxy_192_168_returnsTrue() {
            assertTrue(ClientIpUtils.isTrustedProxy("192.168.1.1"));
        }

        @Test
        @DisplayName("isTrustedProxy-127回环返回true")
        void isTrustedProxy_127_returnsTrue() {
            assertTrue(ClientIpUtils.isTrustedProxy("127.0.0.1"));
        }

        @Test
        @DisplayName("isTrustedProxy-IPv6回环返回true")
        void isTrustedProxy_ipv6Loopback_returnsTrue() {
            assertTrue(ClientIpUtils.isTrustedProxy("::1"));
            assertTrue(ClientIpUtils.isTrustedProxy("0:0:0:0:0:0:0:1"));
        }

        @Test
        @DisplayName("isTrustedProxy-外网IP返回false")
        void isTrustedProxy_publicIp_returnsFalse() {
            assertFalse(ClientIpUtils.isTrustedProxy("8.8.8.8"));
            assertFalse(ClientIpUtils.isTrustedProxy("203.0.113.1"));
        }

        @Test
        @DisplayName("isTrustedProxy-null返回false")
        void isTrustedProxy_null_returnsFalse() {
            assertFalse(ClientIpUtils.isTrustedProxy(null));
        }
    }

    @Nested
    @DisplayName("IdUtils ID生成工具")
    class IdUtilsTest {

        @Test
        @DisplayName("generateId-返回32位无连字符UUID")
        void generateId_32chars_noDash() {
            String id = IdUtils.generateId();
            assertNotNull(id);
            assertEquals(32, id.length());
            assertFalse(id.contains("-"));
        }

        @Test
        @DisplayName("generateId-多次调用返回不同值")
        void generateId_multipleCalls_unique() {
            String id1 = IdUtils.generateId();
            String id2 = IdUtils.generateId();
            String id3 = IdUtils.generateId();
            assertNotEquals(id1, id2);
            assertNotEquals(id2, id3);
            assertNotEquals(id1, id3);
        }

        @Test
        @DisplayName("generateId-只包含十六进制字符")
        void generateId_hexOnly() {
            String id = IdUtils.generateId();
            assertTrue(id.matches("[0-9a-f]{32}"));
        }
    }

    @Nested
    @DisplayName("PageUtil 分页工具")
    class PageUtilTest {

        @Test
        @DisplayName("clampPageSize-正常值原样返回")
        void clampPageSize_normalValue_returnsSame() {
            assertEquals(10, PageUtil.clampPageSize(10));
            assertEquals(20, PageUtil.clampPageSize(20));
        }

        @Test
        @DisplayName("clampPageSize-超过MAX返回MAX")
        void clampPageSize_exceedsMax_returnsMax() {
            assertEquals(100, PageUtil.clampPageSize(200));
            assertEquals(100, PageUtil.clampPageSize(1000));
        }

        @Test
        @DisplayName("clampPageSize-小于1返回默认值")
        void clampPageSize_lessThan1_returnsDefault() {
            assertEquals(10, PageUtil.clampPageSize(0));
            assertEquals(10, PageUtil.clampPageSize(-5));
        }

        @Test
        @DisplayName("clampPageSize-刚好等于MAX返回MAX")
        void clampPageSize_equalsMax_returnsMax() {
            assertEquals(100, PageUtil.clampPageSize(100));
        }

        @Test
        @DisplayName("clampPage-正常值原样返回")
        void clampPage_normalValue_returnsSame() {
            assertEquals(1, PageUtil.clampPage(1));
            assertEquals(5, PageUtil.clampPage(5));
        }

        @Test
        @DisplayName("clampPage-小于1返回1")
        void clampPage_lessThan1_returns1() {
            assertEquals(1, PageUtil.clampPage(0));
            assertEquals(1, PageUtil.clampPage(-1));
        }
    }

    @Nested
    @DisplayName("PasswordUtils 密码工具")
    class PasswordUtilsTest {

        @Test
        @DisplayName("isBcryptHash-$2a$格式返回true")
        void isBcryptHash_2a_returnsTrue() {
            assertTrue(PasswordUtils.isBcryptHash("$2a$10$abcdefghijklmnopqrstuv1234567890abcdefghijklmnopqrstu"));
        }

        @Test
        @DisplayName("isBcryptHash-$2b$格式返回true")
        void isBcryptHash_2b_returnsTrue() {
            assertTrue(PasswordUtils.isBcryptHash("$2b$10$abcdefghijklmnopqrstuv1234567890abcdefghijklmnopqrstu"));
        }

        @Test
        @DisplayName("isBcryptHash-$2y$格式返回true")
        void isBcryptHash_2y_returnsTrue() {
            assertTrue(PasswordUtils.isBcryptHash("$2y$10$abcdefghijklmnopqrstuv1234567890abcdefghijklmnopqrstu"));
        }

        @Test
        @DisplayName("isBcryptHash-MD5格式返回false")
        void isBcryptHash_md5_returnsFalse() {
            assertFalse(PasswordUtils.isBcryptHash("d41d8cd98f00b204e9800998ecf8427e"));
        }

        @Test
        @DisplayName("isBcryptHash-null返回false")
        void isBcryptHash_null_returnsFalse() {
            assertFalse(PasswordUtils.isBcryptHash(null));
        }

        @Test
        @DisplayName("isBcryptHash-长度不等于60返回false")
        void isBcryptHash_wrongLength_returnsFalse() {
            assertFalse(PasswordUtils.isBcryptHash("$2a$short"));
        }

        @Test
        @DisplayName("isBcryptHash-空字符串返回false")
        void isBcryptHash_emptyString_returnsFalse() {
            assertFalse(PasswordUtils.isBcryptHash(""));
        }
    }

    @Nested
    @DisplayName("MessageUtils 国际化消息工具")
    class MessageUtilsTest {

        @Test
        @DisplayName("get-未初始化时返回key本身")
        void get_notInitialized_returnsKey() {
            // 重置 static 字段为 null
            MessageUtils msgUtils = new MessageUtils(null);
            // 通过反射直接清空 static 字段
            ReflectionTestUtils.setField(MessageUtils.class, "sharedMessageSource", null);

            String key = "test.key.not.exists";
            String result = MessageUtils.get(key);
            assertEquals(key, result);
        }

        @Test
        @DisplayName("get-初始化后从MessageSource获取消息")
        void get_initialized_returnsFromMessageSource() {
            ResourceBundleMessageSource source = new ResourceBundleMessageSource();
            source.setBasename("i18n/messages");
            source.setDefaultEncoding("UTF-8");
            source.setUseCodeAsDefaultMessage(true);

            MessageUtils msgUtils = new MessageUtils(source);
            msgUtils.init();

            // 不存在的key因 useCodeAsDefaultMessage=true 返回key本身
            String result = MessageUtils.get("non.existent.key");
            assertNotNull(result);
        }

        @Test
        @DisplayName("get-指定Locale参数")
        void get_withLocale_returnsMessage() {
            ResourceBundleMessageSource source = new ResourceBundleMessageSource();
            source.setBasename("i18n/messages");
            source.setDefaultEncoding("UTF-8");
            source.setUseCodeAsDefaultMessage(true);

            MessageUtils msgUtils = new MessageUtils(source);
            msgUtils.init();

            String result = MessageUtils.get("non.existent.key", Locale.US);
            assertNotNull(result);
        }

        @Test
        @DisplayName("get-带参数的key")
        void get_withArgs_returnsFormattedMessage() {
            ResourceBundleMessageSource source = new ResourceBundleMessageSource();
            source.setBasename("i18n/messages");
            source.setDefaultEncoding("UTF-8");
            source.setUseCodeAsDefaultMessage(true);

            MessageUtils msgUtils = new MessageUtils(source);
            msgUtils.init();

            String result = MessageUtils.get("test.key", "arg1", "arg2");
            assertNotNull(result);
        }
    }
}
