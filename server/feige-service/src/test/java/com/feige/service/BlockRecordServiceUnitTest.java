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
import org.mockito.ArgumentCaptor;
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

    private BlockRecordServiceImpl blockRecordService;

    @BeforeEach
    void setUp() {
        blockRecordService = spy(new BlockRecordServiceImpl(redisTemplate));
        ReflectionTestUtils.setField(blockRecordService, "baseMapper", blockRecordMapper);
        lenient().when(redisTemplate.delete(anyString())).thenReturn(true);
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
        doReturn(true).when(blockRecordService).save(any(BlockRecord.class));

        boolean result = blockRecordService.toggleBlock("user001", "user002");

        assertTrue(result);
        verify(blockRecordService).save(any(BlockRecord.class));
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

    // ==================== toggleBlock 边界场景 ====================

    @Test
    @DisplayName("toggleBlock-null targetId按现状透传落库(实现仅校验不能拉黑自己)")
    void toggleBlock_nullTarget_passthroughInsert() {
        when(blockRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        doReturn(true).when(blockRecordService).save(any(BlockRecord.class));
        assertDoesNotThrow(() -> blockRecordService.toggleBlock("user001", null));
        ArgumentCaptor<BlockRecord> captor = ArgumentCaptor.forClass(BlockRecord.class);
        verify(blockRecordService).save(captor.capture());
        assertEquals("user001", captor.getValue().getUserId());
        assertNull(captor.getValue().getTargetId());
        assertEquals(1, captor.getValue().getTargetState());
    }

    @Test
    @DisplayName("toggleBlock-null userId时抛出NPE(已知行为)")
    void toggleBlock_nullUserId_throwsNPE() {
        when(blockRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        doReturn(true).when(blockRecordService).save(any(BlockRecord.class));
        assertThrows(NullPointerException.class, () -> blockRecordService.toggleBlock(null, "user002"));
    }

    @Test
    @DisplayName("toggleBlock-空字符串userId和targetId不匹配(不触发自拉黑校验)")
    void toggleBlock_emptyStrings_notSelf() {
        when(blockRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        doReturn(true).when(blockRecordService).save(any(BlockRecord.class));
        boolean result = blockRecordService.toggleBlock("", "target001");
        assertTrue(result);
    }

    // ==================== isBlocked 边界场景 ====================

    @Test
    @DisplayName("isBlocked-相同用户返回false(不能拉黑自己)")
    void isBlocked_sameUser_returnsFalse() {
        when(blockRecordMapper.selectCount(any())).thenReturn(0L);
        assertFalse(blockRecordService.isBlocked("user001", "user001"));
    }

    @Test
    @DisplayName("isBlocked-count返回0L时返回false")
    void isBlocked_zeroCount_returnsFalse() {
        when(blockRecordMapper.selectCount(any())).thenReturn(0L);
        assertFalse(blockRecordService.isBlocked("user001", "user002"));
    }

    @Test
    @DisplayName("isBlocked-count返回大于1时返回true(多条记录容错)")
    void isBlocked_multipleRecords_returnsTrue() {
        when(blockRecordMapper.selectCount(any())).thenReturn(2L);
        assertTrue(blockRecordService.isBlocked("user001", "user002"));
    }

    @Test
    @DisplayName("toggleBlock-Redis缓存失效调用验证")
    void toggleBlock_invalidatesRedisCache() {
        when(blockRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        doReturn(true).when(blockRecordService).save(any(BlockRecord.class));
        // 显式设置mock，避免跨测试状态泄漏导致flaky
        org.mockito.Mockito.reset(redisTemplate);
        when(redisTemplate.delete(anyString())).thenReturn(true);

        blockRecordService.toggleBlock("user001", "user002");

        // 验证Redis缓存被失效
        verify(redisTemplate).delete("feige:block:list:user001");
    }
}