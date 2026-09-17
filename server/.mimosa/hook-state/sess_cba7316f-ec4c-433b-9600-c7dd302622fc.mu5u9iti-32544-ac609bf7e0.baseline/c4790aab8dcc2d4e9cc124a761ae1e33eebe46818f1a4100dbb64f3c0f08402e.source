package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.impl.EduSystemServiceImpl;
import okhttp3.Cookie;
import okhttp3.HttpUrl;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class EduSystemServiceImplHelpersTest {
    private EduSystemServiceImpl service;

    @BeforeEach
    void setUp() {
        EduSystemProperties props = new EduSystemProperties();
        props.setTimeoutSeconds(1);
        service = new EduSystemServiceImpl(props, mock(CourseImportService.class),
                mock(StringRedisTemplate.class), new ObjectMapper());
        ReflectionTestUtils.invokeMethod(service, "initClient");
    }

    @Test
    void loginAndCourseParsingHelpersHandleNormalAndMalformedValues() {
        assertEquals("***", invoke("maskPii", "a"));
        assertEquals("20*****", invoke("maskPii", "2025001"));
        assertEquals("https://host:9443", invoke("deriveServiceBase", "https://host:9443/home"));
        assertEquals("https://host", invoke("deriveServiceBase", "https://host/xtgl/index"));
        assertEquals("bad", invoke("deriveServiceBase", "bad"));

        int[] section = invoke("parseSection", "第3-4节");
        assertArrayEquals(new int[]{3, 4}, section);
        assertArrayEquals(new int[]{5, 5}, (int[]) invoke("parseSection", "5"));
        assertArrayEquals(new int[]{1, 1}, (int[]) invoke("parseSection", "bad"));
        // R07-BUG-5: 正方新版 jcd 两位一组编码 — "0102"=第1-2节、"01020304"=第1-4节、"03"=第3节
        assertArrayEquals(new int[]{1, 2}, (int[]) invoke("parseSection", "0102"));
        assertArrayEquals(new int[]{1, 4}, (int[]) invoke("parseSection", "01020304"));
        assertArrayEquals(new int[]{3, 3}, (int[]) invoke("parseSection", "03"));
        assertArrayEquals(new int[]{10, 12}, (int[]) invoke("parseSection", "1012")); // 两位一组: 第10-12节
        int[] weeks = invoke("parseWeeks", "1-16周");
        assertArrayEquals(new int[]{1, 16}, weeks);
        assertArrayEquals(new int[]{1, 20}, (int[]) invoke("parseWeeks", ""));

        String json = "{\"kbList\":[{\"kcmc\":\"Math\",\"xm\":\"Lee\",\"cdmc\":\"Room\",\"xqj\":\"2\",\"jcd\":\"3-4\",\"zcd\":\"1-16\",\"jxbmc\":\"A\"},{\"xm\":\"ignored\"}]}";
        List<Map<String, Object>> courses = invoke("parseCourses", json);
        assertEquals(1, courses.size());
        assertEquals("Math", courses.get(0).get("courseName"));
        assertEquals(3, courses.get(0).get("sectionStart"));
        assertTrue(((List<?>) invoke("parseCourses", "not-json")).isEmpty());
        assertTrue(((List<?>) invoke("parseCourses", "{\"kbList\":{}}" )).isEmpty());
    }

    @Test
    void loginResultValidationAndDateDefaultsAreDeterministic() {
        assertDoesNotThrow(() -> invoke("checkLoginResult", "https://host/index", "<html>index</html>", false));
        assertThrows(RuntimeException.class, () -> invoke("checkLoginResult", "https://host/login", "密码错误", false));
        assertThrows(RuntimeException.class, () -> invoke("checkLoginResult", "https://host/login", "<html>login</html>", true));
        assertTrue(((String) invoke("defaultXnm")).matches("20\\d{2}-20\\d{2}"));
        assertTrue(List.of("1", "2").contains(invoke("defaultXqm")));
    }

    @Test
    void sessionCookieJarSerializesMatchesAndIgnoresMalformedCookie() throws Exception {
        Class<?> jarType = Class.forName(EduSystemServiceImpl.class.getName() + "$SessionCookieJar");
        Constructor<?> ctor = jarType.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object jar = ctor.newInstance();
        HttpUrl url = HttpUrl.get("https://example.test/path");
        Cookie cookie = new Cookie.Builder().name("sid").value("v1").hostOnlyDomain("example.test")
                .path("/").secure().httpOnly().build();
        Method save = jarType.getDeclaredMethod("saveFromResponse", HttpUrl.class, List.class);
        save.setAccessible(true);
        save.invoke(jar, url, List.of(cookie));
        Method load = jarType.getDeclaredMethod("loadForRequest", HttpUrl.class);
        load.setAccessible(true);
        assertEquals(1, ((List<?>) load.invoke(jar, url)).size());
        Method serial = jarType.getDeclaredMethod("toSerializable");
        serial.setAccessible(true);
        List<Map<String, Object>> serialized = (List<Map<String, Object>>) serial.invoke(jar);
        assertEquals("sid", serialized.get(0).get("name"));

        Method from = jarType.getDeclaredMethod("fromSerializable", List.class);
        from.setAccessible(true);
        Object restored = from.invoke(null, List.of(serialized.get(0), Map.of("name", "bad")));
        assertEquals(1, ((List<?>) load.invoke(restored, url)).size());
        assertTrue(((List<?>) load.invoke(jar, HttpUrl.get("https://other.test/"))).isEmpty());
    }

    @Test
    void loginContextRoundTripsFieldsAndCookies() throws Exception {
        Class<?> ctxType = Class.forName(EduSystemServiceImpl.class.getName() + "$LoginContext");
        Constructor<?> ctor = ctxType.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object ctx = ctor.newInstance();
        ReflectionTestUtils.setField(ctx, "formAction", "https://example.test/login");
        ReflectionTestUtils.setField(ctx, "execution", "e1");
        ReflectionTestUtils.setField(ctx, "inputFields", List.of("username", "password"));
        ReflectionTestUtils.setField(ctx, "hasCaptcha", true);
        ReflectionTestUtils.setField(ctx, "createTime", 42L);
        Method toMap = ctxType.getDeclaredMethod("toMap");
        toMap.setAccessible(true);
        Map<String, Object> map = (Map<String, Object>) toMap.invoke(ctx);
        assertEquals("e1", map.get("execution"));
        Method fromMap = ctxType.getDeclaredMethod("fromMap", Map.class);
        fromMap.setAccessible(true);
        Object restored = fromMap.invoke(null, map);
        assertEquals("https://example.test/login", ReflectionTestUtils.getField(restored, "formAction"));
        assertEquals(42L, ReflectionTestUtils.getField(restored, "createTime"));
    }

    @Test
    void loginDiagnosticsCollectsFormFieldsAndCaptchaMetadata() {
        Class<?> ctxType;
        try {
            ctxType = Class.forName(EduSystemServiceImpl.class.getName() + "$LoginContext");
            Object ctx = ctxType.getDeclaredConstructor();
            ((Constructor<?>) ctx).setAccessible(true);
            Object loginContext = ((Constructor<?>) ctx).newInstance();
            ReflectionTestUtils.invokeMethod(service, "parseLoginDiagnostics",
                    Jsoup.parse("<form action='/login'><input name='username'><input name='execution' value='e1'><input name='mm'></form>", "https://host/cas"),
                    "rsa modulus page", loginContext, "https://host/cas");
            assertEquals("e1", ReflectionTestUtils.getField(loginContext, "execution"));
            assertTrue((Boolean) ReflectionTestUtils.getField(loginContext, "rsaHint"));
            Object result = ReflectionTestUtils.invokeMethod(service, "buildCaptchaResult", loginContext, "sid", false, null);
            assertEquals("sid", ReflectionTestUtils.getField(result, "sessionId"));
            assertTrue((Boolean) ReflectionTestUtils.getField(result, "rsaHint"));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T invoke(String method, Object... args) {
        return (T) ReflectionTestUtils.invokeMethod(service, method, args);
    }
}
