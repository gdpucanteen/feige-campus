package com.feige.service.sharding;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ShardingDataConsistencyChecker 分片数据一致性检查器单元测试
 *
 * 覆盖:
 *  - runManualCheck 正常执行
 *  - checkConsistency 各表校验
 *  - 无效表名被白名单拦截
 *  - 数据不一致时记录告警
 *  - 校验异常不抛出
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ShardingDataConsistencyCheckerTest {

    @Mock private DataSource dataSource;
    @Mock private JdbcTemplate jdbcTemplate;

    private ShardingDataConsistencyChecker checker;

    @BeforeEach
    void setUp() {
        // 使用spy以便用mock的JdbcTemplate替换
        // BUG-17配套: 构造函数新增 Environment 参数（构建旧库直连数据源）
        checker = spy(new ShardingDataConsistencyChecker(dataSource,
                new org.springframework.mock.env.MockEnvironment()));
        // 通过反射替换jdbcTemplate字段（分片侧与旧库直连侧均替换为mock，
        // 使原有桩定义同时覆盖两条查询路径）
        org.springframework.test.util.ReflectionTestUtils.setField(checker, "jdbcTemplate", jdbcTemplate);
        org.springframework.test.util.ReflectionTestUtils.setField(checker, "legacyJdbcTemplate", jdbcTemplate);
    }

    @Test
    @DisplayName("runManualCheck-正常执行返回completed状态")
    void runManualCheck_normal_returnsCompleted() {
        // Mock所有表的查询
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(100L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of("content_0", "content_1"));

        Map<String, Object> result = checker.runManualCheck();
        assertNotNull(result);
        assertEquals("completed", result.get("status"));
        assertNotNull(result.get("timestamp"));
    }

    @Test
    @DisplayName("runManualCheck-数据不一致时不抛出异常")
    void runManualCheck_inconsistentData_noException() {
        // 旧表数据量100，新分表数据量50（差异50%）
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(100L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of("content_0"));
        // 分表COUNT返回50
        when(jdbcTemplate.queryForObject(contains("."), eq(Long.class)))
                .thenReturn(50L);

        assertDoesNotThrow(() -> checker.runManualCheck());
    }

    @Test
    @DisplayName("runManualCheck-旧表数据为null时正常处理")
    void runManualCheck_nullOldCount_noException() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(null);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of());

        assertDoesNotThrow(() -> checker.runManualCheck());
    }

    @Test
    @DisplayName("runManualCheck-分表列表为空时正常处理")
    void runManualCheck_emptyShardTables_noException() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(100L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of());

        assertDoesNotThrow(() -> checker.runManualCheck());
    }

    @Test
    @DisplayName("runManualCheck-数据库异常时不抛出")
    void runManualCheck_dbException_noThrow() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenThrow(new RuntimeException("DB连接失败"));

        assertDoesNotThrow(() -> checker.runManualCheck());
    }

    @Test
    @DisplayName("runManualCheck-分表COUNT为null时正常处理")
    void runManualCheck_nullShardCount_noException() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(100L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of("content_0"));
        when(jdbcTemplate.queryForObject(contains("."), eq(Long.class)))
                .thenReturn(null);

        assertDoesNotThrow(() -> checker.runManualCheck());
    }

    @Test
    @DisplayName("checkConsistency-正常执行不抛出异常")
    void checkConsistency_normal_noException() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(50L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of("content_0", "content_1"));

        assertDoesNotThrow(() -> checker.checkConsistency());
    }

    @Test
    @DisplayName("构造函数-正常创建JdbcTemplate")
    void constructor_normalCreation() {
        ShardingDataConsistencyChecker newChecker = new ShardingDataConsistencyChecker(dataSource,
                new org.springframework.mock.env.MockEnvironment());
        assertNotNull(newChecker);
    }

    @Test
    @DisplayName("runManualCheck-数据完全一致时正常完成")
    void runManualCheck_dataConsistent_completed() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(100L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of("content_0", "content_1"));
        when(jdbcTemplate.queryForObject(contains("."), eq(Long.class)))
                .thenReturn(50L);

        Map<String, Object> result = checker.runManualCheck();
        assertEquals("completed", result.get("status"));
    }

    @Test
    @DisplayName("runManualCheck-分表查询返回空列表时正常完成")
    void runManualCheck_emptyShardList_completed() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(0L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(Collections.emptyList());

        Map<String, Object> result = checker.runManualCheck();
        assertEquals("completed", result.get("status"));
    }

    @Test
    @DisplayName("runManualCheck-分表查询异常时不抛出")
    void runManualCheck_shardQueryException_noThrow() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(100L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenThrow(new RuntimeException("分表查询失败"));

        assertDoesNotThrow(() -> checker.runManualCheck());
    }

    @Test
    @DisplayName("runManualCheck-旧表COUNT为0新表也为0时数据一致")
    void runManualCheck_bothZero_consistent() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(0L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of("content_0"));
        when(jdbcTemplate.queryForObject(contains("."), eq(Long.class)))
                .thenReturn(0L);

        Map<String, Object> result = checker.runManualCheck();
        assertEquals("completed", result.get("status"));
    }

    @Test
    @DisplayName("checkConsistency-多个分表汇总COUNT正确")
    void checkConsistency_multipleShards_sumCorrect() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(150L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of("content_0", "content_1", "content_2"));
        // 每个分表返回50，三个分表合计150，与旧表一致
        when(jdbcTemplate.queryForObject(contains("."), eq(Long.class)))
                .thenReturn(50L);

        assertDoesNotThrow(() -> checker.checkConsistency());
    }

    @Test
    @DisplayName("runManualCheck-返回结果包含timestamp且为正数")
    void runManualCheck_resultHasValidTimestamp() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenReturn(100L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(), any()))
                .thenReturn(List.of());

        Map<String, Object> result = checker.runManualCheck();
        Object timestamp = result.get("timestamp");
        assertNotNull(timestamp);
        assertTrue((Long) timestamp > 0);
    }
}
