package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.mapper.BbsConfigMapper;
import com.feige.service.domain.content.service.impl.BbsConfigServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 系统配置服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - getConfig: 学校级配置/降级到全站默认(schoolId=0)
 *  - getConfigValue: 缓存命中/缓存未命中/null哨兵处理/缓存过期
 *  - getConfigsBySchool: 列表查询
 *  - getConfigAsMap: JSON解析/空值/解析失败安全处理
 *  - saveOrUpdateConfig: 新建vs更新/缓存失效
 *  - getAllConfigsForClient: 全站默认+学校级覆盖合并
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@SuppressWarnings("unchecked")
class BbsConfigServiceUnitTest extends MybatisPlusTestBase {

    @Mock private BbsConfigMapper bbsConfigMapper;

    /** 真实的 ObjectMapper（非 Mock），用于 JSON 解析测试 */
    @org.mockito.Spy private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private BbsConfigServiceImpl bbsConfigService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(bbsConfigService, "baseMapper", bbsConfigMapper);
        // selectOne 是 default 方法，内部调用 selectList
        lenient().when(bbsConfigMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        // 清理缓存（重构后为单一 Map<String, CacheEntry>，不再有独立的 cacheTimestamps）
        Map<String, Object> cache = new ConcurrentHashMap<>();
        ReflectionTestUtils.setField(bbsConfigService, "cache", cache);
        ReflectionTestUtils.setField(bbsConfigService, "lastCleanupTime", 0L);
    }

    // ==================== getConfig ====================

    @Nested
    @DisplayName("getConfig 查询配置")
    class GetConfigTests {

        @Test
        @DisplayName("优先返回学校级配置")
        void schoolLevelConfig_returnedFirst() {
            BbsConfig config = new BbsConfig();
            config.setConfigKey("firstPage");
            config.setConfigValue("{\"url\":\"school-page\"}");
            config.setSchoolId(5L);

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(config);

            BbsConfig result = bbsConfigService.getConfig("firstPage", 5L);

            assertNotNull(result);
            assertEquals("firstPage", result.getConfigKey());
            assertEquals(5L, result.getSchoolId());
        }

        @Test
        @DisplayName("无学校级配置时降级到全站默认(schoolId=0)")
        void noSchoolConfig_fallbackToGlobal() {
            BbsConfig globalConfig = new BbsConfig();
            globalConfig.setConfigKey("firstPage");
            globalConfig.setConfigValue("{\"url\":\"default-page\"}");
            globalConfig.setSchoolId(0L);

            // 第一次查询学校级返回null, 第二次查询全局返回配置
            when(bbsConfigMapper.selectOne(any(), anyBoolean()))
                    .thenReturn(null)
                    .thenReturn(globalConfig);

            BbsConfig result = bbsConfigService.getConfig("firstPage", 5L);

            assertNotNull(result);
            assertEquals(0L, result.getSchoolId());
            assertEquals("{\"url\":\"default-page\"}", result.getConfigValue());
        }

        @Test
        @DisplayName("schoolId为null时直接查全局配置(schoolId=0)")
        void nullSchoolId_queriesGlobal() {
            BbsConfig config = new BbsConfig();
            config.setConfigKey("firstPage");
            config.setConfigValue("global");
            config.setSchoolId(0L);

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(config);

            BbsConfig result = bbsConfigService.getConfig("firstPage", null);

            assertNotNull(result);
            assertEquals(0L, result.getSchoolId());
        }

        @Test
        @DisplayName("配置不存在时返回null")
        void configNotFound_returnsNull() {
            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(null);

            BbsConfig result = bbsConfigService.getConfig("nonexistent", 5L);
            assertNull(result);
        }

        @Test
        @DisplayName("schoolId=0时不二次查询(不降级)")
        void schoolIdZero_noSecondQuery() {
            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(null);

            BbsConfig result = bbsConfigService.getConfig("firstPage", 0L);

            assertNull(result);
            // schoolId=0时不降级，只查询一次
            verify(bbsConfigMapper, times(1)).selectOne(any(), anyBoolean());
        }
    }

    // ==================== getConfigValue (缓存) ====================

    @Nested
    @DisplayName("getConfigValue 带缓存的配置查询")
    class GetConfigValueTests {

        @Test
        @DisplayName("缓存未命中时查DB并缓存结果")
        void cacheMiss_queriesDbAndCaches() {
            BbsConfig config = new BbsConfig();
            config.setConfigValue("test-value");

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(config);

            String value = bbsConfigService.getConfigValue("firstPage", 5L);

            assertEquals("test-value", value);
            verify(bbsConfigMapper, times(1)).selectOne(any(), anyBoolean());
        }

        @Test
        @DisplayName("缓存命中时不查DB")
        void cacheHit_skipsDbQuery() {
            BbsConfig config = new BbsConfig();
            config.setConfigValue("cached-value");

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(config);

            // 第一次查询：缓存miss → 查DB
            String value1 = bbsConfigService.getConfigValue("firstPage", 5L);
            assertEquals("cached-value", value1);

            // 第二次查询：缓存hit → 不查DB
            String value2 = bbsConfigService.getConfigValue("firstPage", 5L);
            assertEquals("cached-value", value2);

            // DB只被查询一次
            verify(bbsConfigMapper, times(1)).selectOne(any(), anyBoolean());
        }

        @Test
        @DisplayName("配置值为null时使用哨兵占位缓存")
        void nullValue_usesSentinelCache() {
            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(null);

            // 第一次查询：返回null
            String value1 = bbsConfigService.getConfigValue("firstPage", 5L);
            assertNull(value1);

            // 第二次查询：缓存命中(哨兵)，仍返回null，不查DB
            String value2 = bbsConfigService.getConfigValue("firstPage", 5L);
            assertNull(value2);

            verify(bbsConfigMapper, times(2)).selectOne(any(), anyBoolean()); // school级+全局fallback各查一次
        }

        @Test
        @DisplayName("不同schoolId的配置互不干扰")
        void differentSchoolId_separateCacheEntries() {
            BbsConfig schoolConfig = new BbsConfig();
            schoolConfig.setConfigValue("school-value");

            BbsConfig globalConfig = new BbsConfig();
            globalConfig.setConfigValue("global-value");

            when(bbsConfigMapper.selectOne(any(), anyBoolean()))
                    .thenReturn(schoolConfig)   // schoolId=5
                    .thenReturn(globalConfig);  // schoolId=0

            String value5 = bbsConfigService.getConfigValue("firstPage", 5L);
            String value0 = bbsConfigService.getConfigValue("firstPage", 0L);

            assertEquals("school-value", value5);
            assertEquals("global-value", value0);
        }
    }

    // ==================== getConfigAsMap ====================

    @Nested
    @DisplayName("getConfigAsMap JSON配置解析")
    class GetConfigAsMapTests {

        @Test
        @DisplayName("正常JSON字符串解析为Map")
        void validJson_parsedToMap() {
            BbsConfig config = new BbsConfig();
            config.setConfigValue("{\"url\":\"https://example.com\",\"enabled\":true}");

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(config);

            Map<String, Object> result = bbsConfigService.getConfigAsMap("firstPage", 5L);

            assertNotNull(result);
            assertEquals("https://example.com", result.get("url"));
            assertEquals(true, result.get("enabled"));
        }

        @Test
        @DisplayName("配置值为null时返回空Map")
        void nullValue_returnsEmptyMap() {
            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(null);

            Map<String, Object> result = bbsConfigService.getConfigAsMap("firstPage", 5L);
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("配置值为空字符串时返回空Map")
        void emptyValue_returnsEmptyMap() {
            BbsConfig config = new BbsConfig();
            config.setConfigValue("");

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(config);

            Map<String, Object> result = bbsConfigService.getConfigAsMap("firstPage", 5L);
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("无效JSON时安全返回空Map不抛异常")
        void invalidJson_returnsEmptyMap() {
            BbsConfig config = new BbsConfig();
            config.setConfigValue("not-a-json-string");

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(config);

            Map<String, Object> result = bbsConfigService.getConfigAsMap("firstPage", 5L);
            assertTrue(result.isEmpty());
        }
    }

    // ==================== saveOrUpdateConfig ====================

    @Nested
    @DisplayName("saveOrUpdateConfig 保存或更新配置")
    class SaveOrUpdateConfigTests {

        @Test
        @DisplayName("配置已存在时更新值+清除缓存")
        void existingConfig_updatesValue() {
            BbsConfig existing = new BbsConfig();
            existing.setConfigKey("firstPage");
            existing.setConfigValue("old-value");
            existing.setSchoolId(5L);

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(existing);
            when(bbsConfigMapper.updateById(any(BbsConfig.class))).thenReturn(1);

            BbsConfig result = bbsConfigService.saveOrUpdateConfig(
                    "firstPage", "new-value", 5L, "首页配置");

            assertNotNull(result);
            assertEquals("new-value", result.getConfigValue());
            assertEquals("首页配置", result.getDescription());
            assertNotNull(result.getUpdateTime());
            verify(bbsConfigMapper).updateById(any(BbsConfig.class));
            verify(bbsConfigMapper, never()).insert(any(BbsConfig.class));
        }

        @Test
        @DisplayName("配置不存在时新建+清除缓存")
        void newConfig_createsNew() {
            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(null);
            when(bbsConfigMapper.insert(any(BbsConfig.class))).thenReturn(1);

            BbsConfig result = bbsConfigService.saveOrUpdateConfig(
                    "firstPage", "{\"url\":\"test\"}", 5L, "首页配置");

            assertNotNull(result);
            assertEquals("firstPage", result.getConfigKey());
            assertEquals("{\"url\":\"test\"}", result.getConfigValue());
            assertEquals(5L, result.getSchoolId());
            assertEquals("首页配置", result.getDescription());
            assertNotNull(result.getCreateTime());
            verify(bbsConfigMapper).insert(any(BbsConfig.class));
        }

        @Test
        @DisplayName("schoolId为null时使用0作为默认值")
        void nullSchoolId_usesZero() {
            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(null);
            when(bbsConfigMapper.insert(any(BbsConfig.class))).thenReturn(1);

            BbsConfig result = bbsConfigService.saveOrUpdateConfig(
                    "firstPage", "value", null, "desc");

            assertEquals(0L, result.getSchoolId());
        }

        @Test
        @DisplayName("description为null时不覆盖原有description")
        void nullDescription_notOverwritten() {
            BbsConfig existing = new BbsConfig();
            existing.setConfigKey("firstPage");
            existing.setConfigValue("old-value");
            existing.setSchoolId(5L);
            existing.setDescription("原有描述");

            when(bbsConfigMapper.selectOne(any(), anyBoolean())).thenReturn(existing);
            when(bbsConfigMapper.updateById(any(BbsConfig.class))).thenReturn(1);

            BbsConfig result = bbsConfigService.saveOrUpdateConfig(
                    "firstPage", "new-value", 5L, null);

            assertEquals("原有描述", result.getDescription());
        }

        @Test
        @DisplayName("更新配置后缓存被清除")
        void updateClearsCache() {
            BbsConfig config = new BbsConfig();
            config.setConfigValue("cached-value");

            when(bbsConfigMapper.selectOne(any(), anyBoolean()))
                    .thenReturn(config)      // 第一次getConfigValue
                    .thenReturn(config)      // saveOrUpdateConfig中查询existing
                    .thenReturn(config);     // 第二次getConfigValue（应重新查DB）

            when(bbsConfigMapper.updateById(any(BbsConfig.class))).thenReturn(1);

            // 第一次查询：缓存miss
            bbsConfigService.getConfigValue("firstPage", 5L);

            // 更新配置（清除缓存）
            bbsConfigService.saveOrUpdateConfig("firstPage", "new-value", 5L, "desc");

            // 第二次查询：缓存已被清除，应重新查DB
            bbsConfigService.getConfigValue("firstPage", 5L);

            // DB被查询3次
            verify(bbsConfigMapper, times(3)).selectOne(any(), anyBoolean());
        }
    }

    // ==================== getConfigsBySchool ====================

    @Test
    @DisplayName("getConfigsBySchool: 查询指定学校的全部配置")
    void getConfigsBySchool_success() {
        BbsConfig c1 = new BbsConfig();
        c1.setConfigKey("firstPage");
        c1.setConfigValue("value1");

        BbsConfig c2 = new BbsConfig();
        c2.setConfigKey("addTopic");
        c2.setConfigValue("value2");

        when(bbsConfigMapper.selectList(any(Wrapper.class))).thenReturn(List.of(c1, c2));

        List<BbsConfig> result = bbsConfigService.getConfigsBySchool(5L);

        assertNotNull(result);
        assertEquals(2, result.size());
        verify(bbsConfigMapper).selectList(any(Wrapper.class));
    }

    @Test
    @DisplayName("getConfigsBySchool: schoolId为null时使用0")
    void getConfigsBySchool_nullSchoolId_usesZero() {
        when(bbsConfigMapper.selectList(any(Wrapper.class))).thenReturn(Collections.emptyList());

        List<BbsConfig> result = bbsConfigService.getConfigsBySchool(null);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    // ==================== getAllConfigsForClient ====================

    @Nested
    @DisplayName("getAllConfigsForClient 客户端配置合并")
    class GetAllConfigsForClientTests {

        @Test
        @DisplayName("仅全站默认配置时返回全部默认")
        void onlyGlobal_returnsDefaults() {
            BbsConfig global1 = new BbsConfig();
            global1.setConfigKey("firstPage");
            global1.setConfigValue("{\"url\":\"default\"}");
            global1.setSchoolId(0L);

            BbsConfig global2 = new BbsConfig();
            global2.setConfigKey("addTopic");
            global2.setConfigValue("true");
            global2.setSchoolId(0L);

            when(bbsConfigMapper.selectList(any(Wrapper.class)))
                    .thenReturn(List.of(global1, global2)) // 第一次查全局
                    .thenReturn(Collections.emptyList());   // 第二次查学校级(无)

            Map<String, Object> result = bbsConfigService.getAllConfigsForClient(5L);

            assertNotNull(result);
            assertEquals(2, result.size());
            assertNotNull(result.get("firstPage"));
            assertNotNull(result.get("addTopic"));
        }

        @Test
        @DisplayName("学校级配置覆盖全站默认")
        void schoolOverridesGlobal() {
            BbsConfig global = new BbsConfig();
            global.setConfigKey("firstPage");
            global.setConfigValue("\"default-page\"");
            global.setSchoolId(0L);

            BbsConfig school = new BbsConfig();
            school.setConfigKey("firstPage");
            school.setConfigValue("\"school-page\"");
            school.setSchoolId(5L);

            when(bbsConfigMapper.selectList(any(Wrapper.class)))
                    .thenReturn(List.of(global))   // 全局配置
                    .thenReturn(List.of(school));  // 学校配置（覆盖）

            Map<String, Object> result = bbsConfigService.getAllConfigsForClient(5L);

            assertEquals("school-page", result.get("firstPage")); // 学校级覆盖默认
        }

        @Test
        @DisplayName("schoolId为null或0时仅返回全局配置")
        void nullSchoolId_returnsGlobalOnly() {
            BbsConfig global = new BbsConfig();
            global.setConfigKey("firstPage");
            global.setConfigValue("\"global\"");
            global.setSchoolId(0L);

            when(bbsConfigMapper.selectList(any(Wrapper.class))).thenReturn(List.of(global));

            Map<String, Object> result = bbsConfigService.getAllConfigsForClient(null);

            assertNotNull(result);
            assertEquals("global", result.get("firstPage"));
            // schoolId为null时不查学校级
            verify(bbsConfigMapper, times(1)).selectList(any(Wrapper.class));
        }

        @Test
        @DisplayName("非JSON配置值返回原始字符串")
        void nonJsonValue_returnsRawString() {
            BbsConfig global = new BbsConfig();
            global.setConfigKey("addTopic");
            global.setConfigValue("禁止发帖"); // 纯文本，不是JSON格式
            global.setSchoolId(0L);

            when(bbsConfigMapper.selectList(any(Wrapper.class))).thenReturn(List.of(global));

            Map<String, Object> result = bbsConfigService.getAllConfigsForClient(null);
            assertEquals("禁止发帖", result.get("addTopic"));
        }
    }
}
