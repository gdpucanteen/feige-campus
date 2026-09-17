package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.mapper.ErrandRatingMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * P1-2: 跑腿大厅排序白名单 + 金额区间过滤 单元测试
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("跑腿大厅排序查询测试")
class ErrandHallSortTest extends MybatisPlusTestBase {

    @Mock private ErrandOrderMapper orderMapper;
    @Mock private ErrandRatingMapper ratingMapper;
    @Mock private WalletService walletService;
    @Mock private MessageProducer messageProducer;
    @Mock private PaymentService paymentService;
    @Mock private StringRedisTemplate redisTemplate;
    private ErrandOrderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ErrandOrderServiceImpl(walletService, messageProducer, ratingMapper);
        ReflectionTestUtils.setField(service, "baseMapper", orderMapper);
        ReflectionTestUtils.setField(service, "paymentService", paymentService);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        lenient().when(orderMapper.selectPage(any(), any())).thenReturn(new Page<ErrandOrder>());
    }

    @SuppressWarnings("unchecked")
    private String sqlSegmentOfInvokedWrapper() {
        ArgumentCaptor<Wrapper<ErrandOrder>> captor = ArgumentCaptor.forClass(Wrapper.class);
        org.mockito.Mockito.verify(orderMapper, org.mockito.Mockito.atLeastOnce())
                .selectPage(any(), captor.capture());
        var all = captor.getAllValues();
        return all.get(all.size() - 1).getSqlSegment();
    }

    @Test
    @DisplayName("默认/最新排序应按 createTime 倒序")
    void latestSortByDefault() {
        service.pageErrandList(1, 10, 1, null);
        String sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("create_time DESC"), "应包含 create_time DESC，实际: " + sql);

        service.pageErrandList(1, 10, 1, null, ErrandOrderService.SORT_LATEST, null, null);
        sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("create_time DESC"), "显式 latest 应包含 create_time DESC，实际: " + sql);
    }

    @Test
    @DisplayName("金额最高排序应按 order_cost 倒序并以 createTime 兜底")
    void priceDescSort() {
        service.pageErrandList(1, 10, 1, null, ErrandOrderService.SORT_PRICE_DESC, null, null);
        String sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("order_cost DESC"), "应包含 order_cost DESC，实际: " + sql);
        assertTrue(sql.contains("create_time DESC"), "应包含 create_time DESC 兜底排序，实际: " + sql);
    }

    @Test
    @DisplayName("金额最低排序应按 order_cost 升序")
    void priceAscSort() {
        service.pageErrandList(1, 10, 1, null, ErrandOrderService.SORT_PRICE_ASC, null, null);
        String sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("order_cost ASC"), "应包含 order_cost ASC，实际: " + sql);
    }

    @Test
    @DisplayName("白名单外排序值应回退最新排序（防注入，不落 order_cost 列）")
    void invalidSortFallsBackToLatest() {
        service.pageErrandList(1, 10, 1, null, "order_cost; DROP TABLE bbs_errand_order--", null, null);
        String sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("create_time DESC"), "非法排序应回退 create_time DESC，实际: " + sql);
        assertFalse(sql.toUpperCase().contains("DROP"), "非法排序字符串不得进入 SQL 片段");
    }

    @Test
    @DisplayName("金额区间应生成 >= 与 <= 过滤条件")
    void costRangeFilters() {
        service.pageErrandList(1, 10, 1, null, ErrandOrderService.SORT_PRICE_DESC,
                new BigDecimal("1.00"), new BigDecimal("9.99"));
        String sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("order_cost >="), "应包含 order_cost >= 下限过滤，实际: " + sql);
        assertTrue(sql.contains("order_cost <="), "应包含 order_cost <= 上限过滤，实际: " + sql);
    }

    @Test
    @DisplayName("仅传单边金额区间应只生成对应过滤条件")
    void oneSidedCostFilter() {
        service.pageErrandList(1, 10, 1, null, null, new BigDecimal("5.00"), null);
        String sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("order_cost >="), "仅下限应生成 >= 过滤，实际: " + sql);
        assertFalse(sql.contains("order_cost <="), "未传上限不应生成 <= 过滤，实际: " + sql);
    }

    @Test
    @DisplayName("最低金额大于最高金额应抛出校验异常")
    void invalidCostRangeRejected() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.pageErrandList(
                1, 10, 1, null, null, new BigDecimal("9.99"), new BigDecimal("1.00")));
        assertEquals(com.feige.common.result.ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("旧4参签名应等价于默认最新排序")
    void legacyOverloadDelegatesToLatest() {
        assertDoesNotThrow(() -> service.pageErrandList(1, 10, 1, "代取"));
        String sql = sqlSegmentOfInvokedWrapper();
        assertTrue(sql.contains("create_time DESC"), "旧签名应等价最新排序，实际: " + sql);
    }
}
