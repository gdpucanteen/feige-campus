package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.MybatisPlusTestBase;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 跑腿履约对账有界扫描单元测试（性能审计 A-P0-3: 此前无时间上限、无 LIMIT —
 * 全部历史 PAID 单每 10 分钟被整表重扫）
 *
 * 覆盖:
 *  1. 批次查询语义 — payState/orderType 过滤 + createTime 时间窗下界（新增收敛条件）
 *     + 5 分钟宽限上界 + id 游标 + id 升序
 *  2. LIMIT 分批循环 — 第一批满 RECONCILE_BATCH_SIZE 条时以最后一条 id 为游标发起第二批
 *  3. 未满批提前终止 — 第一批不足 500 条只查一次
 *  4. 批内无主跑腿单的记录全部跳过且不抛异常
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("支付对账任务 — 时间窗 + LIMIT 分批（A-P0-3）")
class PaymentReconcileBoundedScanTest extends MybatisPlusTestBase {

    @Mock private PayRecordMapper payRecordMapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private SecondhandService secondhandService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService paymentCompensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private ObjectMapper objectMapper;
    @Mock private VirtualPaymentComplianceService virtualPaymentComplianceService;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private MinorProtectionService minorProtectionService;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, weChatPayConfig, errandOrderService, secondhandService,
                walletService, userWalletService, paymentCompensationService, eventPublisher, messageProducer,
                objectMapper, virtualPaymentComplianceService, stringRedisTemplate, minorProtectionService);
        ReflectionTestUtils.setField(service, "baseMapper", payRecordMapper);
    }

    @Test
    @DisplayName("批次查询包含时间窗上下界 / payState / orderType / id 游标 / id 升序")
    void batchWrapper_semantics() {
        LocalDateTime windowStart = LocalDateTime.now().minusDays(PaymentServiceImpl.RECONCILE_WINDOW_DAYS);
        LocalDateTime graceTime = LocalDateTime.now().minusMinutes(5);
        LambdaQueryWrapper<PayRecord> wrapper = service.buildReconcileBatchWrapper(windowStart, graceTime, 12345L);

        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("payState ="), "应过滤 PAID: " + sql);
        assertTrue(sql.toUpperCase().contains("ORDERTYPE IN"), "应限定 ERRAND/ORDER: " + sql);
        // 时间窗下界是本次修复新增的收敛条件（原查询只有 createTime < graceTime）
        assertTrue(sql.contains("createTime >="), "应包含时间窗下界（7 天收敛）: " + sql);
        assertTrue(sql.contains("createTime <"), "应包含 5 分钟宽限上界: " + sql);
        assertTrue(sql.contains("id >"), "应包含 id 游标条件: " + sql);
        assertTrue(sql.toUpperCase().contains("ORDER BY ID ASC"), "应按 id 升序保证游标稳定: " + sql);

        var params = wrapper.getParamNameValuePairs().values();
        assertTrue(params.contains(windowStart), "窗口下界参数值");
        assertTrue(params.contains(graceTime), "宽限上界参数值");
        assertTrue(params.contains(12345L), "游标 id 参数值");
    }

    @Test
    @DisplayName("第一批满 500 条 → 以最后一条 id 为游标发起第二批，Page searchCount=false")
    void reconcile_fullBatch_triggersCursorSecondQuery() {
        Page<PayRecord> firstBatch = new Page<>(1, PaymentServiceImpl.RECONCILE_BATCH_SIZE, false);
        List<PayRecord> records = new ArrayList<>();
        for (long i = 1; i <= PaymentServiceImpl.RECONCILE_BATCH_SIZE; i++) {
            records.add(new PayRecord().setId(i).setOrderNum("ON" + i));
        }
        firstBatch.setRecords(records);
        Page<PayRecord> emptyBatch = new Page<>(1, PaymentServiceImpl.RECONCILE_BATCH_SIZE, false);
        emptyBatch.setRecords(List.of());
        when(payRecordMapper.selectPage(any(Page.class), any(Wrapper.class)))
                .thenReturn(firstBatch)
                .thenReturn(emptyBatch);

        int reconciled = service.reconcileErrandFulfillment();

        // errandOrderService 默认返回 null（无主跑腿单）→ 全部跳过，不推进、不抛异常
        assertEquals(0, reconciled);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Page<PayRecord>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<PayRecord>> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(payRecordMapper, times(2)).selectPage(pageCaptor.capture(), wrapperCaptor.capture());

        Page<PayRecord> p1 = pageCaptor.getAllValues().get(0);
        Page<PayRecord> p2 = pageCaptor.getAllValues().get(1);
        assertEquals(PaymentServiceImpl.RECONCILE_BATCH_SIZE, p1.getSize(), "每批 LIMIT=500");
        assertFalse(p1.searchCount(), "分批查询不得再发 COUNT");
        assertEquals(PaymentServiceImpl.RECONCILE_BATCH_SIZE, p2.getSize());
        // 第二批游标 = 第一批最后一条记录的 id
        var secondWrapper = (LambdaQueryWrapper<PayRecord>) wrapperCaptor.getAllValues().get(1);
        // 注意: MP 的条件参数在 getSqlSegment() 时才惰性注册，断言参数前先生成 SQL 片段
        String secondSql = secondWrapper.getSqlSegment();
        assertTrue(secondSql.toUpperCase().contains("ORDER BY ID ASC"), "第二批应保持 id 升序: " + secondSql);
        assertTrue(secondWrapper.getParamNameValuePairs().values().stream()
                        .anyMatch(v -> v instanceof Long l && l == 500L),
                "第二批应以第一批最后一条 id(500) 作为游标, 实际参数: "
                        + secondWrapper.getParamNameValuePairs());
    }

    @Test
    @DisplayName("第一批不足 500 条 → 只查一次即终止")
    void reconcile_partialBatch_stopsAfterSingleQuery() {
        Page<PayRecord> batch = new Page<>(1, PaymentServiceImpl.RECONCILE_BATCH_SIZE, false);
        batch.setRecords(List.of(new PayRecord().setId(1L).setOrderNum("ON1")));
        when(payRecordMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(batch);

        int reconciled = service.reconcileErrandFulfillment();

        assertEquals(0, reconciled);
        verify(payRecordMapper, times(1)).selectPage(any(Page.class), any(Wrapper.class));
    }

    @Test
    @DisplayName("空批直接返回 0，不触发对账循环")
    void reconcile_emptyBatch_returnsZero() {
        Page<PayRecord> empty = new Page<>(1, PaymentServiceImpl.RECONCILE_BATCH_SIZE, false);
        empty.setRecords(List.of());
        when(payRecordMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(empty);

        assertEquals(0, service.reconcileErrandFulfillment());
        verify(payRecordMapper, times(1)).selectPage(any(Page.class), any(Wrapper.class));
        verifyNoInteractions(errandOrderService);
    }
}
