package com.feige.service;

import com.feige.service.config.MemoryCookieJar;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.mapper.BbsConfigMapper;
import com.feige.service.domain.content.service.impl.BbsConfigServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.Cookie;
import okhttp3.HttpUrl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConfigAndCookieDeepCoverageTest extends MybatisPlusTestBase {
    @Mock BbsConfigMapper mapper;
    private BbsConfigServiceImpl configService;

    @BeforeEach
    void setUp() {
        configService = spy(new BbsConfigServiceImpl(new ObjectMapper()));
        ReflectionTestUtils.setField(configService, "baseMapper", mapper);
    }

    @Test
    void memoryCookieJarReplacesSameIdentityAndFiltersByUrl() {
        MemoryCookieJar jar = new MemoryCookieJar();
        HttpUrl url = HttpUrl.get("https://campus.example.edu/login");
        Cookie oldCookie = new Cookie.Builder().name("SESSION").value("old").domain("campus.example.edu").path("/").build();
        Cookie newCookie = new Cookie.Builder().name("SESSION").value("new").domain("campus.example.edu").path("/").build();
        Cookie otherPath = new Cookie.Builder().name("SESSION").value("path").domain("campus.example.edu").path("/api").build();
        Cookie otherDomain = new Cookie.Builder().name("SESSION").value("other").domain("other.example.edu").path("/").build();

        jar.saveFromResponse(url, List.of(oldCookie, otherPath, otherDomain));
        assertEquals(1, jar.loadForRequest(url).size());
        assertEquals(2, jar.loadForRequest(HttpUrl.get("https://campus.example.edu/api/me")).size());
        jar.saveFromResponse(url, List.of(newCookie));
        List<Cookie> loaded = jar.loadForRequest(url);
        assertEquals(1, loaded.size());
        assertTrue(loaded.stream().anyMatch(c -> "new".equals(c.value())));
        assertFalse(loaded.stream().anyMatch(c -> "old".equals(c.value())));
    }

    @Test
    void encryptedFieldsDecodeKnownKeysAndPreserveInvalidOrUnknownValues() throws Exception {
        String encoded = java.util.Base64.getEncoder().encodeToString("secret-value".getBytes(StandardCharsets.UTF_8));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(BbsConfig.class))).thenReturn(1);
        BbsConfig saved = configService.saveOrUpdateConfig("security", "{\"aiApiKey\":\"enc:" + encoded
                + "\",\"apiSecret\":\"enc:not-base64\",\"other\":\"enc:ignored\"}", 4L, "security");
        assertTrue(saved.getConfigValue().contains("secret-value"));
        assertTrue(saved.getConfigValue().contains("enc:not-base64"));
        assertTrue(saved.getConfigValue().contains("enc:ignored"));

        String invalidJson = "{not-json";
        configService.saveOrUpdateConfig("security", invalidJson, 4L, null);
        verify(mapper, times(2)).insert(any(BbsConfig.class));
    }

    @Test
    void clientConfigParsesObjectsAndReturnsRawInvalidValues() {
        BbsConfig global = new BbsConfig().setConfigKey("feature").setSchoolId(0L)
                .setConfigValue("{\"enabled\":true}");
        BbsConfig raw = new BbsConfig().setConfigKey("raw").setSchoolId(0L).setConfigValue("plain");
        when(mapper.selectList(any())).thenReturn(List.of(global, raw));
        Map<String, Object> result = configService.getAllConfigsForClient(null);
        assertEquals(Boolean.TRUE, ((Map<?, ?>) result.get("feature")).get("enabled"));
        assertEquals("plain", result.get("raw"));
    }

    @Test
    void cacheSentinelAndMalformedJsonStaySafe() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertNull(configService.getConfigValue("missing", 7L));
        assertNull(configService.getConfigValue("missing", 7L));
        assertTrue(configService.getConfigAsMap("missing", 7L).isEmpty());

        BbsConfig malformed = new BbsConfig().setConfigValue("not-json");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(malformed);
        assertTrue(configService.getConfigAsMap("malformed", 8L).isEmpty());
    }
}
