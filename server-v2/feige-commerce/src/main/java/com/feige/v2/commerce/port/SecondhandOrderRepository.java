package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 二手订单仓储端口。
 *
 * <p>{@link #compareAndSet} 是状态机唯一的落库通道：调用方必须把"期望状态 + 期望版本"原样带到
 * {@code WHERE order_state = ? AND version = ?}，影响行数为 0 就是并发失败，绝不允许退化成
 * 读—改—写。审计与 Outbox 必须与 CAS 同事务，否则又回到 V1 的 {@code afterCommit} 履约老路。
 */
public interface SecondhandOrderRepository {

    Optional<SecondhandOrder> findById(PublicId orderId);

    /** 租户内读取：跨校访问必须走显式的平台视图方法，避免遗漏隔离。 */
    default Optional<SecondhandOrder> findByIdInTenant(PublicId orderId, long tenantId) {
        return findById(orderId).filter(order -> {
            if (order.tenantId() != tenantId) {
                throw ErrorCode.TENANT_MISMATCH.of("订单 " + orderId + " 不属于租户 " + tenantId);
            }
            return true;
        });
    }

    /** 插入新单；主键或订单号冲突返回 false，由上层按幂等重放处理。 */
    boolean insert(SecondhandOrder order);

    boolean compareAndSet(SecondhandOrder next, TradeOrderState expectedState, long expectVersion);

    Optional<SecondhandOrder> findByOrderNo(long tenantId, String orderNo);

    /**
     * ?????????????????????????????????????????
     * ????????????? tenant/listing/party???????????????????
     */
    default boolean existsByListingAndParty(long tenantId, PublicId listingId, PublicId partyId) {
        // ???????????????????/???????????????
        return false;
    }

    /**
     * 我参与的二手订单（买家侧"我买到的" / 卖家侧"我卖出的"），按 ID 升序游标翻页
     * （UUIDv7 即创建序；与超时扫描同向，复用同一条 {@code ID > cursor} 游标语义）。
     *
     * <p>租户与当事人两个条件同时进 {@code WHERE}：只按 {@code buyer_id}/{@code seller_id} 查会让
     * 任一订单号跨校可读，只按租户查又翻不出"我的"。契约的 {@code state} 过滤这里不提供——
     * 契约的 {@code SecondhandOrderState} 是五轴（订单/支付/发货/担保/结算）的展示派生值
     * （AWAITING_PAYMENT、CONFIRMED、REFUND_REQUESTED 都不是 {@code order_state} 的取值），
     * 拿它去谓词 {@code order_state} 会静默返回错集。
     */
    /**
     * 用户二手订单统计（V45 档案）：买家/卖家两视角的累计与完成数。
     * 聚合口径与 findPageByParty 的租户谓词一致；完成 = orderState=COMPLETED。
     */
    OrderStats orderStatsFor(long tenantId, PublicId userId);

    /** 档案统计视图（有界数字，不携带任何行内容）。 */
    record OrderStats(long buyerTotal, long buyerCompleted, long sellerTotal, long sellerCompleted) {
    }

    CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId, String cursor,
                                                int pageSize);

    /** 订单列表的角色视角：同一条订单在买卖双方各自的时间线不同。 */
    enum PartyRole {
        BUYER, SELLER
    }

    /** 未付款超时扫描：按创建时间游标推进，禁用 offset 分页避免边扫边漏。 */
    CursorPage<SecondhandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit);

    /** 发货后待自动确认收货扫描：按发货时间游标推进。 */
    CursorPage<SecondhandOrder> findShippedBefore(Instant shippedBefore, String cursor, int limit);

    /** 已付款但卖家未发货的超时扫描（买家无责取消 + 自动退款）。 */
    CursorPage<SecondhandOrder> findPaidNotShippedBefore(Instant paidBefore, String cursor, int limit);

    /** 已具备放款条件但命令尚未投递的扫描（进程在投递前崩溃后的恢复入口）。 */
    CursorPage<SecondhandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor, int limit);

    /** 待退款审核但命令未投递的扫描。 */
    CursorPage<SecondhandOrder> findPendingRefundBefore(Instant requestedBefore, String cursor, int limit);
}
