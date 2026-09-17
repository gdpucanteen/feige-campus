package com.feige.service;

import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 跑腿订单状态机集成测试 — SpringBootTest + H2
 *
 * 与纯Mockito单元测试不同，此测试启动完整Spring上下文，
 * 使用H2内存数据库验证 发布→支付→接单→完成/取消/申诉 的完整状态机链路。
 *
 * BUG-1修复后状态机: PENDING(发布) --支付履约--> PAID(进入接单大厅) --> ACCEPTED --> FINISHED
 *
 * 运行条件: 需要H2和Spring配置，设置 INTEGRATION_TEST=true 才执行（CI默认跳过）
 */
@SpringBootTest
@ActiveProfiles("test")
@Tag("integration")
@EnabledIfEnvironmentVariable(named = "INTEGRATION_TEST", matches = "true")
class ErrandOrderServiceIntegrationTest {

    @Autowired
    private ErrandOrderService errandOrderService;

    @Autowired
    private ErrandRiderService errandRiderService;

    @Autowired
    private PaymentService paymentService;

    private ErrandOrder buildOrder(String publisherId) {
        ErrandOrder order = new ErrandOrder();
        order.setSchoolId(1);
        order.setPublisherId(publisherId);
        order.setOrderTitle("集成测试订单");
        order.setOrderContent("集成测试订单内容");
        order.setOrderKind("errand");
        order.setOrderCost(new BigDecimal("10.00"));
        return order;
    }

    /** BUG-4: 注册并通过审核的骑手 */
    private void qualifyRider(String userId) {
        if (errandRiderService.getRiderByUserId(userId) == null) {
            ErrandRider rider = new ErrandRider();
            rider.setSchoolId(1);
            errandRiderService.applyRider(rider, userId);
            errandRiderService.auditRider(rider.getId(), 1, "集成测试通过");
        }
    }

    /** BUG-1: 模拟支付履约 — PENDING → PAID（真实链路由支付回调触发） */
    private void markPaid(String orderId) {
        assertTrue(errandOrderService.updateErrandStatus(orderId, ErrandOrderState.PAID.getCode()));
    }

    /** BUG-1: 落一笔已支付且金额一致的支付记录（confirmFinish 校验依据） */
    private void insertPaidRecord(String orderId) {
        paymentService.save(new PayRecord()
                .setUserId("publisher-x")
                .setOrderNum("pay-" + orderId)
                .setAmount(new BigDecimal("10.00"))
                .setPayType("WECHAT")
                .setPayState(PayState.PAID.getCode())
                .setOrderType("ORDER")
                .setRelatedId(orderId));
    }

    @Test
    @DisplayName("集成测试: 发布订单后状态为待支付(PENDING)")
    @Transactional
    void publishErrand_thenStateIsPending() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-001"));

        assertNotNull(order.getId());
        assertEquals(ErrandOrderState.PENDING.getCode(), order.getOrderState());
        assertEquals(1, order.getIsPublic());
    }

    @Test
    @DisplayName("集成测试: 发布者不能接自己的订单")
    @Transactional
    void acceptErrand_byPublisher_throwsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-002"));

        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand(order.getId(), "publisher-002"));
    }

    @Test
    @DisplayName("集成测试: 接单后状态变为已接单(ACCEPTED)")
    @Transactional
    void acceptErrand_thenStateIsAccepted() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-003"));
        qualifyRider("rider-003");
        markPaid(order.getId());

        errandOrderService.acceptErrand(order.getId(), "rider-003");

        ErrandOrder accepted = errandOrderService.getErrandDetail(order.getId());
        assertEquals(ErrandOrderState.ACCEPTED.getCode(), accepted.getOrderState());
        assertEquals("rider-003", accepted.getApplicantId());
    }

    @Test
    @DisplayName("集成测试: 订单只能被接单一次（防并发重复接单）")
    @Transactional
    void acceptErrand_twice_secondThrowsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-004"));
        qualifyRider("rider-004a");
        qualifyRider("rider-004b");
        markPaid(order.getId());
        errandOrderService.acceptErrand(order.getId(), "rider-004a");

        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand(order.getId(), "rider-004b"));
    }

    @Test
    @DisplayName("集成测试: 未支付订单不能被接单（BUG-1 资金闭环校验）")
    @Transactional
    void acceptErrand_unpaidOrder_throwsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-004u"));
        qualifyRider("rider-004u");

        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand(order.getId(), "rider-004u"));
    }

    @Test
    @DisplayName("集成测试: 仅发布者可确认完成，完成后状态为FINISHED")
    @Transactional
    void confirmFinish_byPublisher_thenStateIsFinished() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-005"));
        qualifyRider("rider-005");
        markPaid(order.getId());
        errandOrderService.acceptErrand(order.getId(), "rider-005");
        insertPaidRecord(order.getId());

        // 骑手不能单方面确认完成
        assertThrows(BusinessException.class,
                () -> errandOrderService.confirmFinish(order.getId(), "rider-005"));

        // 发布者确认完成
        errandOrderService.confirmFinish(order.getId(), "publisher-005");
        ErrandOrder finished = errandOrderService.getErrandDetail(order.getId());
        assertEquals(ErrandOrderState.FINISHED.getCode(), finished.getOrderState());
    }

    @Test
    @DisplayName("集成测试: 无已支付记录的订单不能确认完成（BUG-1）")
    @Transactional
    void confirmFinish_withoutPaidRecord_throwsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-005n"));
        qualifyRider("rider-005n");
        markPaid(order.getId());
        errandOrderService.acceptErrand(order.getId(), "rider-005n");

        assertThrows(BusinessException.class,
                () -> errandOrderService.confirmFinish(order.getId(), "publisher-005n"));
    }

    @Test
    @DisplayName("集成测试: 待接单状态下发布者取消订单成功")
    @Transactional
    void cancelErrand_pendingState_success() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-006"));

        errandOrderService.cancelErrand(order.getId(), "publisher-006");

        ErrandOrder cancelled = errandOrderService.getErrandDetail(order.getId());
        assertEquals(ErrandOrderState.CANCELLED.getCode(), cancelled.getOrderState());
    }

    @Test
    @DisplayName("集成测试: 非发布者不能取消订单")
    @Transactional
    void cancelErrand_byNonPublisher_throwsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-007"));

        assertThrows(BusinessException.class,
                () -> errandOrderService.cancelErrand(order.getId(), "stranger-007"));
    }

    @Test
    @DisplayName("集成测试: 已取消订单不能再次接单（状态机校验）")
    @Transactional
    void acceptErrand_afterCancelled_throwsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-008"));
        qualifyRider("rider-008");
        errandOrderService.cancelErrand(order.getId(), "publisher-008");

        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand(order.getId(), "rider-008"));
    }

    @Test
    @DisplayName("集成测试: 已接单状态下不能再次接单")
    @Transactional
    void acceptErrand_alreadyAccepted_throwsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-009"));
        qualifyRider("rider-009");
        qualifyRider("rider-009b");
        markPaid(order.getId());
        errandOrderService.acceptErrand(order.getId(), "rider-009");

        // 已接单状态下再次接单应抛异常
        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand(order.getId(), "rider-009b"));
    }

    @Test
    @DisplayName("集成测试: 骑手不能取消他人订单")
    @Transactional
    void cancelErrand_byRider_throwsException() {
        ErrandOrder order = errandOrderService.publishErrand(buildOrder("publisher-010"));
        qualifyRider("rider-010");
        markPaid(order.getId());
        errandOrderService.acceptErrand(order.getId(), "rider-010");

        // 骑手不能取消订单
        assertThrows(BusinessException.class,
                () -> errandOrderService.cancelErrand(order.getId(), "rider-010"));
    }
}
