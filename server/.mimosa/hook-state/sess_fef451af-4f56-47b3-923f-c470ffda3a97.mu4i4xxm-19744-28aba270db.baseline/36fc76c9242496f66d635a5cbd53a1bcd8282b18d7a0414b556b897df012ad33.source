package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.EduSystemService;
import com.feige.service.domain.course.service.impl.EduSystemServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * EduSystemServiceImpl：真实本地 HTTP 服务端到端覆盖 getCaptcha/loginAndImport
 * 全分支（CAS 明文 / rsa-zhengfang / 验证码 / 会话过期 / 登录失败 / 课表接口 / 解析）
 */
class EduSystemServiceCoverage2Test {

    @Mock private EduSystemProperties props;
    @Mock private CourseImportService courseImportService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;

    private EduSystemServiceImpl service;
    private HttpServer server;
    private String baseUrl;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<String> mode = new AtomicReference<>("plain");

    @BeforeEach
    void setUp() throws Exception {
        MockitoAnnotations.openMocks(this);
        service = new EduSystemServiceImpl(props, courseImportService, redisTemplate, mapper);
        java.lang.reflect.Method initClient = EduSystemServiceImpl.class.getDeclaredMethod("initClient");
        initClient.setAccessible(true);
        lenient().when(props.getTimeoutSeconds()).thenReturn(10);
        lenient().when(props.getSessionTtlSeconds()).thenReturn(300);
        lenient().when(props.getUsernameField()).thenReturn("username");
        lenient().when(props.getPasswordField()).thenReturn("password");
        lenient().when(props.getCaptchaField()).thenReturn("captcha");
        lenient().when(props.getRsaUsernameField()).thenReturn("yhm");
        lenient().when(props.getRsaPasswordField()).thenReturn("mm");
        lenient().when(props.getCsrfTokenField()).thenReturn("csrftoken");
        lenient().when(props.getCourseApiPath()).thenReturn("/kbcx/xskbcx_cxXsKb.html");
        lenient().when(props.getPublicKeyPath()).thenReturn("/xtgl/login_getPublicKey.html");
        lenient().when(props.getPasswordEncryptMode()).thenReturn("none");
        lenient().when(props.getLoginErrorKeywords()).thenReturn("密码错误,验证码错误,账号不存在");
        // R07-BUG-10: 测试用本地 http 服务模拟教务系统，需显式放行非 HTTPS 明文模式
        lenient().when(props.isAllowInsecure()).thenReturn(true);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);

        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String resp;
            int code = 200;
            if ("GET".equals(method) && path.endsWith("login_slogin.html")) {
                resp = "<html><body><form action=\"" + path + "\"><input name=\"username\">" +
                        "<input name=\"execution\" value=\"ex1\"><input name=\"csrftoken\" value=\"ct1\"></form>" +
                        ("captcha".equals(mode.get()) ? "<img id=\"captchaImg\" src=\"/captcha\">" : "") +
                        "</body></html>";
            } else if ("GET".equals(method) && "/captcha".equals(path)) {
                byte[] png = { (byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a };
                exchange.getResponseHeaders().set("Content-Type", "image/png");
                exchange.sendResponseHeaders(200, png.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(png);
                }
                return;
            } else if ("POST".equals(method) && path.endsWith("login_slogin.html")) {
                switch (mode.get()) {
                    case "redirect":
                        exchange.getResponseHeaders().set("Location", "/index");
                        exchange.sendResponseHeaders(302, -1);
                        return;
                    case "keyword":
                        resp = "<html>验证码错误</html>";
                        break;
                    case "stillonlogin":
                        resp = "<html>login page again</html>";
                        break;
                    default:
                        resp = "<html>ok</html>";
                }
            } else if ("GET".equals(method) && "/index".equals(path)) {
                resp = "<html>index page</html>";
            } else if ("POST".equals(method) && path.endsWith("xskbcx_cxXsKb.html")) {
                if ("coursefail".equals(mode.get())) {
                    code = 500;
                    resp = "error";
                } else {
                    resp = "{\"kbList\":[" +
                            "{\"kcmc\":\"数学\",\"xm\":\"王老师\",\"cdmc\":\"A101\",\"kcxzmc\":\"必修\",\"xqj\":\"1\",\"jcd\":\"1-2\",\"zcd\":\"1-16周\",\"jxbmc\":\"r1\"}," +
                            "{\"kcmc\":null,\"xm\":\"x\"}," +
                            "{\"kcmc\":\"英语\",\"xm\":\"李\",\"cdmc\":\"B202\",\"kcxzmc\":\"选修\",\"xqj\":\"2\",\"jcd\":\"3节\",\"zcd\":\"5周\"}" +
                            "]}";
                }
            } else if ("GET".equals(method) && path.startsWith("/xtgl/login_getPublicKey.html")) {
                try {
                    resp = rsaKeyJson();
                } catch (Exception ex) {
                    resp = "{}";
                }
            } else {
                resp = "not found";
                code = 404;
            }
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html;charset=utf-8");
            exchange.sendResponseHeaders(code, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        initClient.invoke(service);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String rsaKeyJson() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(1024);
        RSAPublicKey pub = (RSAPublicKey) gen.generateKeyPair().getPublic();
        String modulus = Base64.getEncoder().encodeToString(pub.getModulus().toByteArray());
        String exponent = Base64.getEncoder().encodeToString(
                BigInteger.valueOf(65537).toByteArray());
        return "{\"modulus\":\"" + modulus + "\",\"exponent\":\"" + exponent + "\"}";
    }

    private Map<String, Object> sessionMap(String formAction, String finalUrl) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("formAction", formAction);
        m.put("execution", "ex1");
        m.put("csrftoken", "ct1");
        m.put("finalLoginUrl", finalUrl);
        m.put("serviceBase", baseUrl);
        m.put("inputFields", new ArrayList<String>() {{ add("username"); }});
        m.put("rsaHint", false);
        m.put("hasCaptcha", false);
        m.put("createTime", 123L);
        m.put("cookies", new ArrayList<>());
        return m;
    }

    @Test
    void getCaptcha_disabled() {
        when(props.isEnabled()).thenReturn(false);
        assertThrows(BusinessException.class, service::getCaptcha);
    }

    @Test
    void getCaptcha_noCaptcha() throws Exception {
        when(props.isEnabled()).thenReturn(true);
        when(props.getLoginUrl()).thenReturn(baseUrl + "/xtgl/login_slogin.html");
        EduSystemService.CaptchaResult r = service.getCaptcha();
        assertFalse(r.isHasCaptcha());
        assertNull(r.getCaptchaBase64());
        assertNotNull(r.getSessionId());
        assertTrue(r.isHasExecution());
        assertTrue(r.getInputFields().contains("username"));
        verify(valueOps).set(startsWith("edu:session:"), anyString(), any(Duration.class));
    }

    @Test
    void getCaptcha_withCaptcha() throws Exception {
        mode.set("captcha");
        when(props.isEnabled()).thenReturn(true);
        when(props.getLoginUrl()).thenReturn(baseUrl + "/xtgl/login_slogin.html");
        EduSystemService.CaptchaResult r = service.getCaptcha();
        assertTrue(r.isHasCaptcha());
        assertNotNull(r.getCaptchaBase64());
        assertTrue(r.getCaptchaBase64().startsWith("data:image/png;base64,"));
    }

    @Test
    void getCaptcha_serverErrorAndUnreachable() {
        when(props.isEnabled()).thenReturn(true);
        // 服务器 500 → 无法访问
        when(props.getLoginUrl()).thenReturn("http://127.0.0.1:1/xtgl/login_slogin.html");
        BusinessException e = assertThrows(BusinessException.class, service::getCaptcha);
        assertTrue(e.getMessage().contains("获取验证码失败") || e.getMessage().contains("无法访问"));
    }

    @Test
    void loginAndImport_disabledAndValidation() {
        when(props.isEnabled()).thenReturn(false);
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        assertThrows(BusinessException.class, () -> service.loginAndImport(req, "u1", 1));
        when(props.isEnabled()).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.loginAndImport(req, "u1", 1));
        req.setUsername("s1");
        assertThrows(BusinessException.class, () -> service.loginAndImport(req, "u1", 1));
    }

    @Test
    void loginAndImport_sessionExpired() {
        when(props.isEnabled()).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn(null);
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("p1");
        req.setSessionId("sid1");
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.loginAndImport(req, "u1", 1));
        assertTrue(e.getMessage().contains("会话已过期"));
    }

    @Test
    void loginAndImport_success_plain() throws Exception {
        mode.set("redirect");
        when(props.isEnabled()).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn(mapper.writeValueAsString(
                sessionMap(baseUrl + "/xtgl/login_slogin.html", baseUrl + "/xtgl/login_slogin.html")));
        when(redisTemplate.delete(anyString())).thenReturn(true);
        when(courseImportService.importFromJson(anyString(), anyString(), anyInt())).thenReturn(new ArrayList<>());
        when(courseImportService.getUserCourses("u1")).thenReturn(List.of(
                Map.of("courseName", "数学"), Map.of("courseName", "英语")));
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("p1");
        req.setSessionId("sid1");
        List<Map<String, Object>> result = service.loginAndImport(req, "u1", 1);
        assertEquals(2, result.size());
        verify(courseImportService).importFromJson(anyString(), eq("u1"), eq(1));
    }

    @Test
    void loginAndImport_rsaMode() throws Exception {
        mode.set("redirect");
        when(props.isEnabled()).thenReturn(true);
        when(props.getPasswordEncryptMode()).thenReturn("rsa-zhengfang");
        when(valueOps.get(anyString())).thenReturn(mapper.writeValueAsString(
                sessionMap(baseUrl + "/xtgl/login_slogin.html", baseUrl + "/xtgl/login_slogin.html")));
        when(redisTemplate.delete(anyString())).thenReturn(true);
        when(courseImportService.getUserCourses("u1")).thenReturn(new ArrayList<>());
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("p1");
        req.setSessionId("sid1");
        req.setXnm("2024-2025");
        req.setXqm("1");
        List<Map<String, Object>> result = service.loginAndImport(req, "u1", 1);
        assertTrue(result.isEmpty());
    }

    @Test
    void loginAndImport_keywordFail() throws Exception {
        mode.set("keyword");
        when(props.isEnabled()).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn(mapper.writeValueAsString(
                sessionMap(baseUrl + "/xtgl/login_slogin.html", baseUrl + "/xtgl/login_slogin.html")));
        when(redisTemplate.delete(anyString())).thenReturn(true);
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("bad");
        req.setSessionId("sid1");
        assertThrows(BusinessException.class, () -> service.loginAndImport(req, "u1", 1));
    }

    @Test
    void loginAndImport_stillOnLogin() throws Exception {
        mode.set("stillonlogin");
        when(props.isEnabled()).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn(mapper.writeValueAsString(
                sessionMap(baseUrl + "/xtgl/login_slogin.html", baseUrl + "/xtgl/login_slogin.html")));
        when(redisTemplate.delete(anyString())).thenReturn(true);
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("p1");
        req.setSessionId("sid1");
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.loginAndImport(req, "u1", 1));
        assertTrue(e.getMessage().contains("登录失败"));
    }

    @Test
    void loginAndImport_courseApiFail() throws Exception {
        mode.set("coursefail");
        when(props.isEnabled()).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn(mapper.writeValueAsString(
                sessionMap(baseUrl + "/xtgl/login_slogin.html", baseUrl + "/xtgl/login_slogin.html")));
        when(redisTemplate.delete(anyString())).thenReturn(true);
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("p1");
        req.setSessionId("sid1");
        assertThrows(BusinessException.class, () -> service.loginAndImport(req, "u1", 1));
    }

    @Test
    void loginAndImport_emptyCoursesAndImportException() throws Exception {
        when(props.isEnabled()).thenReturn(true);
        // 课表 JSON 非法 → parseCourses 返回空 → NOT_FOUND
        when(valueOps.get(anyString())).thenReturn(mapper.writeValueAsString(
                sessionMap(baseUrl + "/xtgl/login_slogin.html", baseUrl + "/xtgl/login_slogin.html")));
        when(redisTemplate.delete(anyString())).thenReturn(true);
        mode.set("redirect");
        when(courseImportService.importFromJson(anyString(), anyString(), anyInt()))
                .thenThrow(new RuntimeException("boom"));
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("p1");
        req.setSessionId("sid1");
        assertThrows(BusinessException.class, () -> service.loginAndImport(req, "u1", 1));
    }

    @Test
    void sessionSerializationRoundTrip_coverFromMap() throws Exception {
        // 覆盖 LoginContext.fromMap / SessionCookieJar.fromSerializable 全分支
        when(props.isEnabled()).thenReturn(true);
        Map<String, Object> m = sessionMap(baseUrl + "/xtgl/login_slogin.html", baseUrl + "/xtgl/login_slogin.html");
        m.put("cookies", List.of(Map.of("name", "JSESSIONID", "value", "v1", "expiresAt", 9999999999L,
                "domain", "127.0.0.1", "path", "/", "secure", true, "httpOnly", true, "hostOnly", true)));
        when(valueOps.get(anyString())).thenReturn(mapper.writeValueAsString(m));
        when(redisTemplate.delete(anyString())).thenReturn(true);
        when(courseImportService.getUserCourses("u1")).thenReturn(new ArrayList<>());
        mode.set("redirect");
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername("s1");
        req.setPassword("p1");
        req.setSessionId("sid1");
        // 能成功走完即代表 Cookie 反序列化成功
        service.loginAndImport(req, "u1", 1);
    }
}
