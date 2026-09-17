package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.impl.EduSystemServiceImpl;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Batch12: 最后一轮真实分支测试。
 * 1) fetchCaptchaBase64 image/jpeg → mime 分支；2) validateStatusTransition 0→1/0→3；
 * 3) loginAndImport 的 /index 响应变体（204 vs 200 空体 vs 200 有体）用于确认 L486 两侧。
 */
public class ServiceGapBatch12Test {

    private static final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    // ==================== 1. EduSystem — fetchCaptchaBase64 JPEG mime 分支 ====================
    @Test
    void edu_fetchCaptchaBase64_jpegMime() throws Exception {
        java.net.ServerSocket ss = new java.net.ServerSocket(0);
        int port = ss.getLocalPort();
        byte[] jpeg = new byte[]{(byte) 0xFF, 'D', 8, 1, 2, 3};
        Thread t = new Thread(() -> {
            try (java.net.Socket s = ss.accept()) {
                readRequestHeaders(s.getInputStream());
                byte[] resp = ("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: "
                        + jpeg.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8);
                java.io.OutputStream os = s.getOutputStream();
                os.write(resp);
                os.write(jpeg);
                os.flush();
            } catch (Exception ignored) {
            } finally {
                try { ss.close(); } catch (Exception ignored) {}
            }
        });
        t.setDaemon(true);
        t.start();
        EduSystemServiceImpl svc = new EduSystemServiceImpl(new EduSystemProperties(),
                mock(CourseImportService.class), mock(StringRedisTemplate.class),
                new com.fasterxml.jackson.databind.ObjectMapper());
        okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(5))
                .readTimeout(java.time.Duration.ofSeconds(5)).build();
        Method m = EduSystemServiceImpl.class.getDeclaredMethod("fetchCaptchaBase64", okhttp3.OkHttpClient.class, String.class);
        m.setAccessible(true);
        String data = (String) m.invoke(svc, client, "http://127.0.0.1:" + port + "/captcha");
        assertNotNull(data);
        assertTrue(data.startsWith("data:image/jpeg;base64,"));
        t.join(5000);
    }

    // ==================== 2. SecondhandServiceImpl — 状态机 0→1 与 0→3 ====================
    @Test
    void secondhand_validateStatusTransition_onSaleToOthers() throws Exception {
        SecondhandServiceImpl svc = new SecondhandServiceImpl(
                mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.payment.service.WalletService.class),
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class),
                mock(com.feige.service.domain.payment.service.PaymentService.class),
                mock(com.feige.service.domain.social.service.WeChatSubscribeService.class),
                mock(com.feige.service.domain.content.service.BlockRecordService.class),
                mock(com.feige.service.domain.content.service.InformService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        Method m = SecondhandServiceImpl.class.getDeclaredMethod("validateStatusTransition", int.class, int.class);
        m.setAccessible(true);
        m.invoke(svc, 0, 1); // ON_SALE -> RESERVED
        m.invoke(svc, 0, 3); // ON_SALE -> CANCELLED
        try {
            m.invoke(svc, 0, 9);
            fail("应抛出非法状态转换");
        } catch (InvocationTargetException e) {
            assertTrue(e.getCause() instanceof BusinessException);
        }
    }

    // ==================== 3. EduSystem — loginAndImport /index 响应体变体 ====================
    private static final class Route {        final String method;
        final String pathPrefix;
        final String statusLine;
        final String contentType;
        final String extraHeaders;
        final byte[] body;
        Route(String method, String pathPrefix, String statusLine, String contentType,
              String extraHeaders, byte[] body) {
            this.method = method;
            this.pathPrefix = pathPrefix;
            this.statusLine = statusLine;
            this.contentType = contentType;
            this.extraHeaders = extraHeaders;
            this.body = body;
        }
    }

    private static Thread serveScripted(java.net.ServerSocket ss, List<Route> routes) {
        Thread t = new Thread(() -> {
            try {
                while (!ss.isClosed()) {
                    try (java.net.Socket s = ss.accept()) {
                        java.io.InputStream in = s.getInputStream();
                        StringBuilder reqLine = new StringBuilder();
                        int b;
                        while ((b = in.read()) != -1 && b != '\n') {
                            if (b != '\r') reqLine.append((char) b);
                        }
                        String line = reqLine.toString();
                        readRequestHeaders(in);
                        String method = line.contains(" ") ? line.substring(0, line.indexOf(' ')) : "";
                        String path = line.contains(" ") ? line.substring(line.indexOf(' ') + 1) : "";
                        if (path.contains(" ")) path = path.substring(0, path.indexOf(' '));
                        Route r = null;
                        for (Route cand : routes) {
                            if (cand.method.equalsIgnoreCase(method) && path.startsWith(cand.pathPrefix)) {
                                r = cand;
                                break;
                            }
                        }
                        java.io.OutputStream os = s.getOutputStream();
                        if (r == null) {
                            os.write(("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                    .getBytes(StandardCharsets.UTF_8));
                            os.flush();
                            continue;
                        }
                        StringBuilder head = new StringBuilder(r.statusLine).append("\r\n");
                        if (r.contentType != null) head.append("Content-Type: ").append(r.contentType).append("\r\n");
                        if (r.extraHeaders != null) head.append(r.extraHeaders).append("\r\n");
                        head.append("Content-Length: ").append(r.body == null ? 0 : r.body.length)
                                .append("\r\nConnection: close\r\n\r\n");
                        os.write(head.toString().getBytes(StandardCharsets.UTF_8));
                        if (r.body != null) os.write(r.body);
                        os.flush();
                    } catch (Exception ignored) {
                        break;
                    }
                }
            } finally {
                try { ss.close(); } catch (Exception ignored) {}
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void readRequestHeaders(java.io.InputStream in) throws java.io.IOException {
        int b;
        int blankCount = 0;
        while ((b = in.read()) != -1) {
            if (b == '\r') {
                if (in.read() != '\n') break;
                blankCount++;
                if (blankCount >= 2) break;
            } else {
                blankCount = 0;
            }
        }
    }

    private static void seedSession(String sessionId, String formAction, int port) throws Exception {
        Map<String, Object> m = new HashMap<>();
        m.put("formAction", formAction);
        m.put("execution", "e1");
        m.put("csrftoken", "c1");
        m.put("finalLoginUrl", "http://127.0.0.1:" + port + "/login");
        m.put("serviceBase", "http://127.0.0.1:" + port);
        m.put("inputFields", List.of("username", "password"));
        m.put("rsaHint", false);
        m.put("hasCaptcha", false);
        m.put("createTime", 0L);
        m.put("cookies", List.of());
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(m);
        @SuppressWarnings("unchecked")
        org.springframework.data.redis.core.ValueOperations<String, String> vo =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);
        when(vo.get("edu:session:" + sessionId)).thenReturn(json);
    }

    private static Object newLoginRequest() throws Exception {
        Class<?> reqClass = Class.forName("com.feige.service.domain.course.service.EduSystemService$LoginRequest");
        Object req = reqClass.getDeclaredConstructor().newInstance();
        reqClass.getMethod("setUsername", String.class).invoke(req, "2025001");
        reqClass.getMethod("setPassword", String.class).invoke(req, "pass123");
        reqClass.getMethod("setSessionId", String.class).invoke(req, "sid1");
        reqClass.getMethod("setXnm", String.class).invoke(req, "");
        reqClass.getMethod("setXqm", String.class).invoke(req, "");
        return req;
    }

    private EduSystemServiceImpl newEduSvc() throws Exception {
        // R07-BUG-10: 测试用本地 http 服务模拟教务系统，需显式放行非 HTTPS 明文模式
        EduSystemProperties props = new EduSystemProperties();
        props.setAllowInsecure(true);
        EduSystemServiceImpl svc = new EduSystemServiceImpl(props,
                mock(CourseImportService.class), redis, new com.fasterxml.jackson.databind.ObjectMapper());
        Method init = EduSystemServiceImpl.class.getDeclaredMethod("initClient");
        init.setAccessible(true);
        init.invoke(svc);
        return svc;
    }

    @Test
    void edu_loginAndImport_index204NoContent() throws Exception {
        java.net.ServerSocket ss = new java.net.ServerSocket(0);
        int port = ss.getLocalPort();
        String base = "http://127.0.0.1:" + port;
        List<Route> routes = new ArrayList<>();
        routes.add(new Route("POST", "/xtgl/login_slogin.html", "HTTP/1.1 302 Found",
                null, "Location: " + base + "/index", null));
        routes.add(new Route("GET", "/index", "HTTP/1.1 204 No Content", null, null, null));
        routes.add(new Route("POST", "/kbcx/xskbcx_cxXsKb.html", "HTTP/1.1 200 OK",
                "application/json", null, "[]".getBytes(StandardCharsets.UTF_8)));
        Thread t = serveScripted(ss, routes);
        seedSession("sid1", base + "/xtgl/login_slogin.html", port);
        EduSystemServiceImpl svc = newEduSvc();
        Object req = newLoginRequest();
        BusinessException ex = assertThrows(BusinessException.class, () ->
                svc.loginAndImport((com.feige.service.domain.course.service.EduSystemService.LoginRequest) req, "u1", 1));
        assertTrue(ex.getMessage().contains("未查询到该学期的课程"));
        t.join(8000);
    }

    @Test
    void edu_loginAndImport_index200EmptyBody() throws Exception {
        java.net.ServerSocket ss = new java.net.ServerSocket(0);
        int port = ss.getLocalPort();
        String base = "http://127.0.0.1:" + port;
        List<Route> routes = new ArrayList<>();
        routes.add(new Route("POST", "/xtgl/login_slogin.html", "HTTP/1.1 302 Found",
                null, "Location: " + base + "/index", null));
        routes.add(new Route("GET", "/index", "HTTP/1.1 200 OK",
                "text/html", null, new byte[0])); // 200 空体 → body() 非 null → string() → ""
        routes.add(new Route("POST", "/kbcx/xskbcx_cxXsKb.html", "HTTP/1.1 200 OK",
                "application/json", null, "[]".getBytes(StandardCharsets.UTF_8)));
        Thread t = serveScripted(ss, routes);
        seedSession("sid1", base + "/xtgl/login_slogin.html", port);
        EduSystemServiceImpl svc = newEduSvc();
        Object req = newLoginRequest();
        BusinessException ex = assertThrows(BusinessException.class, () ->
                svc.loginAndImport((com.feige.service.domain.course.service.EduSystemService.LoginRequest) req, "u1", 1));
        assertTrue(ex.getMessage().contains("未查询到该学期的课程"));
        t.join(8000);
    }

    @Test
    void edu_loginAndImport_index304NotModified() throws Exception {
        java.net.ServerSocket ss = new java.net.ServerSocket(0);
        int port = ss.getLocalPort();
        String base = "http://127.0.0.1:" + port;
        List<Route> routes = new ArrayList<>();
        routes.add(new Route("POST", "/xtgl/login_slogin.html", "HTTP/1.1 302 Found",
                null, "Location: " + base + "/index", null));
        routes.add(new Route("GET", "/index", "HTTP/1.1 304 Not Modified", null, null, null));
        routes.add(new Route("POST", "/kbcx/xskbcx_cxXsKb.html", "HTTP/1.1 200 OK",
                "application/json", null, "[]".getBytes(StandardCharsets.UTF_8)));
        Thread t = serveScripted(ss, routes);
        seedSession("sid1", base + "/xtgl/login_slogin.html", port);
        EduSystemServiceImpl svc = newEduSvc();
        Object req = newLoginRequest();
        BusinessException ex = assertThrows(BusinessException.class, () ->
                svc.loginAndImport((com.feige.service.domain.course.service.EduSystemService.LoginRequest) req, "u1", 1));
        assertTrue(ex.getMessage().contains("未查询到该学期的课程"));
        t.join(8000);
    }

    // ==================== 4. SchoolEncryptConfig — 控制字符检测与 legacy 兼容 ====================
    private static com.feige.service.config.SchoolEncryptConfig newSchoolEncryptSvc() throws Exception {
        com.feige.service.config.SchoolEncryptConfig svc = new com.feige.service.config.SchoolEncryptConfig();
        java.lang.reflect.Method init = com.feige.service.config.SchoolEncryptConfig.class.getDeclaredMethod("init");
        init.setAccessible(true);
        ReflectionTestUtils.setField(svc, "aesKey", "0123456789abcdef");
        init.invoke(svc);
        return svc;
    }

    @Test
    void schoolEncrypt_decrypt_cbcControlCharLegacyEcbSuccess() throws Exception {
        com.feige.service.config.SchoolEncryptConfig svc = newSchoolEncryptSvc();
        // 32 字节载荷：CBC 解密结果含 \\u0000，且整包按旧 ECB 解密 PKCS5 填充恰好有效
        // （确定性搜索得到 attempt=122，硬编码固定载荷）→ legacy 非空 → L113 true 侧
        String cipher = "ENC:Ie35ceQQU3iiNoiqjIlYqZvn/fWXV/qnN3teY+8aHE4=";
        String out = svc.decrypt(cipher);
        assertNotNull(out);
        assertNotEquals(cipher, out);
    }

    @Test
    void schoolEncrypt_decrypt_fffdDetectionLegacySucceeds() throws Exception {
        com.feige.service.config.SchoolEncryptConfig svc = newSchoolEncryptSvc();
        // 固定载荷：CBC 解密结果含 U+FFFD（无 NUL）→ L111 FFFD 分支；整包 ECB 填充恰好有效 → legacy 非空
        String cipher = "ENC:AAAAAAAAAAAAAAAAAAAAAM/pDRGx6cuUpV1Z6RmCOwU=";
        String out = svc.decrypt(cipher);
        assertNotNull(out);
        assertNotEquals(cipher, out);
    }

    @Test
    void schoolEncrypt_roundtrip_normalText() throws Exception {
        com.feige.service.config.SchoolEncryptConfig svc = newSchoolEncryptSvc();
        // 正常明文往返：L111 两个条件均 false → L115 直接返回明文
        String enc = svc.encrypt("normal text roundtrip");
        assertEquals("normal text roundtrip", svc.decrypt(enc));
    }

}
