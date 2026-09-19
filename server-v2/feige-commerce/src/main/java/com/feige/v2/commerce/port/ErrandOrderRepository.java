package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 跑腿订单仓储端口。写路径与二手一致：条件 + version CAS，影响行数为 0 即并发抢单失败。
 */
public interface ErrandOrderRepository {

    Optional<ErrandOrder> findById(PublicId orderId);

    default Optional<ErrandOrder> findByIdInTenant(PublicId orderId, long tenantId) {
        return findById(orderId).filter(order -> {
            if (order.tenantId() != tenantId) {
                throw ErrorCode.TENANT_MISMATCH.of("订单 " + orderId + " 不属于租户 " + tenantId);
            }
            return true;
        });
    }

    boolean insert(ErrandOrder order);

    boolean compareAndSet(ErrandOrder next, ErrandOrderState expectedState, long expectVersion);

    Optional<ErrandOrder> findByOrderNo(long tenantId, String orderNo);

    /**
     * 统计该骑手在 {@code [from, to)} 内已接单的订单数（按 {@code accepted_at} 事实计）。
     *
     * <p>这是"当日接单量"的唯一来源：{@code AcceptErrand.acceptedCountToday} 明确禁止由客户端自报
     * （V1 就是靠请求体里的计数绕开配额）。租户 + 骑手 + 时间窗三个条件同时成立才计数，
     * 跨校同 ID 的骑手不会互相顶掉配额。
     */
    int countAcceptedBetween(long tenantId, PublicId riderId, Instant from, Instant to);

    /**
     * 我发布的（{@code PUBLISHER}）/ 我接的（{@code RIDER}）跑腿订单，按 ID 升序游标翻页
     * （UUIDv7 即创建序，与二手 {@code SecondhandOrderRepository.findPageByParty} 同一条游标语义）。
     *
     * <p>租户与当事人两个条件同时进 {@code WHERE}，缺一不可：只按 {@code rider_id} 查会让任一订单号
     * 跨校可读，只按租户查又翻不出"我的"。契约的 {@code state} 过滤这里不提供——
     * {@code ErrandOrderState} 是订单/付款/结算三轴的展示派生值，且域内多一个 {@code EXPIRED}
     * （契约枚举里没有），拿契约值去谓词 {@code order_state} 会静默返回错集。
     */
    CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId, String cursor,
                                            int pageSize);

    /** 列表的角色视角：同一条订单在下单人与骑手两侧的时间线不同。 */
    enum PartyRole {
        PUBLISHER, RIDER
    }

    /** 无人接单超时扫描。 */
    CursorPage<ErrandOrder> findPaidUnacceptedBefore(Instant paidBefore, String cursor, int limit);

    /** 未付款超时扫描。 */
    CursorPage<ErrandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit);

    /** 送达后用户未确认、需到期强制完成的扫描。 */
    CursorPage<ErrandOrder> findDeliveredBefore(Instant deliveredBefore, String cursor, int limit);

    /** 结算命令已生成但未收到回执、或回执丢失的恢复扫描。 */
    CursorPage<ErrandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor, int limit);
}
