package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.service.impl.SchoolServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 学校服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - getSchoolList: 有appId过滤/无appId查全部
 *  - searchSchool: 关键词搜索/appId过滤
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SchoolServiceUnitTest extends MybatisPlusTestBase {

    @Mock private SchoolMapper schoolMapper;

    private SchoolServiceImpl schoolService;

    @BeforeEach
    void setUp() {
        schoolService = new SchoolServiceImpl(new com.feige.service.config.SchoolEncryptConfig());
        ReflectionTestUtils.setField(schoolService, "baseMapper", schoolMapper);
        lenient().when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());
    }

    // ==================== getSchoolList ====================

    @Nested
    @DisplayName("getSchoolList 获取学校列表")
    class GetSchoolListTests {

        @Test
        @DisplayName("有appId时按appId过滤")
        void withAppId_filterByAppId() {
            School s1 = new School();
            s1.setSchoolName("学校A");
            when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(List.of(s1));

            List<School> result = schoolService.getSchoolList("wx_app_001");

            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("无appId时查全部启用学校")
        void noAppId_returnsAll() {
            School s1 = new School();
            s1.setSchoolName("学校A");
            School s2 = new School();
            s2.setSchoolName("学校B");
            when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(List.of(s1, s2));

            List<School> result = schoolService.getSchoolList(null);

            assertNotNull(result);
            assertEquals(2, result.size());
        }

        @Test
        @DisplayName("空字符串appId时查全部(等同于null)")
        void emptyAppId_returnsAll() {
            when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

            List<School> result = schoolService.getSchoolList("");
            assertNotNull(result);
            assertTrue(result.isEmpty());
        }
    }

    // ==================== searchSchool ====================

    @Nested
    @DisplayName("searchSchool 搜索学校")
    class SearchSchoolTests {

        @Test
        @DisplayName("有关键词时按校名模糊搜索")
        void withKeyword_searchByName() {
            School s1 = new School();
            s1.setSchoolName("北京大学");
            when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(List.of(s1));

            List<School> result = schoolService.searchSchool(null, "北京");

            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("有appId+关键词双重过滤")
        void withAppIdAndKeyword_success() {
            when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

            List<School> result = schoolService.searchSchool("wx_app_001", "清华");
            assertNotNull(result);
        }

        @Test
        @DisplayName("无关键词无appId时查全部启用学校")
        void noParams_returnsAll() {
            when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

            List<School> result = schoolService.searchSchool(null, null);
            assertNotNull(result);
        }
    }

    // ==================== getSchoolList 边界场景 ====================

    @Test
    @DisplayName("getSchoolList: 返回多个学校时列表完整")
    void getSchoolList_multipleSchools() {
        School s1 = new School();
        s1.setSchoolName("学校A");
        School s2 = new School();
        s2.setSchoolName("学校B");
        School s3 = new School();
        s3.setSchoolName("学校C");
        when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(List.of(s1, s2, s3));

        List<School> result = schoolService.getSchoolList("wx_app_001");
        assertEquals(3, result.size());
    }

    @Test
    @DisplayName("getSchoolList: null appId时返回全部(不按appId过滤)")
    void getSchoolList_nullAppId() {
        when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());
        List<School> result = schoolService.getSchoolList(null);
        assertNotNull(result);
    }

    @Test
    @DisplayName("公共学校列表不应解密并缓存 appSecret")
    void getSchoolList_keepsStoredSecretOutOfPublicCache() {
        School stored = new School().setAppSecret("ENC:stored-ciphertext");
        when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(List.of(stored));

        List<School> result = schoolService.getSchoolList(null);

        assertEquals("ENC:stored-ciphertext", result.get(0).getAppSecret());
    }

    @Test
    @DisplayName("公开学校列表仅返回正常状态")
    void publicSchoolQueries_filterNormalState() {
        schoolService.getSchoolList(null);
        schoolService.searchSchool(null, null);

        var captor = org.mockito.ArgumentCaptor.forClass(Wrapper.class);
        verify(schoolMapper, times(2)).selectList(captor.capture());
        for (Wrapper<?> wrapper : captor.getAllValues()) {
            String sqlSegment = wrapper.getSqlSegment();
            Map<String, Object> params = ((com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) wrapper)
                    .getParamNameValuePairs();
            assertTrue(sqlSegment.contains("state ="), "public school query must filter by state");
            assertTrue(params.values().stream().anyMatch(value -> "0".equals(String.valueOf(value))),
                    "public school query must filter state=0");
            assertFalse(params.values().stream().anyMatch(value -> "1".equals(String.valueOf(value))),
                    "public school query must not filter disabled state=1");
        }
    }

    // ==================== searchSchool 边界场景 ====================

    @Test
    @DisplayName("searchSchool: 空关键词时等同于null")
    void searchSchool_emptyKeyword() {
        when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());
        List<School> result = schoolService.searchSchool(null, "");
        assertNotNull(result);
    }

    @Test
    @DisplayName("searchSchool: 特殊字符关键词安全查询")
    void searchSchool_specialChars() {
        when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());
        List<School> result = schoolService.searchSchool(null, "%;--DROP");
        assertNotNull(result);
    }

    @Test
    @DisplayName("searchSchool: 返回多个匹配结果")
    void searchSchool_multipleMatches() {
        School s1 = new School();
        s1.setSchoolName("北京大学");
        School s2 = new School();
        s2.setSchoolName("北京航空航天大学");
        when(schoolMapper.selectList(any(Wrapper.class))).thenReturn(List.of(s1, s2));

        List<School> result = schoolService.searchSchool(null, "北京");
        assertEquals(2, result.size());
    }

    @Test
    @DisplayName("updateById 接收管理端掩码时保留原密钥")
    void updateById_maskedSecret_doesNotOverwrite() {
        when(schoolMapper.updateById(any(School.class))).thenReturn(1);

        School update = new School().setSchoolId(1).setSchoolName("新名称")
                .setAppSecret("abcd****wxyz");
        schoolService.updateById(update);

        assertNull(update.getAppSecret());
        verify(schoolMapper).updateById(update);
    }
}
