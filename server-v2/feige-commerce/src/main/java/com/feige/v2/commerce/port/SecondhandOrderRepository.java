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

    /** 租户内读取：持久化适配器必须在 SQL 限定 id/tenant；跨校与不存在统一返回空。 */
    default Optional<SecondhandOrder> findByIdInTenant(PublicId orderId, long tenantId) {
        return findById(orderId).filter(order -> order.tenantId() == tenantId);
    }

    /** Tenant-scoped locking read for cross-domain workflows that must serialize with source invalidation. */
    default Optional<SecondhandOrder> findByIdInTenantForUpdate(PublicId orderId, long tenantId) {
        return findByIdInTenant(orderId, tenantId);
    }

    /** 插入新单；主键或订单号冲突返回 false，由上层按幂等重放处理。 */
    boolean insert(SecondhandOrder order);

    boolean compareAndSet(SecondhandOrder next, TradeOrderState expectedState, long expectVersion);

    /** 同一买家在本校的下单事务串行，直到事务完成才释放。 */
    default void lockBuyerReservations(long tenantId, PublicId buyerId) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("买家库存占用锁未配置");
    }

    /** 已占用且尚未开始履约的库存数量，作新订单准入使用。 */
    default long activeReservationUnits(long tenantId, PublicId buyerId) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("买家库存占用统计未配置");
    }

    default boolean hasBuyerCancellationAfter(long tenantId, PublicId buyerId, PublicId listingId, Instant cutoff) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("买家取消记录查询未配置");
    }

    Optional<SecondhandOrder> findByOrderNo(long tenantId, String orderNo);

    /**
     * 该商品在租户内是否存在一单、且当事人（卖方或买方）为 {@code partyId}：
     * 商品咨询会话的双方准入判据（卖方本人 × 已就该商品下过单的对方 → 放行，见
     * {@code SecondhandListingApplicationService#requireConversationParty}）。
     *
     * <p>租户谓词与当事人谓词必须同时进 {@code WHERE}：少租户谓词会让"任一订单号跨校可读"，
     * 少当事人谓词会把"只与交易对方开启会话"放宽成"任一点过该商品的人"——两者都是越权面，
     * 不是便利性问题。
     */
    default boolean existsByListingAndParty(long tenantId, PublicId listingId, PublicId partyId) {
        // 保守默认：未接线时一律判"不是当事人"（拒绝开启会话），而不是静默放行；真实实现见
        // JooqSecondhandOrderRepository，本默认仅供测试替身兜底。
        return false;
    }

    /** 商品仍有待付款、待履约、待退款或有未结仲裁的平台订单。 */
    default boolean hasPendingOrderForListing(long tenantId, PublicId listingId) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("商品当前订单检查未配置");
    }

    /**
     * 我参与的二手订单（买家侧"我买到的" / 卖家侧"我卖出的"），按 ID 升序游标翻页
     * （UUIDv7 即创建序；与超时扫描同向，复用同一条 {@code ID > cursor} 游标语义）。
     *
     * <p>租户与当事人两个条件同时进 {@code WHERE}：只按 {@code buyer_id}/{@code seller_id} 查会让
     * 任一订单号跨校可读，只按租户查又翻不出"我的"。
     */

    /**
     * 用户二手订单统计（V45 档案）：买家/卖家两视角的累计与完成数。
     * 聚合口径与 findPageByParty 的租户谓词一致；完成 = orderState=COMPLETED。
     */
    OrderStats orderStatsFor(long tenantId, PublicId userId);

    /** 档案统计视图（有界数字，不携带任何行内容）。 */
    record OrderStats(long buyerTotal, long buyerCompleted, long sellerTotal, long sellerCompleted) {
    }

    /** 不带状态过滤的历史口径（等价于 {@code state=null}）。 */
    default CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId,
                                                        String cursor, int pageSize) {
        return findPageByParty(role, tenantId, partyId, cursor, pageSize, null);
    }

    /**
     * 带派生状态过滤的订单翻页：{@code ListState} 与契约 {@code SecondhandOrderState} 同名，
     * 谓词按"五轴 → 展示派生值"的同一映射落在轴列上（见实现），null = 不过滤。
     */
    CursorPage<SecondhandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId, String cursor,
                                                int pageSize, ListState state);

    /**
     * 订单列表的状态筛选取值（契约 {@code SecondhandOrderState} 的端口侧镜像）：
     * 每个取值都对应一条确定的多轴谓词，而不是单个 {@code order_state}。
     */
    enum ListState {
        CREATED, AWAITING_PAYMENT, PAID, SHIPPED, CONFIRMED, COMPLETED, REFUND_REQUESTED, REFUNDED, CLOSED
    }

    /** 订单列表的角色视角：同一条订单在买卖双方各自的时间线不同。 */
    enum PartyRole {
        BUYER, SELLER
    }

    /** 未付款超时扫描：按创建时间游标推进，禁用 offset 分页避免边扫边漏。 */
    CursorPage<SecondhandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit);

    /** 免费赠送领取超时：按学校节点设置在数据库端精确筛选并返回不可变扫描截止事实。 */
    CursorPage<FreeGiftClaimCandidate> findDueFreeGiftClaims(Instant now, String cursor, int limit);

    record FreeGiftClaimCandidate(SecondhandOrder order, Instant deadline) { }

    /**
     * 管理端用户行为时间线：该买家参与的全部二手订单，按 ID 倒序（最新在前）游标翻页。
     * cursor 语义为"小于"（旧于本页末条）。
     */
    CursorPage<SecondhandOrder> findAdminTimelinePage(long tenantId, PublicId buyerId, String cursor, int limit);

    /** 发货后待自动确认收货扫描：按发货时间游标推进。 */
    CursorPage<SecondhandOrder> findShippedBefore(Instant shippedBefore, String cursor, int limit);

    /** 已付款但卖家未发货的超时扫描（买家无责取消 + 自动退款）。 */
    CursorPage<SecondhandOrder> findPaidNotShippedBefore(Instant paidBefore, String cursor, int limit);

    /** 已具备放款条件但命令尚未投递的扫描（进程在投递前崩溃后的恢复入口）。 */
    CursorPage<SecondhandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor, int limit);

    /** 待退款审核但命令未投递的扫描。 */
    CursorPage<SecondhandOrder> findPendingRefundBefore(Instant requestedBefore, String cursor, int limit);

    /** 已确认收货、担保可放款但长期未申请放款的扫描（自动放款兜底）。 */
    CursorPage<SecondhandOrder> findConfirmedAwaitingReleaseBefore(Instant receivedBefore, String cursor, int limit);
}
