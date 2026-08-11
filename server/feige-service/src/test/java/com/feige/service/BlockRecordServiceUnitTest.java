package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.mapper.BlockRecordMapper;
import com.feige.service.domain.content.service.impl.BlockRecordServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 拉黑服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - toggleBlock: 不能拉黑自己/已拉黑→取消/未拉黑→拉黑
 *  - isBlocked: 查询拉黑状态
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class BlockRecordServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private BlockRecordMapper blockRecordMapper;

    @Mock
    private StringRedisTemplate redisTemplate; // BUG-P2-4: 新增 Redis 依赖

    @InjectMocks
    private BlockRecordServiceImpl blockRecordService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(blockRecordService, "baseMapper", blockRecordMapper);
    }

    // ==================== toggleBlock ====================

    @Test
    @DisplayName("toggleBlock-不能拉黑自己")
    void toggleBlock_self_throwsException() {
        assertThrows(BusinessException.class,
                () -> blockRecordService.toggleBlock("user001", "user001"));
    }

    @Test
    @DisplayName("toggleBlock-首次拉黑: 返回true+保存记录")
    void toggleBlock_firstBlock_returnsTrue() {
        when(blockRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(blockRecordMapper.insert(any(BlockRecord.class))).thenReturn(1);

        boolean result = blockRecordService.toggleBlock("user001", "user002");

        assertTrue(result);
        verify(blockRecordMapper).insert(any(BlockRecord.class));
    }

    @Test
    @DisplayName("toggleBlock-已拉黑→取消拉黑: 返回false+删除记录")
    void toggleBlock_alreadyBlocked_unblocks() {
        BlockRecord existing = new BlockRecord();
        existing.setId("block001");
        existing.setUserId("user001");
        existing.setTargetId("user002");

        when(blockRecordMapper.selectOne(any(), anyBoolean())).thenReturn(existing);
        when(blockRecordMapper.deleteById("block001")).thenReturn(1);

        boolean result = blockRecordService.toggleBlock("user001", "user002");

        assertFalse(result);
        verify(blockRecordMapper).deleteById("block001");
        verify(blockRecordMapper, never()).insert(any(BlockRecord.class));
    }

    // ==================== isBlocked ====================

    @Test
    @DisplayName("isBlocked-已拉黑返回true")
    void isBlocked_yes_returnsTrue() {
        when(blockRecordMapper.selectCount(any())).thenReturn(1L);
        assertTrue(blockRecordService.isBlocked("user001", "user002"));
    }

    @Test
    @DisplayName("isBlocked-未拉黑返回false")
    void isBlocked_no_returnsFalse() {
        when(blockRecordMapper.selectCount(any())).thenReturn(0L);
        assertFalse(blockRecordService.isBlocked("user001", "user002"));
    }
}