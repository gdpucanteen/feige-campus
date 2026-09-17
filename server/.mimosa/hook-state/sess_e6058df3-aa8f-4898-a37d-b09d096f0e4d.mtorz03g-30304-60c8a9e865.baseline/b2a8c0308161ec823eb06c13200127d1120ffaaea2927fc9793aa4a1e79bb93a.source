package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.impl.EduSystemServiceImpl;
import com.feige.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class EduSystemServiceCoverageTest {
    @Test
    void getCaptchaRejectsWhenImportFeatureDisabled() {
        EduSystemProperties props = new EduSystemProperties();
        props.setEnabled(false);
        EduSystemServiceImpl service = new EduSystemServiceImpl(props, mock(CourseImportService.class),
                mock(StringRedisTemplate.class), new ObjectMapper());
        BusinessException ex = assertThrows(BusinessException.class, service::getCaptcha);
        assertNotNull(ex.getMessage());
    }

    @Test
    void loginContextRoundTripPreservesFieldsAndToleratesMalformedCookies() throws Exception {
        Class<?> type = Class.forName(EduSystemServiceImpl.class.getName() + "$LoginContext");
        var ctor = type.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object ctx = ctor.newInstance();
        ReflectionTestUtils.setField(ctx, "formAction", "https://edu/login");
        ReflectionTestUtils.setField(ctx, "execution", "e1");
        ReflectionTestUtils.setField(ctx, "inputFields", List.of("username", "password"));
        ReflectionTestUtils.setField(ctx, "hasCaptcha", true);
        ReflectionTestUtils.setField(ctx, "createTime", 123L);
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) ReflectionTestUtils.invokeMethod(ctx, "toMap");
        assertEquals("https://edu/login", map.get("formAction"));
        assertEquals(true, map.get("hasCaptcha"));

        Map<String, Object> malformed = new LinkedHashMap<>(map);
        malformed.put("cookies", List.of(Map.of("name", "bad")));
        Object restored = ReflectionTestUtils.invokeMethod(type, "fromMap", malformed);
        assertEquals("e1", ReflectionTestUtils.getField(restored, "execution"));
    }

    @Test
    void sessionCookieJarFiltersByUrlAndReplacesDuplicateCookies() throws Exception {
        Class<?> type = Class.forName(EduSystemServiceImpl.class.getName() + "$SessionCookieJar");
        var ctor = type.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object jar = ctor.newInstance();
        okhttp3.HttpUrl url = okhttp3.HttpUrl.get("https://edu.example/path");
        okhttp3.Cookie cookie = new okhttp3.Cookie.Builder().name("sid").value("one").hostOnlyDomain("edu.example").path("/").build();
        ReflectionTestUtils.invokeMethod(jar, "saveFromResponse", url, List.of(cookie));
        okhttp3.Cookie replacement = new okhttp3.Cookie.Builder().name("sid").value("two").hostOnlyDomain("edu.example").path("/").build();
        ReflectionTestUtils.invokeMethod(jar, "saveFromResponse", url, List.of(replacement));
        @SuppressWarnings("unchecked") List<okhttp3.Cookie> loaded = (List<okhttp3.Cookie>) ReflectionTestUtils.invokeMethod(jar, "loadForRequest", url);
        assertEquals(1, loaded.size());
        assertEquals("two", loaded.get(0).value());
    }
}
