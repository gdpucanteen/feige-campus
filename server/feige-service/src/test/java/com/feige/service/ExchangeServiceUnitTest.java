package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.trade.entity.ExchangeItem;
import com.feige.service.domain.trade.entity.ExchangeRecord;
import com.feige.service.domain.trade.mapper.ExchangeItemMapper;
import com.feige.service.domain.trade.mapper.ExchangeRecordMapper;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.trade.service.impl.ExchangeServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.TestInstance;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 积分兑换服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - redeem: 正常兑换(CAS扣库存+扣积分+写记录)
 *  - redeem: 商品不存在/已下架/库存不足/兑换上限/CAS并发失败/积分配置异常
 *  - redeem: BUG-8 限购Redis原子占位（占位成功/超限拒绝）
 *  - adminToggleItem: CAS原子切换上架/下架
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ExchangeServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private ExchangeItemMapper exchangeItemMapper;
    @Mock
    private ExchangeRecordMapper exchangeRecordMapper;
    @Mock
    private ScoreRecordService scoreRecordService;
    @Mock
    private StringRedisTemplate redisTemplate;

    @InjectMocks
    private ExchangeServiceImpl exchangeService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(exchangeService, "baseMapper", exchangeItemMapper);
        ReflectionTestUtils.setField(exchangeService, "exchangeItemMapper", exchangeItemMapper);
        ReflectionTestUtils.setField(exchangeService, "exchangeRecordMapper", exchangeRecordMapper);
        ReflectionTestUtils.setField(exchangeService, "scoreRecordService", scoreRecordService);
        ReflectionTestUtils.setField(exchangeService, "redisTemplate", redisTemplate);
        // BUG-P2-19修复: redeem 内部调用 getUserScore 校验积分余额
        lenient().when(scoreRecordService.getUserScore(any())).thenReturn(100);
        // BUG-8: Redis Lua 限购占位默认成功(返回占用后的计数值)
        lenient().when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(1L);
    }

    // ==================== redeem ====================

    @Test
    @DisplayName("redeem-正常兑换: CAS扣库存+同步扣积分+写记录")
    void redeem_normal_success() {
        String userId = "user001";
        Long itemId = 1L;
        ExchangeItem item = new ExchangeItem();
        item.setId(itemId);
        item.setName("测试商品");
        item.setIsActive(1);
        item.setStock(10);
        item.setPointsRequired(50);
        item.setLimitPerUser(3);

        when(exchangeItemMapper.selectById(itemId)).thenReturn(item);
        when(exchangeRecordMapper.selectCount(any())).thenReturn(0L);
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(1);
        when(exchangeRecordMapper.insert(any(ExchangeRecord.class))).thenReturn(1);

        ExchangeRecord result = exchangeService.redeem(userId, itemId);

        assertNotNull(result);
        assertEquals(userId, result.getUserId());
        assertEquals(itemId, result.getItemId());
        assertEquals(50, result.getPointsSpent());
        assertEquals("completed", result.getStatus());
        // P1修复: 验证同步调用 redeemScore（而非异步事件）
        verify(scoreRecordService).redeemScore(eq(userId), eq(50), contains("测试商品"));
    }

    @Test
    @DisplayName("redeem-商品不存在时抛出NOT_FOUND")
    void redeem_itemNotFound_throwsException() {
        when(exchangeItemMapper.selectById(any())).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 999L));
        assertTrue(ex.getMessage().contains("商品不存在"));
        verify(scoreRecordService, never()).redeemScore(any(), anyInt(), any());
    }

    @Test
    @DisplayName("redeem-商品已下架时抛出异常")
    void redeem_itemInactive_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(0);
        when(exchangeItemMapper.selectById(any())).thenReturn(item);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 1L));
        assertTrue(ex.getMessage().contains("已下架"));
    }

    @Test
    @DisplayName("redeem-库存为0时抛出异常")
    void redeem_zeroStock_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(1);
        item.setStock(0);
        when(exchangeItemMapper.selectById(any())).thenReturn(item);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 1L));
        assertTrue(ex.getMessage().contains("库存不足"));
    }

    @Test
    @DisplayName("redeem-达到兑换上限时抛出异常")
    void redeem_limitExceeded_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(1);
        item.setStock(10);
        item.setPointsRequired(50);
        item.setLimitPerUser(1);

        when(exchangeItemMapper.selectById(any())).thenReturn(item);
        when(exchangeRecordMapper.selectCount(any())).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 1L));
        assertTrue(ex.getMessage().contains("兑换上限"));
    }

    @Test
    @DisplayName("redeem-BUG-8: Redis Lua 占位返回-1(并发超限)时拒绝兑换")
    void redeem_redisQuotaExceeded_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(1);
        item.setStock(10);
        item.setPointsRequired(50);
        item.setLimitPerUser(3);

        when(exchangeItemMapper.selectById(any())).thenReturn(item);
        when(exchangeRecordMapper.selectCount(any())).thenReturn(0L);
        // 并发下 Lua 检查+自增判定超限 → -1
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(Object[].class))).thenReturn(-1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 1L));
        assertTrue(ex.getMessage().contains("兑换上限"));
        // 拒绝后不得扣库存/扣积分/写记录
        verify(exchangeItemMapper, never()).update(isNull(), any());
        verify(scoreRecordService, never()).redeemScore(any(), anyInt(), any());
        verify(exchangeRecordMapper, never()).insert(any(ExchangeRecord.class));
    }

    @Test
    @DisplayName("redeem-CAS并发失败时抛出异常(库存已被抢完)")
    void redeem_casFailed_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(1);
        item.setStock(1);
        item.setPointsRequired(50);
        item.setLimitPerUser(3);

        when(exchangeItemMapper.selectById(any())).thenReturn(item);
        when(exchangeRecordMapper.selectCount(any())).thenReturn(0L);
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 1L));
        assertTrue(ex.getMessage().contains("并发兑换失败"));
        verify(scoreRecordService, never()).redeemScore(any(), anyInt(), any());
    }

    @Test
    @DisplayName("redeem-积分配置异常(pointsRequired=0)时抛出异常")
    void redeem_invalidPointsConfig_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(1);
        item.setStock(10);
        item.setPointsRequired(0);
        item.setLimitPerUser(3);

        when(exchangeItemMapper.selectById(any())).thenReturn(item);
        when(exchangeRecordMapper.selectCount(any())).thenReturn(0L);

        assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 1L));
    }

    @Test
    @DisplayName("redeem-积分配置为null时抛出异常(NPE防护)")
    void redeem_nullPointsConfig_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(1);
        item.setStock(10);
        item.setPointsRequired(null);
        item.setLimitPerUser(3);

        when(exchangeItemMapper.selectById(any())).thenReturn(item);
        when(exchangeRecordMapper.selectCount(any())).thenReturn(0L);

        assertThrows(BusinessException.class,
                () -> exchangeService.redeem("user001", 1L));
    }

    // ==================== adminToggleItem ====================

    @Test
    @DisplayName("adminToggleItem-上架→下架: CAS成功返回'已下架'")
    void adminToggleItem_activeToInactive_success() {
        ExchangeItem item = new ExchangeItem();
        item.setId(1L);
        item.setIsActive(1);
        when(exchangeItemMapper.selectById(1L)).thenReturn(item);
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(1);

        String result = exchangeService.adminToggleItem(1L);
        assertEquals("已下架", result);
    }

    @Test
    @DisplayName("adminToggleItem-下架→上架: CAS成功返回'已上架'")
    void adminToggleItem_inactiveToActive_success() {
        ExchangeItem item = new ExchangeItem();
        item.setId(1L);
        item.setIsActive(0);
        when(exchangeItemMapper.selectById(1L)).thenReturn(item);
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(1);

        String result = exchangeService.adminToggleItem(1L);
        assertEquals("已上架", result);
    }

    @Test
    @DisplayName("adminToggleItem-商品不存在时抛出NOT_FOUND")
    void adminToggleItem_notFound_throwsException() {
        when(exchangeItemMapper.selectById(any())).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> exchangeService.adminToggleItem(999L));
    }

    @Test
    @DisplayName("adminToggleItem-CAS失败时抛出异常(并发竞态)")
    void adminToggleItem_casFailed_throwsException() {
        ExchangeItem item = new ExchangeItem();
        item.setIsActive(1);
        when(exchangeItemMapper.selectById(1L)).thenReturn(item);
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class,
                () -> exchangeService.adminToggleItem(1L));
    }

    @Test
    void adminCreateItem_defaultsFieldsAndPersists() {
        ExchangeItem item = new ExchangeItem().setName("badge").setPointsRequired(25);
        when(exchangeItemMapper.insert(any(ExchangeItem.class))).thenReturn(1);

        ExchangeItem result = exchangeService.adminCreateItem(item);

        assertSame(item, result);
        assertEquals(0, item.getStock());
        assertEquals(1, item.getIsActive());
        assertEquals(1, item.getLimitPerUser());
        assertNotNull(item.getCreateTime());
        verify(exchangeItemMapper).insert(item);
    }

    @Test
    void adminCreateItem_rejectsMissingOrNonPositivePoints() {
        assertThrows(BusinessException.class,
                () -> exchangeService.adminCreateItem(new ExchangeItem()));
        assertThrows(BusinessException.class,
                () -> exchangeService.adminCreateItem(new ExchangeItem().setPointsRequired(0)));
        verify(exchangeItemMapper, never()).insert((ExchangeItem) any());
    }

    @Test
    void adminUpdateItem_rejectsNegativeStockAndPoints() {
        assertThrows(BusinessException.class,
                () -> exchangeService.adminUpdateItem(1L, new ExchangeItem().setStock(-1)));
        assertThrows(BusinessException.class,
                () -> exchangeService.adminUpdateItem(1L, new ExchangeItem().setPointsRequired(0)));
        verify(exchangeItemMapper, never()).update(isNull(), any());
    }

    @Test
    void adminDeleteItem_requiresExistingItemAndUsesLogicalDelete() {
        when(exchangeItemMapper.selectById(1L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> exchangeService.adminDeleteItem(1L));

        ExchangeItem item = new ExchangeItem().setId(1L).setIsActive(1).setName("badge");
        when(exchangeItemMapper.selectById(1L)).thenReturn(item);
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> exchangeService.adminDeleteItem(1L));
        verify(exchangeItemMapper).update(isNull(), any());
    }

    @Test
    void pagingMethodsDelegateWithRequestedScopeAndReturnPage() {
        Page<ExchangeItem> items = new Page<>(2, 5);
        items.setTotal(1);
        when(exchangeItemMapper.selectPage(any(), any())).thenReturn(items);
        assertSame(items, exchangeService.pageActiveItems(2, 5, 7));
        assertSame(items, exchangeService.adminPageItems(2, 5));

        Page<ExchangeRecord> records = new Page<>(1, 10);
        records.setTotal(2);
        when(exchangeRecordMapper.selectPage(any(), any())).thenReturn(records);
        assertSame(records, exchangeService.pageUserRecords(1, 10, "user001"));
        assertSame(records, exchangeService.adminPageRecords(1, 10));
        verify(exchangeItemMapper, times(2)).selectPage(any(), any());
        verify(exchangeRecordMapper, times(2)).selectPage(any(), any());
    }

    @Test
    void pageActiveItemsAllowsGlobalScopeWhenSchoolMissing() {
        Page<ExchangeItem> page = new Page<>(1, 10);
        when(exchangeItemMapper.selectPage(any(), any())).thenReturn(page);
        assertSame(page, exchangeService.pageActiveItems(1, 10, null));
        assertSame(page, exchangeService.pageActiveItems(1, 10, 0));
        verify(exchangeItemMapper, times(2)).selectPage(any(), any());
    }

    @Test
    void adminUpdateItemPersistsAllowedFieldsAndDeleteReportsCasFailure() {
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(1);
        exchangeService.adminUpdateItem(3L, new ExchangeItem().setName("updated").setStock(4)
                .setPointsRequired(20).setIsActive(1).setLimitPerUser(2).setImageUrl("img"));
        verify(exchangeItemMapper).update(isNull(), any());

        ExchangeItem existing = new ExchangeItem().setId(3L).setIsActive(1).setName("updated");
        when(exchangeItemMapper.selectById(3L)).thenReturn(existing);
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> exchangeService.adminDeleteItem(3L));
    }

    @Test
    void adminToggleItemTreatsNullActiveAsInactive() {
        when(exchangeItemMapper.selectById(4L)).thenReturn(new ExchangeItem().setId(4L).setIsActive(null));
        when(exchangeItemMapper.update(isNull(), any())).thenReturn(1);
        assertEquals("已上架", exchangeService.adminToggleItem(4L));
    }
}
