package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.PayRecordService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.mapper.VipMapper;
import com.feige.service.domain.user.service.impl.VipServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * VipService 覆盖补齐：会员查询过期标记、过期状态CAS更新、
 * 激活全链路（订单校验/金额校验/抢占/重复激活/超额退款）、isVip
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class VipServiceCoverageTest extends MybatisPlusTestBase {

    @Mock private PayRecordService payRecordService;
    @Mock private PayConfigService payConfigService;
    @Mock private PaymentService paymentService;
    @Mock private VipMapper vipMapper;

    private VipServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new VipServiceImpl(payRecordService, payConfigService, paymentService));
        ReflectionTestUtils.setField(service, "baseMapper", vipMapper);
        when(payConfigService.getVipPrices()).thenReturn(new BigDecimal[]{
                BigDecimal.ZERO, new BigDecimal("10"), new BigDecimal("25"), new BigDecimal("88")});
    }

    private Vip vip(String userId, int state, LocalDateTime expire) {
        Vip v = new Vip();
        v.setId("vip1");
        v.setUserId(userId);
        v.setState(state);
        v.setExpireTime(expire);
        return v;
    }

    private PayRecord paidRecord(String orderNum, String userId, String amount) {
        PayRecord r = new PayRecord();
        r.setOrderNum(orderNum);
        r.setUserId(userId);
        r.setAmount(new BigDecimal(amount));
        r.setPayState(PayState.PAID.getCode());
        return r;
    }

    @Test
    @DisplayName("getMyVip 已过期会员应在返回对象中标记为已过期")
    void getMyVip_marksExpired() {
        doReturn(vip("u1", 1, LocalDateTime.now().minusDays(1))).when(service).getOne(any(Wrapper.class), eq(false));
        Vip result = service.getMyVip("u1");
        assertEquals(2, result.getState());
    }

    @Test
    @DisplayName("getMyVip 未过期会员状态不变")
    void getMyVip_activeUnchanged() {
        doReturn(vip("u1", 1, LocalDateTime.now().plusDays(1))).when(service).getOne(any(Wrapper.class), eq(false));
        assertEquals(1, service.getMyVip("u1").getState());
    }

    @Test
    @DisplayName("getMyVip 无记录返回 null")
    void getMyVip_nullVip() {
        doReturn(null).when(service).getOne(any(Wrapper.class), eq(false));
        assertNull(service.getMyVip("u1"));
    }

    @Test
    @DisplayName("expireVipIfNeeded 过期应 CAS 更新状态")
    void expireVipIfNeeded_expiredUpdated() {
        doReturn(vip("u1", 1, LocalDateTime.now().minusHours(1))).when(service).getOne(any(Wrapper.class), eq(false));
        doReturn(true).when(service).update(any(Wrapper.class));
        service.expireVipIfNeeded("u1");
        verify(service).update(any(Wrapper.class));
    }

    @Test
    @DisplayName("expireVipIfNeeded 未过期不更新")
    void expireVipIfNeeded_notExpiredSkipped() {
        doReturn(vip("u1", 1, LocalDateTime.now().plusHours(1))).when(service).getOne(any(Wrapper.class), eq(false));
        service.expireVipIfNeeded("u1");
        verify(service, never()).update(any(Wrapper.class));
    }

    @Test
    @DisplayName("isVip 有效会员返回 true")
    void isVip_trueForActive() {
        doReturn(vip("u1", 1, LocalDateTime.now().plusDays(1))).when(service).getOne(any(Wrapper.class), eq(false));
        assertTrue(service.isVip("u1"));
        doReturn(vip("u1", 2, null)).when(service).getOne(any(Wrapper.class), eq(false));
        assertFalse(service.isVip("u1"));
    }

    @Test
    @DisplayName("activateVip 参数与订单校验分支")
    void activateVip_validationBranches() {
        assertThrows(BusinessException.class, () -> service.activateVip("u1", 0, "o1"));
        assertThrows(BusinessException.class, () -> service.activateVip("u1", 4, "o1"));
        assertThrows(BusinessException.class, () -> service.activateVip("u1", 1, " "));
        when(payRecordService.getByOrderNum("o1", "u1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.activateVip("u1", 1, "o1"));
        PayRecord unpaid = paidRecord("o1", "u1", "10");
        unpaid.setPayState(0);
        when(payRecordService.getByOrderNum("o2", "u1")).thenReturn(unpaid);
        assertThrows(BusinessException.class, () -> service.activateVip("u1", 1, "o2"));
        PayRecord underpaid = paidRecord("o3", "u1", "5");
        when(payRecordService.getByOrderNum("o3", "u1")).thenReturn(underpaid);
        assertThrows(BusinessException.class, () -> service.activateVip("u1", 1, "o3"));
    }

    @Test
    @DisplayName("activateVip 订单被占用应拒绝")
    void activateVip_claimFailedRejected() {
        when(payRecordService.getByOrderNum("o1", "u1")).thenReturn(paidRecord("o1", "u1", "10"));
        when(payRecordService.claimIfUnused(eq("o1"), eq("u1"), anyString())).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.activateVip("u1", 1, "o1"));
    }

    @Test
    @DisplayName("activateVip 已有生效会员应回滚抢占标记")
    void activateVip_existingActiveRollsBackClaim() {
        PayRecord record = paidRecord("o1", "u1", "10");
        when(payRecordService.getByOrderNum("o1", "u1")).thenReturn(record);
        when(payRecordService.claimIfUnused(eq("o1"), eq("u1"), anyString())).thenReturn(true);
        when(vipMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.activateVip("u1", 1, "o1"));
        verify(payRecordService).saveRelatedId(record);
        assertNull(record.getRelatedId());
    }

    @Test
    @DisplayName("activateVip 年卡成功激活并标记订单")
    void activateVip_yearCardSuccess() {
        PayRecord record = paidRecord("o1", "u1", "88");
        when(payRecordService.getByOrderNum("o1", "u1")).thenReturn(record);
        when(payRecordService.claimIfUnused(eq("o1"), eq("u1"), anyString())).thenReturn(true);
        when(vipMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(1);

        Vip vip = service.activateVip("u1", 3, "o1");
        assertEquals(3, vip.getVipType());
        assertEquals(1, vip.getState());
        assertEquals(vip.getId(), record.getRelatedId());
        verify(payRecordService).saveRelatedId(record);
    }

    @Test
    @DisplayName("activateVip 超额支付应触发差额退款")
    void activateVip_overpaymentRefunded() {
        PayRecord record = paidRecord("o1", "u1", "100");
        when(payRecordService.getByOrderNum("o1", "u1")).thenReturn(record);
        when(payRecordService.claimIfUnused(eq("o1"), eq("u1"), anyString())).thenReturn(true);
        when(vipMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(1);
        when(paymentService.refundWithOrderNum(new BigDecimal("90"), "o1")).thenReturn(1);

        service.activateVip("u1", 1, "o1");
        verify(paymentService).refundWithOrderNum(new BigDecimal("90"), "o1");
    }

    @Test
    @DisplayName("activateVip 超额退款失败与异常均应继续")
    void activateVip_refundFailureTolerated() {
        PayRecord record = paidRecord("o1", "u1", "100");
        when(payRecordService.getByOrderNum("o1", "u1")).thenReturn(record);
        when(payRecordService.claimIfUnused(eq("o1"), eq("u1"), anyString())).thenReturn(true);
        when(vipMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(1);
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString())).thenReturn(0);
        assertDoesNotThrow(() -> service.activateVip("u1", 1, "o1"));
        when(paymentService.refundWithOrderNum(any(BigDecimal.class), anyString()))
                .thenThrow(new RuntimeException("refund down"));
        assertDoesNotThrow(() -> service.activateVip("u1", 1, "o1"));
    }
}
