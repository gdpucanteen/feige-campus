package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.EduSystemService;
import com.feige.service.domain.course.service.impl.EduSystemServiceImpl;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.internal.http.RealResponseBody;
import okio.Buffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EduSystemServiceDeepCoverageTest {
    private EduSystemProperties props;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private CourseImportService importer;
    private EduSystemServiceImpl service;
    private HttpServer server;

    @BeforeEach
    void setUp() {
        props = new EduSystemProperties();
        props.setTimeoutSeconds(2);
        // R07-BUG-10修复: 登录地址非 HTTPS 时 CAS 明文模式 fail-fast 拒绝；
        // 本测试用本地 HttpServer (http://127.0.0.1) 模拟教务系统，需显式允许非 HTTPS
        props.setAllowInsecure(true);
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        importer = mock(CourseImportService.class);
        when(redis.opsForValue()).thenReturn(values);
        service = new EduSystemServiceImpl(props, importer, redis, new ObjectMapper());
        ReflectionTestUtils.invokeMethod(service, "initClient");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sessionRoundTripPersistsAndRemovesSerializedContext() {
        Object context = newContext();
        ReflectionTestUtils.invokeMethod(service, "saveSession", "sid", context);
        verify(values).set(eq("edu:session:sid"), anyString(), eq(java.time.Duration.ofSeconds(props.getSessionTtlSeconds())));

        when(values.get("edu:session:sid")).thenReturn("{\"formAction\":\"https://edu/login\",\"execution\":\"e1\",\"inputFields\":[\"username\"],\"hasCaptcha\":true,\"createTime\":12}");
        Object restored = ReflectionTestUtils.invokeMethod(service, "getAndRemoveSession", "sid");
        assertNotNull(restored);
        assertEquals("e1", ReflectionTestUtils.getField(restored, "execution"));
        verify(redis).delete("edu:session:sid");
    }

    @Test
    void sessionReadReturnsNullForBlankMissingAndMalformedValues() {
        assertNull(ReflectionTestUtils.invokeMethod(service, "getAndRemoveSession", " "));
        when(values.get("edu:session:missing")).thenReturn(null);
        assertNull(ReflectionTestUtils.invokeMethod(service, "getAndRemoveSession", "missing"));
        when(values.get("edu:session:bad")).thenReturn("not-json");
        assertNull(ReflectionTestUtils.invokeMethod(service, "getAndRemoveSession", "bad"));
        doThrow(new IllegalStateException("redis down")).when(values).set(anyString(), anyString(), any());
        ReflectionTestUtils.invokeMethod(service, "saveSession", "broken", newContext());
        verify(values).set(eq("edu:session:broken"), anyString(), any());
    }

    @Test
    void captchaFlowParsesLoginFormAndPersistsSessionWithoutCaptcha() {
        startServer("<html><form action='/cas/login'><input name='username'><input name='execution' value='e1'></form></html>", 200);
        props.setLoginUrl(url("/login"));
        EduSystemService.CaptchaResult result = service.getCaptcha();
        assertTrue(result.getSessionId().length() >= 20);
        assertFalse(result.isHasCaptcha());
        assertEquals(url("/cas/login"), result.getFormAction());
        assertTrue(result.isHasExecution());
        verify(values).set(startsWith("edu:session:"), contains("formAction"), any());
    }

    @Test
    void captchaFlowDownloadsImageAndUsesPngDataUrl() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/login", exchange -> respond(exchange, 200,
                "<form action='/login'><input name='username'><img id='captchaImg' src='/captcha.png'></form>", "text/html"));
        server.createContext("/captcha.png", exchange -> respond(exchange, 200, "PNG", "image/png"));
        server.start();
        props.setLoginUrl(url("/login"));
        EduSystemService.CaptchaResult result = service.getCaptcha();
        assertTrue(result.isHasCaptcha());
        assertEquals("data:image/png;base64,UE5H", result.getCaptchaBase64());
        assertTrue(result.getInputFields().contains("username"));
    }

    @Test
    void captchaFlowRejectsOversizedImageWithoutFailingLoginPageRequest() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/login", exchange -> respond(exchange, 200,
                "<form action='/login'><img id='captchaImg' src='/captcha-large.png'></form>", "text/html"));
        server.createContext("/captcha-large.png", exchange -> {
            byte[] bytes = new byte[512 * 1024 + 1];
            exchange.getResponseHeaders().set("Content-Type", "image/jpeg");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        props.setLoginUrl(url("/login"));

        EduSystemService.CaptchaResult result = service.getCaptcha();

        assertTrue(result.isHasCaptcha());
        assertNull(result.getCaptchaBase64());
        verify(values).set(startsWith("edu:session:"), anyString(), any());
    }

    @Test
    void captchaFlowKeepsSessionWhenCaptchaEndpointFails() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/login", exchange -> respond(exchange, 200,
                "<form action='/login'><img id='captchaImg' src='/captcha-down.png'></form>", "text/html"));
        server.createContext("/captcha-down.png", exchange -> respond(exchange, 503, "down", "text/plain"));
        server.start();
        props.setLoginUrl(url("/login"));

        EduSystemService.CaptchaResult result = service.getCaptcha();

        assertTrue(result.isHasCaptcha());
        assertNull(result.getCaptchaBase64());
        verify(values).set(startsWith("edu:session:"), anyString(), any());
    }

    @Test
    void captchaFlowReturnsServiceUnavailableForRemoteFailure() {
        startServer("unavailable", 503);
        props.setLoginUrl(url("/login"));
        assertThrows(com.feige.common.exception.BusinessException.class, service::getCaptcha);
        verifyNoInteractions(values);
    }

    @Test
    void noneModeLoginFormContainsCasFieldsAndOptionalCaptcha() {
        // R07-BUG-10: 默认非 HTTPS 明文会被阻断（fail-fast），此处显式放行以覆盖 CAS 表单字段分支
        props.setAllowInsecure(true);
        Object ctx = newContext();
        ReflectionTestUtils.setField(ctx, "formAction", "http://edu/login");
        ReflectionTestUtils.setField(ctx, "execution", "e1");
        ReflectionTestUtils.setField(ctx, "hasCaptcha", true);
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("student");
        req.setPassword("secret");
        req.setCaptcha("AB12");
        FormBody body = ReflectionTestUtils.invokeMethod(service, "buildLoginForm", req, ctx, new OkHttpClient());
        assertEquals("student", formValue(body, "username"));
        assertEquals("secret", formValue(body, "password"));
        assertEquals("submit", formValue(body, "_eventId"));
        assertEquals("e1", formValue(body, "execution"));
        assertEquals("AB12", formValue(body, "captcha"));
    }

    @Test
    void rsaModeBuildsEncryptedPasswordUsingPublicKeyEndpoint() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        KeyPair pair = generator.generateKeyPair();
        java.security.interfaces.RSAPublicKey key = (java.security.interfaces.RSAPublicKey) pair.getPublic();
        String modulus = Base64.getEncoder().encodeToString(unsigned(key.getModulus()));
        String exponent = Base64.getEncoder().encodeToString(unsigned(key.getPublicExponent()));
        startServer("{\"modulus\":\"" + modulus + "\",\"exponent\":\"" + exponent + "\"}", 200);
        props.setPasswordEncryptMode("rsa-zhengfang");
        props.setPublicKeyPath("/public-key");
        Object ctx = newContext();
        ReflectionTestUtils.setField(ctx, "serviceBase", baseUrl());
        ReflectionTestUtils.setField(ctx, "csrftoken", "csrf");
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("student");
        req.setPassword("secret");
        FormBody body = ReflectionTestUtils.invokeMethod(service, "buildLoginForm", req, ctx, new OkHttpClient());
        assertEquals("student", formValue(body, "yhm"));
        assertNotEquals("secret", formValue(body, "mm"));
        assertEquals("csrf", formValue(body, "csrftoken"));
    }

    @Test
    void publicKeyEndpointRejectsBadResponseAndTracksActiveSessions() {
        startServer("{\"unexpected\":true}", 200);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "fetchPublicKey", new OkHttpClient(), baseUrl()));
        @SuppressWarnings("unchecked") var cursor = (org.springframework.data.redis.core.Cursor<String>) mock(org.springframework.data.redis.core.Cursor.class);
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(true, false);
        service.logActiveSessionCount();
        verify(cursor).close();
    }

    @Test
    void expiredLoginSessionIsRejectedBeforeNetwork() {
        props.setLoginUrl("http://127.0.0.1:1/unreachable");
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("student");
        req.setPassword("secret");
        req.setSessionId("expired");
        when(values.get("edu:session:expired")).thenReturn(null);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.loginAndImport(req, "u1", 1));
    }

    @Test
    void courseParsingAndLoginDiagnosticsCoverValidFallbackAndErrorBranches() {
        String json = "{\"kbList\":[" +
                "{\"kcmc\":\"Math\",\"xm\":\"Prof\",\"cdmc\":\"Room 1\",\"kcxzmc\":\"Required\",\"xqj\":\"1\",\"jcd\":\"1-2节\",\"zcd\":\"1-16周\",\"jxbmc\":\"A\"}," +
                "{\"xm\":\"ignored\",\"jcd\":\"bad\",\"zcd\":\"bad\"}]}";
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> courses = ReflectionTestUtils.invokeMethod(service, "parseCourses", json);
        assertEquals(1, courses.size());
        assertEquals("Math", courses.get(0).get("courseName"));
        assertEquals(1, courses.get(0).get("weekDay"));
        assertEquals(1, courses.get(0).get("sectionStart"));
        assertEquals(2, courses.get(0).get("sectionEnd"));
        assertEquals(1, courses.get(0).get("startWeek"));
        assertEquals(16, courses.get(0).get("endWeek"));
        assertTrue(((List<?>) ReflectionTestUtils.invokeMethod(service, "parseCourses", "{}" )).isEmpty());
        assertTrue(((List<?>) ReflectionTestUtils.invokeMethod(service, "parseCourses", "not-json" )).isEmpty());

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(service, "checkLoginResult",
                "https://edu/index", "Welcome index", false));
        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                ReflectionTestUtils.invokeMethod(service, "checkLoginResult",
                        "https://edu/login", "验证码错误", true));
        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                ReflectionTestUtils.invokeMethod(service, "checkLoginResult",
                        "https://edu/login", "invalid credentials", false));
    }

    @Test
    void helperPoliciesCoverUrlDerivationMaskingAndDefaultParsers() {
        assertEquals("https://edu.example", ReflectionTestUtils.invokeMethod(service, "deriveServiceBase",
                "https://edu.example/xtgl/index"));
        assertEquals("https://edu.example:8443", ReflectionTestUtils.invokeMethod(service, "deriveServiceBase",
                "https://edu.example:8443/home"));
        assertEquals("not a url", ReflectionTestUtils.invokeMethod(service, "deriveServiceBase", "not a url"));
        assertEquals("***", ReflectionTestUtils.invokeMethod(service, "maskPii", "a"));
        assertEquals("20*****", ReflectionTestUtils.invokeMethod(service, "maskPii", "2024001"));
        assertArrayEquals(new int[]{1, 1}, (int[]) ReflectionTestUtils.invokeMethod(service, "parseSection", ""));
        assertArrayEquals(new int[]{3, 5}, (int[]) ReflectionTestUtils.invokeMethod(service, "parseSection", "第3-5节"));
        assertArrayEquals(new int[]{4, 4}, (int[]) ReflectionTestUtils.invokeMethod(service, "parseSection", "第4节"));
        assertArrayEquals(new int[]{1, 20}, (int[]) ReflectionTestUtils.invokeMethod(service, "parseWeeks", ""));
        assertArrayEquals(new int[]{2, 14}, (int[]) ReflectionTestUtils.invokeMethod(service, "parseWeeks", "2-14周"));
        assertNull(ReflectionTestUtils.invokeMethod(service, "parseIntSafe", "abc"));
        assertTrue(Set.of("1", "2").contains(ReflectionTestUtils.invokeMethod(service, "defaultXqm")));
    }

    @Test
    void courseEndpointReturnsBodyAndRejectsUnavailableResponses() {
        startServer("{\"kbList\":[]}", 200);
        props.setCourseApiPath("/course");
        String body = ReflectionTestUtils.invokeMethod(service, "fetchCourseTable", new OkHttpClient(), baseUrl(), "2024", "1");
        assertTrue(body.contains("kbList"));

        server.stop(0);
        startServer("down", 503);
        assertThrows(com.feige.common.exception.BusinessException.class, () ->
                ReflectionTestUtils.invokeMethod(service, "fetchCourseTable", new OkHttpClient(), baseUrl(), "2024", "1"));
    }

    @Test
    void loginAndImportPostsSessionFormFetchesCoursesAndDelegatesImport() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/login", exchange -> respond(exchange, 200,
                    "<html><form action='/submit'><input name='username'><input name='execution' value='e1'></form></html>", "text/html"));
            server.createContext("/submit", exchange -> respond(exchange, 200, "Welcome home", "text/html"));
            server.createContext("/course", exchange -> respond(exchange, 200,
                    "{\"kbList\":[{\"kcmc\":\"Algorithms\",\"xm\":\"Teacher\",\"xqj\":\"2\",\"jcd\":\"3-4\",\"zcd\":\"1-16\"}]}",
                    "application/json"));
            server.start();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        props.setLoginUrl(url("/login"));
        props.setCourseApiPath("/course");

        EduSystemService.CaptchaResult captcha = service.getCaptcha();
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(values).set(keyCaptor.capture(), jsonCaptor.capture(), any());
        when(values.get(keyCaptor.getValue())).thenReturn(jsonCaptor.getValue());
        when(importer.getUserCourses("u1")).thenReturn(List.of(Map.of("courseName", "Algorithms")));

        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setSessionId(captcha.getSessionId());
        req.setUsername("student");
        req.setPassword("secret");
        req.setXnm("2025-2026");
        req.setXqm("1");

        List<Map<String, Object>> imported = service.loginAndImport(req, "u1", 7);

        assertEquals(List.of(Map.of("courseName", "Algorithms")), imported);
        verify(importer).importFromJson(contains("Algorithms"), eq("u1"), eq(7));
        verify(redis).delete(keyCaptor.getValue());
    }

    private Object newContext() {
        try {
            Class<?> type = Class.forName(EduSystemServiceImpl.class.getName() + "$LoginContext");
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void startServer(String body, int status) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> respond(exchange, status, body, "application/json"));
            server.createContext("/public-key", exchange -> respond(exchange, status, body, "application/json"));
            server.createContext("/login", exchange -> respond(exchange, status, body, "text/html"));
            server.start();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body, String contentType) throws IOException {
        byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String url(String path) {
        return baseUrl() + path;
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        return bytes.length > 1 && bytes[0] == 0 ? java.util.Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
    }

    private static String formValue(FormBody body, String name) {
        for (int i = 0; i < body.size(); i++) {
            if (body.name(i).equals(name)) {
                return body.value(i);
            }
        }
        return null;
    }
}
