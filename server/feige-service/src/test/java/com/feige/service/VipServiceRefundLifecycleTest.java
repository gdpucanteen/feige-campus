package com.feige.service;

import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.PayRecordService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.service.VipService;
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

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * V8-R1修复(dim-offensive A-1, P0)专项: VIP 退款权益回收 CAS 生命周期。
 * <ul>
 *   <li>revokeVipForRefund: 有有效会员(state=1 且未过期) → CAS 吊销 1→3 返回 true；
 *       无有效会员 / CAS 未命中(并发过期) → 返回 false(调用方拒绝退款)。</li>
 *   <li>restoreVipRevokedForRefund: 仅 state=3 记录可恢复(幂等)；期间已重新激活/已过 expireTime → 落已过期(2)避免双活。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class VipServiceRefundLifecycleTest extends MybatisPlusTestBase {

    @Mock private PayRecordService payRecordService;
    @Mock private PayConfigService payConfigService;
    @Mock private PaymentService paymentService;

    private VipServiceImpl service;

    @BeforeEach
    void setUp() {
        service = org.mockito.Mockito.spy(new VipServiceImpl(payRecordService, payConfigService, paymentService));
    }

    private Vip vip(int state, LocalDateTime expireTime) {
        return new Vip()
                .setId("vip-1")
                .setUserId("u1")
                .setVipType(1)
                .setStartTime(LocalDateTime.now().minusDays(5))
                .setExpireTime(expireTime)
                .setState(state);
    }

    @Test
    @DisplayName("revoke: 存在生效中且未过期会员 → CAS 吊销成功返回 true")
    void revokeActiveVipReturnsTrue() {
        doReturn(vip(VipService.STATE_ACTIVE, LocalDateTime.now().plusMonths(1)))
                .when(service).getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class), anyBoolean());
        doReturn(true).when(service).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        assertTrue(service.revokeVipForRefund("u1", null));
    }

    @Test
    @DisplayName("revoke: 无有效会员(state≠1或已过期) → 返回 false，调用方应拒绝退款")
    void revokeWithoutActiveVipReturnsFalse() {
        doReturn(null).when(service).getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class), anyBoolean());

        assertFalse(service.revokeVipForRefund("u1", null));
    }

    @Test
    @DisplayName("revoke: state=1 但 expireTime 已过(定时任务未及时扫描) → 视为无有效会员，返回 false")
    void revokeExpiredButNotScannedVipReturnsFalse() {
        // 查询条件含 expireTime > now，过期记录查不到 → getOne 返回 null
        doReturn(null).when(service).getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class), anyBoolean());

        assertFalse(service.revokeVipForRefund("u1", null));
    }

    @Test
    @DisplayName("revoke: CAS 未命中(并发被过期/吊销) → 返回 false，宁可拒退不可钱退权益在")
    void revokeCasMissReturnsFalse() {
        doReturn(vip(VipService.STATE_ACTIVE, LocalDateTime.now().plusMonths(1)))
                .when(service).getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class), anyBoolean());
        doReturn(false).when(service).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        assertFalse(service.revokeVipForRefund("u1", null));
    }

    @Test
    @DisplayName("revoke: userId 为空 → 直接返回 false")
    void revokeBlankUserIdReturnsFalse() {
        assertFalse(service.revokeVipForRefund("", null));
        assertFalse(service.revokeVipForRefund(null, null));
    }

    @Test
    @DisplayName("restore: state=3 且无其他生效会员且未过期 → CAS 恢复生效(state=1)")
    void restoreRevokedVipReactivates() {
        doReturn(vip(VipService.STATE_REFUNDED, LocalDateTime.now().plusMonths(1)))
                .when(service).getById("vip-1");
        doReturn(0L).when(service).count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        doReturn(true).when(service).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        assertTrue(service.restoreVipRevokedForRefund("vip-1"));
    }

    @Test
    @DisplayName("restore: state=1(未被本流程吊销/已恢复) → 幂等返回 true，不再更新")
    void restoreNonRevokedStateIsIdempotentNoop() {
        doReturn(vip(VipService.STATE_ACTIVE, LocalDateTime.now().plusMonths(1)))
                .when(service).getById("vip-1");

        assertTrue(service.restoreVipRevokedForRefund("vip-1"));
        verify(service, never()).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    @DisplayName("restore: 退款在途期间用户已重新激活(存在其他生效会员) → 落已过期(state=2)避免双活")
    void restoreWithOtherActiveVipMarksExpired() {
        doReturn(vip(VipService.STATE_REFUNDED, LocalDateTime.now().plusMonths(1)))
                .when(service).getById("vip-1");
        doReturn(1L).when(service).count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        doReturn(true).when(service).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        assertTrue(service.restoreVipRevokedForRefund("vip-1"));
    }

    @Test
    @DisplayName("restore: record 不存在 → 幂等返回 true；vipId 为空 → 返回 false")
    void restoreMissingRecordAndBlankId() {
        doReturn(null).when(service).getById("gone");

        assertTrue(service.restoreVipRevokedForRefund("gone"));
        assertFalse(service.restoreVipRevokedForRefund(" "));
        assertFalse(service.restoreVipRevokedForRefund(null));
    }
}
