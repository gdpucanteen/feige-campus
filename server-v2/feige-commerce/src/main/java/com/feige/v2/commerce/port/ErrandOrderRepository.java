package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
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
     * <p>这是"当日接单量"的唯一来源（V1 就是靠请求体里的计数绕开配额）：调用方必须在
     * <b>持骑手档案行锁</b>的接单事务内、且在本读之前已调用 {@code RiderEligibilityPort#lockForAccept}
     * 之后调用它（P2-37），否则并发接单会读到同一旧计数、双双通过配额。租户 + 骑手 + 时间窗三个条件
     * 同时成立才计数，跨校同 ID 的骑手不会互相顶掉配额。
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

    /**
     * 骑手接单广场：本校 {@code order_state = PAID 且 rider_id IS NULL} 的订单池，按 ID 升序游标翻页
     * （域内 {@code PAID} 即"已支付、尚无人接单"，契约展示为 {@code OPEN}）。
     *
     * <p>与 {@link #findPaidUnacceptedBefore} 的区别：那是超时扫描（不带租户、按 {@code paid_at} 截止），
     * 这是面向骑手的实时池——租户必须在谓词里（跨校订单绝不下发），时间维度的过期由
     * ACCEPTANCE_TIMEOUT 任务负责，池里出现即将过期的订单是事实而不是缺陷。
     */
    CursorPage<ErrandOrder> findOpenPool(long tenantId, String cursor, int pageSize);

    /** 列表的角色视角：同一条订单在下单人与骑手两侧的时间线不同。 */
    enum PartyRole {
        PUBLISHER, RIDER
    }

    /** 无人接单超时扫描。 */
    CursorPage<ErrandOrder> findPaidUnacceptedBefore(Instant paidBefore, String cursor, int limit);

    /**
     * 接单后超时未取货的扫描（P1-15）：{@code order_state = ACCEPTED 且 accepted_at <= acceptedBefore}。
     * 判据里必须有 {@code rider_id IS NOT NULL}——ACCEPTED 态本就意味着有人接单，这是对"契约里
     * ACCEPTED 与 riderId 同生共死"的一次显式复述，万一状态列被写坏也不会把无骑手的单判成骑手违约。
     */
    CursorPage<ErrandOrder> findAcceptedBefore(Instant acceptedBefore, String cursor, int limit);

    /** 取货后超时未送达的扫描（P1-15）：{@code order_state = PICKED_UP 且 picked_up_at <= pickedUpBefore}。 */
    CursorPage<ErrandOrder> findPickedUpBefore(Instant pickedUpBefore, String cursor, int limit);

    /** 未付款超时扫描。 */
    CursorPage<ErrandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit);

    /** 送达后用户未确认、需到期自动完结资格评估的扫描（按服务端截止时间）。 */
    CursorPage<ErrandOrder> findAwaitingConfirmationBefore(Instant deadlineBefore, String cursor, int limit);

    /** 结算命令已生成但未收到回执、或回执丢失的恢复扫描。 */
    CursorPage<ErrandOrder> findAwaitingSettlementBefore(Instant requestedBefore, String cursor, int limit);

    /**
     * 后台工作台的跑腿订单筛选列表（{@code GET /api/v2/admin/errand/orders}）：租户谓词必进 SQL，
     * 其余筛选条件由 {@link AdminFilter} 携带（{@code null}/不勾选即不参与谓词），按 ID 升序游标翻页。
     *
     * <p>{@code pendingConfirmation} 的语义是"待确认且 24 小时内到期"
     * （{@code state = DELIVERED_AWAITING_CONFIRMATION AND auto_complete_deadline_at <= now+24h}），
     * {@code now} 由调用方从服务端时钟取，避免实现内嵌时钟让测试与重放不可复现。
     */
    CursorPage<ErrandOrder> findAdminPage(long tenantId, AdminFilter filter, String cursor, int limit);

    /**
     * 后台救援队列（{@code GET /api/v2/admin/errand/rescue-queue}）：本校
     * {@code auto_completion_block_reason != 'NONE'} 的订单，按自动完结截止时间升序（NULL 最后）
     * ——越早到期的越先被人工处理。游标是"（截止时刻, ID）"复合键的 keyset（本页最后一条的位置），
     * 不用纯 ID 游标：那会与截止时间排序错位，翻页静默漏单——救援队列漏单等于漏掉一单卡死的资金。
     */
    CursorPage<ErrandOrder> findRescueQueue(long tenantId, String blockReason, String cursor, int limit);

    /**
     * 用户档案投影（E09）：该当事人在本校的跑腿订单总数（不限状态）。
     * 租户 + 当事人两个条件同时进 {@code WHERE}，缺一不可——与 {@link #findPageByParty} 同一把锁。
     */
    int countByParty(long tenantId, PublicId partyId, PartyRole role);

    /**
     * 用户档案投影（E09）：该当事人在本校<b>已完成</b>的跑腿订单数（三种完成态都算完成）。
     * "完成"是三值词表而不是单值等值，所以与 {@link #countByParty} 分开成专用计数，
     * 谓词组一次成型，不在调用方循环三次状态。
     */
    int countCompletedByParty(long tenantId, PublicId partyId, PartyRole role);

    /**
     * 用户档案投影（E09）：该当事人在本校最近参与的订单（发布或接单任一侧），按 ID 倒序取前
     * {@code limit} 条（UUIDv7 即创建序，倒序即最新）。租户谓词必进 {@code WHERE}。
     */
    List<ErrandOrder> findRecentByParty(long tenantId, PublicId partyId, int limit);


    /**
     * 后台列表筛选条件；每个字符串字段取领域词表的 {@code name()}，{@code null} 即不参与谓词。
     * 租户谓词不在这里——它是方法的必传参数，永远进 {@code WHERE}。
     *
     * @param pendingConfirmation true 时只取 24 小时内到期自动完结的待确认单；false/null 不筛选
     * @param now                 服务端当前时刻（{@code pendingConfirmation} 的"24 小时内"基准）
     */
    record AdminFilter(String state, String blockReason, String riskLevel,
                       Boolean disputeOpen, Boolean pendingConfirmation, Instant now) {
    }
}
