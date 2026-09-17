package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.ai.service.impl.EsSearchServiceImpl;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.impl.EduSystemServiceImpl;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.user.service.MinorProtectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Batch11: 针对 Batch10 全量后剩余 missed 行的真实行为测试。
 * 全部为真实断言；含一个用本地 ServerSocket 完整跑通 EduSystem loginAndImport 全流程的测试。
 */
public class ServiceGapBatch11Test {

    private static final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @BeforeEach
    void registerMpTables() {
        Class<?>[] entities = {
                com.feige.service.domain.payment.entity.PayRecord.class,
                com.feige.service.domain.content.entity.Content.class
        };
        for (Class<?> e : entities) {
            try {
                com.baomidou.mybatisplus.core.metadata.TableInfo ti =
                        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                                new org.apache.ibatis.builder.MapperBuilderAssistant(
                                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""), e);
                com.baomidou.mybatisplus.core.toolkit.LambdaUtils.installCache(ti);
            } catch (Exception ignored) {
            }
        }
    }

    // ==================== 1. SchoolEncryptConfig — 短密文（<16字节）legacy 兜底 ====================
    @Test
    void schoolEncrypt_decrypt_shortCipherFallsBackToLegacy() throws Exception {
        SchoolEncryptConfig svc = new SchoolEncryptConfig();
        Method init = SchoolEncryptConfig.class.getDeclaredMethod("init");
        init.setAccessible(true);
        ReflectionTestUtils.setField(svc, "aesKey", "0123456789abcdef");
        init.invoke(svc);
        // Base64 解码后 < 16 字节 → 尝试旧 ECB → 失败 → 返回原样
        String shortCipher = "ENC:" + java.util.Base64.getEncoder().encodeToString("abc".getBytes(StandardCharsets.UTF_8));
        assertEquals(shortCipher, svc.decrypt(shortCipher));
    }

    // ==================== 2. EsSearchServiceImpl.batchIndex — createTime 非空 ====================
    @Test
    void es_batchIndex_createTimePresent() throws Exception {
        okhttp3.OkHttpClient httpClient = mock(okhttp3.OkHttpClient.class);
        EsSearchServiceImpl svc = new EsSearchServiceImpl(new com.fasterxml.jackson.databind.ObjectMapper(), httpClient);
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "scheme", "http");
        ReflectionTestUtils.setField(svc, "host", "localhost");
        ReflectionTestUtils.setField(svc, "port", 9200);
        okhttp3.Call call = mock(okhttp3.Call.class);
        okhttp3.Response response = mock(okhttp3.Response.class);
        when(httpClient.newCall(any())).thenReturn(call);
        when(call.execute()).thenReturn(response);
        when(response.isSuccessful()).thenReturn(true);
        when(response.body()).thenReturn(okhttp3.ResponseBody.create("{}",
                okhttp3.MediaType.get("application/json")));
        Content c = new Content();
        c.setContentId("c-t1");
        c.setTitle("标题B");
        c.setContentText("<p>正文</p>");
        c.setUserId("u1");
        c.setSchoolId(1);
        c.setPlateId("pl1");
        c.setCreateTime(LocalDateTime.of(2026, 9, 1, 8, 0)); // → toString
        svc.batchIndex(List.of(c));
        verify(call, atLeastOnce()).execute();
    }

    // ==================== 3. MinorProtectionService — 非空配置值 ====================
    @Test
    void minorProtection_getStringConfig_nonEmptyValue() throws Exception {
        BbsConfigService bbsConfigService = mock(BbsConfigService.class);
        MinorProtectionService svc = new MinorProtectionService(bbsConfigService, redis);
        when(bbsConfigService.getConfigValue(anyString(), any())).thenReturn("v");
        Method m = MinorProtectionService.class.getDeclaredMethod("getStringConfig", String.class, String.class);
        m.setAccessible(true);
        assertEquals("v", m.invoke(svc, "k", "def"));
    }

    // ==================== 4. PaymentServiceImpl — handleVirtualPaySuccess 显式 orderType ====================
    @Test
    void payment_handleVirtualPaySuccess_orderTypeProvided() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = new PaymentServiceImpl(
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(com.feige.service.config.WeChatPayConfig.class),
                mock(com.feige.service.domain.errand.service.ErrandOrderService.class),
                mock(com.feige.service.domain.trade.service.SecondhandService.class),
                mock(com.feige.service.domain.payment.service.WalletService.class),
                mock(com.feige.service.domain.payment.service.UserWalletService.class),
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class),
                mock(com.feige.common.event.DomainEventPublisher.class),
                mock(com.feige.service.mq.MessageProducer.class),
                new com.fasterxml.jackson.databind.ObjectMapper(),
                mock(com.feige.service.domain.user.service.VirtualPaymentComplianceService.class),
                mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        PayRecord rec = new PayRecord();
        rec.setOrderNum("o_vip_2");
        rec.setOrderType("CLOCK_IN");
        rec.setPayState(com.feige.common.enums.PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        when(mapper.update(any(), any())).thenReturn(1);
        svc.handleVirtualPaySuccess("o_vip_2", "tx2", "VIP"); // hasText(orderType) true → 使用参数类型
        verify(mapper).update(any(), any());
    }

    // ==================== 5. EduSystem — parseSection/parseWeeks NFE 分支 ====================
    @Test
    void edu_parseSectionWeeks_nfeInputs() throws Exception {
        EduSystemServiceImpl svc = new EduSystemServiceImpl(new EduSystemProperties(),
                mock(CourseImportService.class), mock(StringRedisTemplate.class),
                new com.fasterxml.jackson.databind.ObjectMapper());
        Method ps = EduSystemServiceImpl.class.getDeclaredMethod("parseSection", String.class);
        ps.setAccessible(true);
        // "a-1节" → digits "-1" → split ["","1"] → parts[0]="" parseInt NFE → 走 L686 catch → 兜底 [1,1]
        assertArrayEquals(new int[]{1, 1}, (int[]) ps.invoke(svc, "a-1节"));
        Method pw = EduSystemServiceImpl.class.getDeclaredMethod("parseWeeks", String.class);
        pw.setAccessible(true);
        assertArrayEquals(new int[]{1, 1}, (int[]) pw.invoke(svc, "a-1周"));
    }

    // ==================== 6. EduSystem — parseLoginDiagnostics 无表单 ====================
    @Test
    void edu_parseLoginDiagnostics_noFormAndNullHtml() throws Exception {
        EduSystemServiceImpl svc = new EduSystemServiceImpl(new EduSystemProperties(),
                mock(CourseImportService.class), mock(StringRedisTemplate.class),
                new com.fasterxml.jackson.databind.ObjectMapper());
        Class<?> ctxClass = Class.forName(
                "com.feige.service.domain.course.service.impl.EduSystemServiceImpl$LoginContext");
        java.lang.reflect.Constructor<?> ctxCtor = ctxClass.getDeclaredConstructor();
        ctxCtor.setAccessible(true);
        Object ctx = ctxCtor.newInstance();
        org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse("<html><body><p>no form</p></body></html>");
        Method m = EduSystemServiceImpl.class.getDeclaredMethod("parseLoginDiagnostics",
                org.jsoup.nodes.Document.class, String.class, ctxClass, String.class);
        m.setAccessible(true);
        // 无 form → formAction=pageUrl（L333 false 侧）；html null → L353 false 侧
        m.invoke(svc, doc, null, ctx, "http://127.0.0.1:8080/page");
        assertEquals("http://127.0.0.1:8080/page", ReflectionTestUtils.getField(ctx, "formAction"));
        assertEquals(Boolean.FALSE, ReflectionTestUtils.getField(ctx, "rsaHint"));
    }

    // ==================== 7. EduSystem — parseLoginDiagnostics 空 action 兜底 + RSA 线索 ====================
    @Test
    void edu_parseLoginDiagnostics_blankActionAndRsaHint() throws Exception {
        EduSystemServiceImpl svc = new EduSystemServiceImpl(new EduSystemProperties(),
                mock(CourseImportService.class), mock(StringRedisTemplate.class),
                new com.fasterxml.jackson.databind.ObjectMapper());
        Class<?> ctxClass = Class.forName(
                "com.feige.service.domain.course.service.impl.EduSystemServiceImpl$LoginContext");
        java.lang.reflect.Constructor<?> ctxCtor = ctxClass.getDeclaredConstructor();
        ctxCtor.setAccessible(true);
        Object ctx = ctxCtor.newInstance();
        // 无 baseURI + action="" → absUrl 返回空 → L335 用 pageUrl 兜底
        org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse(
                "<html><body><form action=''><input name='execution' value='e1'>" +
                "<input name='csrftoken' value='c1'><input name='mm'></form></body></html>");
        Method m = EduSystemServiceImpl.class.getDeclaredMethod("parseLoginDiagnostics",
                org.jsoup.nodes.Document.class, String.class, ctxClass, String.class);
        m.setAccessible(true);
        m.invoke(svc, doc, "html contains RSA getpublickey modulus", ctx, "http://127.0.0.1:8080/fallback");
        assertEquals("http://127.0.0.1:8080/fallback", ReflectionTestUtils.getField(ctx, "formAction"));
        assertEquals("e1", ReflectionTestUtils.getField(ctx, "execution"));
        assertEquals("c1", ReflectionTestUtils.getField(ctx, "csrftoken"));
        assertEquals(Boolean.TRUE, ReflectionTestUtils.getField(ctx, "rsaHint"));
        @SuppressWarnings("unchecked")
        List<String> fields = (List<String>) ReflectionTestUtils.getField(ctx, "inputFields");
        assertTrue(fields.contains("mm"));
    }

    // ==================== 8. EduSystem — buildLoginForm formAction 为 null 回退 ====================
    @Test
    void edu_buildLoginForm_formActionNullFallsBackToLoginUrl() throws Exception {
        // R07-BUG-10: 默认 loginUrl 为 http，非 HTTPS 明文默认阻断；此处显式放行以覆盖回退分支
        EduSystemProperties props = new EduSystemProperties();
        props.setAllowInsecure(true);
        EduSystemServiceImpl svc = new EduSystemServiceImpl(props,
                mock(CourseImportService.class), mock(StringRedisTemplate.class),
                new com.fasterxml.jackson.databind.ObjectMapper());
        Class<?> reqClass = Class.forName("com.feige.service.domain.course.service.EduSystemService$LoginRequest");
        Object req = reqClass.getDeclaredConstructor().newInstance();
        reqClass.getMethod("setUsername", String.class).invoke(req, "2025001");
        reqClass.getMethod("setPassword", String.class).invoke(req, "pass123");
        Class<?> ctxClass = Class.forName(
                "com.feige.service.domain.course.service.impl.EduSystemServiceImpl$LoginContext");
        java.lang.reflect.Constructor<?> ctxCtor = ctxClass.getDeclaredConstructor();
        ctxCtor.setAccessible(true);
        Object ctx = ctxCtor.newInstance();
        ReflectionTestUtils.setField(ctx, "formAction", null); // → 回退 props.loginUrl（http，触发安全警告日志）
        ReflectionTestUtils.setField(ctx, "rsaHint", false);
        Method m = EduSystemServiceImpl.class.getDeclaredMethod("buildLoginForm",
                reqClass, ctxClass, okhttp3.OkHttpClient.class);
        m.setAccessible(true);
        Object form = m.invoke(svc, req, ctx, null);
        assertNotNull(form);
    }

    // ==================== 9. EduSystem — loginAndImport 全流程（本地脚本 HTTP 服务） ====================
    private static final class Route {
        final String method;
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
        ValueOperations<String, String> vo = mock(ValueOperations.class);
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

    @Test
    void edu_loginAndImport_coursesEmptyThrows() throws Exception {
        java.net.ServerSocket ss = new java.net.ServerSocket(0);
        int port = ss.getLocalPort();
        String base = "http://127.0.0.1:" + port;
        List<Route> routes = new ArrayList<>();
        routes.add(new Route("POST", "/xtgl/login_slogin.html", "HTTP/1.1 302 Found",
                null, "Location: " + base + "/index", null));
        routes.add(new Route("GET", "/index", "HTTP/1.1 204 No Content", null, null, null)); // body()==null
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
    void edu_loginAndImport_successFlow() throws Exception {
        java.net.ServerSocket ss = new java.net.ServerSocket(0);
        int port = ss.getLocalPort();
        String base = "http://127.0.0.1:" + port;
        String courseJson = "{\"kbList\":[{\"kcmc\":\"高等数学\",\"xm\":\"张老师\",\"cdmc\":\"A101\"," +
                "\"kcxzmc\":\"必修\",\"xqj\":\"1\",\"jcd\":\"1-2节\",\"zcd\":\"1-16周\",\"jxbmc\":\"高数1班\"}]}";
        List<Route> routes = new ArrayList<>();
        routes.add(new Route("POST", "/xtgl/login_slogin.html", "HTTP/1.1 302 Found",
                null, "Location: " + base + "/index", null));
        routes.add(new Route("GET", "/index", "HTTP/1.1 200 OK",
                "text/html", null, "index page".getBytes(StandardCharsets.UTF_8))); // body 非空 → L486 true 侧
        routes.add(new Route("POST", "/kbcx/xskbcx_cxXsKb.html", "HTTP/1.1 200 OK",
                "application/json", null, courseJson.getBytes(StandardCharsets.UTF_8)));
        Thread t = serveScripted(ss, routes);
        seedSession("sid1", base + "/xtgl/login_slogin.html", port);
        EduSystemServiceImpl svc = newEduSvc();
        Object req = newLoginRequest();
        com.feige.service.domain.course.service.CourseImportService cis =
                (com.feige.service.domain.course.service.CourseImportService)
                        ReflectionTestUtils.getField(svc, "courseImportService");
        Map<String, Object> course = new HashMap<>();
        course.put("courseName", "高等数学");
        when(cis.getUserCourses("u1")).thenReturn(List.of(course));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> result = svc.loginAndImport(
                (com.feige.service.domain.course.service.EduSystemService.LoginRequest) req, "u1", 1);
        assertEquals(1, result.size());
        verify(cis).importFromJson(anyString(), eq("u1"), eq(1));
        t.join(8000);
    }

    // ==================== 10. DynamicPayConfigManager — classpath 资源缺失 ====================
    @Test
    void dynamicPayConfig_classpathResourceMissingThrows() {
        PayConfigService payConfigService = mock(PayConfigService.class);
        WeChatProperties props = new WeChatProperties();
        props.getMch().setId("m1");
        props.getMch().setApiV3Key("k1");
        props.getMch().setMchSerialNo("s1");
        props.getMch().setPrivateKeyPath("classpath:definitely-missing-key.pem");
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(payConfigService, props);
        when(payConfigService.getConfig("wechat")).thenReturn(null);
        when(payConfigService.getConfig("tianque")).thenReturn(null);
        mgr.refresh(); // classpath 资源不存在 → 内部捕获，不抛出
        assertEquals("m1", mgr.getMerchantId());
    }

    // ==================== 11. EduSystem — SessionCookieJar 不同 path 的 cookie ====================
    @Test
    void edu_sessionCookieJar_differentPathCookies() throws Exception {
        Class<?> jarClass = Class.forName(
                "com.feige.service.domain.course.service.impl.EduSystemServiceImpl$SessionCookieJar");
        java.lang.reflect.Constructor<?> jarCtor = jarClass.getDeclaredConstructor();
        jarCtor.setAccessible(true);
        Object jar = jarCtor.newInstance();
        okhttp3.Cookie cA = new okhttp3.Cookie.Builder()
                .name("N").value("1").domain("a.com").path("/")
                .expiresAt(System.currentTimeMillis() + 60_000).build();
        okhttp3.Cookie cB = new okhttp3.Cookie.Builder()
                .name("N").value("2").domain("a.com").path("/other")
                .expiresAt(System.currentTimeMillis() + 60_000).build();
        Method save = jarClass.getDeclaredMethod("saveFromResponse", okhttp3.HttpUrl.class, List.class);
        save.setAccessible(true);
        save.invoke(jar, okhttp3.HttpUrl.get("https://a.com/"), List.of(cA, cB));
        Method toSer = jarClass.getDeclaredMethod("toSerializable");
        toSer.setAccessible(true);
        List<?> ser = (List<?>) toSer.invoke(jar);
        assertEquals(2, ser.size()); // path 不同 → 不互删
    }
}
