package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 跑腿订单仓储端口。写路径与二手一致：条件 + version CAS，影响行数为 0 即并发抢单失败。
 */
public interface ErrandOrderRepository {

    record AdminOrderSummary(PublicId id, String orderNo, String state, String completionMethod,
            String blockReason, String riskLevel, String disputeStatus, Instant autoCompleteDeadlineAt,
            Instant deliveredAt, Instant completedAt, PublicId publisherId, PublicId riderId, long feeMinor,
            String currency, String closeKind, Instant createdAt, long version, String itemType, Long itemValueMinor,
            Instant serviceWindowEnd, String sourceKind, PublicId sourceOrderId, Integer sourcePricingRevision) {}

    record AdminFulfillmentText(String pickupPoint, String deliverToPoint, String itemDescription) {}

    record ContactParties(PublicId publisher, PublicId rider, ErrandOrderState state, Instant completedAt,
            int visibleMinutes) {}

    Optional<ContactParties> contactParties(long tenantId, PublicId orderId);

    Optional<AdminOrderSummary> adminSummary(long tenantId, PublicId id);

    Optional<AdminFulfillmentText> adminFulfillmentText(long tenantId, PublicId id);

    CursorPage<AdminOrderSummary> adminSummaryPage(long tenantId, AdminFilter filter, String cursor, int limit);

    CursorPage<AdminOrderSummary> rescueSummaryPage(long tenantId, String blockReason, String cursor,
            int limit, Instant now, java.time.Duration retryDelay);

    Optional<ErrandOrder> findById(PublicId orderId);

    /**
     * 只投影租户归属的预读（不解密任何 PII）。生产适配器必须覆盖它；
     * 默认实现只给无加密语义的内存替身用，不要把生产路径退回到"先解密再判租户"。
     */
    default Optional<Long> findTenantId(PublicId orderId) {
        return findById(orderId).map(ErrandOrder::tenantId);
    }

    /**
     * 按租户读取订单：先查 tenant_id 再解密整单。
     *
     * <p>旧实现直接 {@link #findById} 再 filter——跨校同一 ID 的请求会先把对方订单的
     * 手机号/地址/证据等密文字段解密一遍，然后才抛 TENANT_MISMATCH；解密与拒绝的顺序反了，
     * 等于把"他校数据能不能解"暴露在日志/侧信道里。现在跨校请求在第一跳就停。
     */
    default Optional<ErrandOrder> findByIdInTenant(PublicId orderId, long tenantId) {
        Optional<Long> owner = findTenantId(orderId);
        if (owner.isEmpty()) {
            return Optional.empty();
        }
        if (owner.get() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("订单 " + orderId + " 不属于租户 " + tenantId);
        }
        return findById(orderId);
    }

    /**
     * 邀约、照片上限和骑手接单共用订单行串行化：在工作单元内锁住可信租户下的当前订单，
     * 避免先读到 PAID 后仍发失效邀约，也避免并发证据提交读到相同旧计数而突破订单快照上限。
     * 内存适配器沿用普通读取；生产 jOOQ 适配器必须实现 SELECT ... FOR UPDATE。
     */
    default Optional<ErrandOrder> findByIdInTenantForUpdate(PublicId orderId, long tenantId) {
        return findByIdInTenant(orderId, tenantId);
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

    /** 后台暂停影响量：按本校 tenant_id 一次性汇总请求状态；未出现的状态按 0 解释。 */
    Map<ErrandOrderState, Integer> countByStates(long tenantId, Set<ErrandOrderState> states);

    /**
     * 我发布的（{@code PUBLISHER}）/ 我接的（{@code RIDER}）跑腿订单，按 ID 升序游标翻页
     * （UUIDv7 即创建序，与二手 {@code SecondhandOrderRepository.findPageByParty} 同一条游标语义）。
     *
     * <p>租户与当事人两个条件同时进 {@code WHERE}，缺一不可：只按 {@code rider_id} 查会让任一订单号
     * 跨校可读，只按租户查又翻不出"我的"。可选 {@code state} 使用 V4 {@link ErrandOrderState}
     * 单值词表直接筛选 {@code order_state}。超时单已归一为 {@code CANCELLED} 并通过 closeKind
     * 表示关闭原因，筛选词表中没有旧版 {@code EXPIRED}。
     */
    CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId, String cursor,
                                            int pageSize);

    /**
     * 服务端状态筛选扩展。旧适配器仍可编译并继续服务不带状态筛选的调用；接到状态筛选时，
     * 未实现过滤的适配器必须明确 fail-closed，不能先分页后本地过滤造成漏页。
     */
    default CursorPage<ErrandOrder> findPageByParty(PartyRole role, long tenantId, PublicId partyId, String cursor,
                                                    int pageSize, ErrandOrderState state) {
        if (state == null) {
            return findPageByParty(role, tenantId, partyId, cursor, pageSize);
        }
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("跑腿订单状态筛选未在当前存储适配器接入");
    }

    /**
     * 骑手接单广场：本校 {@code order_state = PAID 且 rider_id IS NULL} 的订单池，按 ID 升序游标翻页
     * （域内 {@code PAID} 即"已支付、尚无人接单"，契约展示为 {@code OPEN}）。
     *
     * <p>与 {@link #findAcceptanceOverdue} 的区别：那是超时扫描（不带租户、按本单接单窗口截止），
     * 这是面向骑手的实时池——租户必须在谓词里（跨校订单绝不下发），时间维度的过期由
     * ACCEPTANCE_TIMEOUT 任务负责，池里出现即将过期的订单是事实而不是缺陷。
     */
    CursorPage<ErrandOrder> findOpenPool(long tenantId, String cursor, int pageSize);

    /**
     * 跑腿任务关键词搜索（用户侧 {@code GET /errand/orders/search}）：本校"可接单 + 进行中"
     * 任务池的模糊搜索，按 ID 升序游标翻页（与 {@link #findOpenPool} 同一条游标语义）。
     *
     * <p>可见状态 = {@code PAID}（已支付未接单，可接单）∪ {@code ACCEPTED / PICKED_UP /
     * DELIVERED_AWAITING_CONFIRMATION}（进行中）；终态（完结/取消/过期）与待支付单不可搜见。
     * {@code keyword} 对 {@code pickup_point}（取货点=任务标题位）与 {@code item_description}
     * （物品描述）做大小写不敏感 LIKE 匹配，{@code null}/空白即不加关键词谓词（退化为同池全量翻页）。
     * 租户谓词永远第一个进 {@code WHERE}——跨校任务绝不下发。
     */
    CursorPage<ErrandOrder> findVisibleTasks(long tenantId, String keyword, String cursor, int pageSize);

    /** 接单暂停时仍返回在途单，仅排除尚未被骑手接下的 PAID 订单。 */
    default CursorPage<ErrandOrder> findVisibleTasks(long tenantId, String keyword, String cursor, int pageSize,
                                                      boolean includeAwaitingAcceptance) {
        if (includeAwaitingAcceptance) return findVisibleTasks(tenantId, keyword, cursor, pageSize);
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("跑腿搜索池未接入暂停接单过滤");
    }

    /**
     * 同一来源"进行中"的那张跑腿单（V154 来源联动去重）。
     *
     * <p>"进行中" = 非终态（终态只有三种完成态与 {@code CANCELLED}）：待支付/待接单/履约中/
     * 待确认/争议都算。同一笔二手交易只允许一张在途跑腿单，避免同一件商品被两次搬运、
     * 两次收费、两次理赔。
     *
     * <p><b>返回那张单而不是布尔</b>：被挡的人第一句话一定是"哪一张？我还要等多久？"，
     * 只有布尔就只能回一句"你已经有单了"，把一次可解释的拒绝变成一次客服工单。
     * 因此这里把挡住它的单连同单号与状态一起交出来，由应用层写进 409 文案。
     *
     * <p>租户谓词必进 {@code WHERE}：跨校同 ID 的来源单不得互相顶掉去重闸。
     */
    Optional<ErrandOrder> findActiveBySource(long tenantId, String sourceKind, PublicId sourceOrderId);

    /**
     * 按来源单取"最新一张"跑腿单（V155 用户侧来源反查）。
     *
     * <p>「最新」= 主键降序（ULID 单调），因此"取消后再发一张"拿到的是新单而不是历史那张；
     * 这条查询<b>不判状态</b>——已取消的单同样是事实（"这笔交易叫过跑腿"），
     * 由视图层决定展示成进行中/已完成/已取消。
     *
     * <p>租户谓词必进 {@code WHERE}：跨校同 ID 的来源单不得把别校的跑腿单读出来。
     */
    Optional<ErrandOrder> findLatestBySource(long tenantId, String sourceKind, PublicId sourceOrderId);

    /**
     * 查询本租户同一来源任一历史取货/送达/完成事实，包含已取消、完成与售后争议的单。
     * 不得仅检查最新一张：旧版本产生的较新未取货取消单不能抹掉更早的取货事实。
     * 创建来源配送必须将此历史防线与在途占用查询一起校验；历史已履约不授权第二趟。
     */
    Optional<ErrandOrder> findPickedUpBySource(long tenantId, String sourceKind, PublicId sourceOrderId);

    /**
     * 同租户来源任一历史在途退款，或自付取消单尚未退完的实收余额。
     * 拒绝/未知回执保持在途；部分成功即使释放工单也不代表取消资金处置完成。
     * 合票/垫付不拥有本单退款，不以其未退款的PAID标记阻止取货前合法替换。
     */
    Optional<ErrandOrder> findUnresolvedRefundBySource(long tenantId, String sourceKind, PublicId sourceOrderId);

    /** 列表的角色视角：同一条订单在下单人与骑手两侧的时间线不同。 */
    enum PartyRole {
        PUBLISHER, RIDER
    }

    /**
     * 无人接单超时扫描：{@code order_state = PAID 且 rider_id IS NULL 且 paid_at + 本单接单窗口 <= now}。
     * 窗口取订单快照（V147）：这条扫描跨校、每校每版本窗口都可能不同，所以按行算，不接受统一截止时刻。
     */
    CursorPage<ErrandOrder> findAcceptanceOverdue(Instant now, String cursor, int limit);

    /**
     * 接单后超时未取货的扫描（P1-15）：{@code order_state = ACCEPTED 且 accepted_at + 本单取货窗口 <= now}。
     * 判据里必须有 {@code rider_id IS NOT NULL}——ACCEPTED 态本就意味着有人接单，这是对"契约里
     * ACCEPTED 与 riderId 同生共死"的一次显式复述，万一状态列被写坏也不会把无骑手的单判成骑手违约。
     */
    CursorPage<ErrandOrder> findPickupOverdue(Instant now, String cursor, int limit);

    /** 取货后超时未送达的扫描（P1-15）：{@code order_state = PICKED_UP 且 picked_up_at + 本单送达窗口 <= now}。 */
    CursorPage<ErrandOrder> findDeliveryOverdue(Instant now, String cursor, int limit);

    /** 未付款超时扫描。 */
    CursorPage<ErrandOrder> findAwaitingPaymentBefore(Instant createdBefore, String cursor, int limit);

    /** 送达后用户未确认、需到期自动完结资格评估的扫描（按服务端截止时间）。 */
    CursorPage<ErrandOrder> findAwaitingConfirmationBefore(Instant deadlineBefore, String cursor, int limit);

    /**
     * 资金命令已生成但未落地、需要按同一幂等键重投的恢复扫描（P1-5）。覆盖两类终态订单，
     * 它们的"命令在途但没落地"是同一件事的两半：
     *
     * <ul>
     *   <li><b>完成单的收益放款</b>：{@code order_state ∈ 完成态 且 settlement_state != SETTLED}，
     *       以 {@code completed_at} 为截止基准；</li>
     *   <li><b>中止单的在途退款</b>：{@code order_state = CANCELLED 且 payment_state = REFUND_REQUESTED
     *       且 pending_refund_ticket IS NOT NULL}，以 {@code cancelled_at} 为截止基准。
     *       取消/过期/违约回退在改状态的同一步就把工单号登记进聚合并把退款推上退回路，但"登记工单"
     *       与"命令投递成功"之间会崩、投递本身也会被资金上下文拒绝；只扫完成态会让这些退款永远
     *       停在 {@code REFUND_REQUESTED}——用户的钱扣了却退不回来，而且没有任何东西会再试。</li>
     * </ul>
     *
     * <p>两类的截止时刻基准不同（完成看 {@code completed_at}，中止看 {@code cancelled_at}），
     * 调用方算任务截止时必须按订单当下的事实二选一；{@code payment_state = REFUNDED_*} 或
     * {@code pending_refund_ticket} 已释放的订单不再命中——回执落地即是这条命令的终点。
     */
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
     * 当前持久风险或 OPEN 人工任务关联的订单，按自动完结截止时间升序（NULL 最后）
     * ——越早到期的越先被人工处理。游标是"（截止时刻, ID）"复合键的 keyset（本页最后一条的位置），
     * 不用纯 ID 游标：那会与截止时间排序错位，翻页静默漏单——救援队列漏单等于漏掉一单卡死的资金。
     */
    CursorPage<ErrandOrder> findRescueQueue(long tenantId, String blockReason, String cursor, int limit,
                                          Instant now, java.time.Duration settlementRetryDelay);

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
     * 管理端用户行为时间线：该用户作为发布者或骑手参与的全部跑腿订单，按 ID 倒序（最新在前）
     * 游标翻页（UUIDv7 即创建序）。租户谓词必进 {@code WHERE}，cursor 语义为"小于"（旧于本页末条）。
     */
    CursorPage<ErrandOrder> findAdminTimelinePage(long tenantId, PublicId userId, String cursor, int limit);


    /**
     * 后台列表筛选条件；每个字符串字段取领域词表的 {@code name()}，{@code null} 即不参与谓词。
     * 租户谓词不在这里——它是方法的必传参数，永远进 {@code WHERE}。
     *
     * @param pendingConfirmation true 时只取 24 小时内到期自动完结的待确认单；false/null 不筛选
     * @param now                 服务端当前时刻（{@code pendingConfirmation} 的"24 小时内"基准）
     * @param sourceKind          V154 来源类型（当前只有 SECONDHAND_ORDER）；null 不筛选，
     *                            非 null 时只取该来源的订单（直接发单的历史单天然不命中）
     * @param sourceOrderId       V154 来源单号反查：给一张二手订单 ID 即"这笔交易叫过哪几张跑腿单"；
     *                            null 不筛选
     * @param closeKind           V155 关单方式（{@link com.feige.v2.commerce.domain.errand.ErrandCloseKind}）；
     *                            null 不筛选。只对 CANCELLED 态有值，带上它会把非取消单排除（符合预期）
     * @param orderNo             跑腿业务单号精确匹配
     * @param sourceOrderNo       当前租户内的二手来源业务单号精确匹配
     * @param riderId             骑手 ID
     * @param campusId            当前租户订单所属校区 ID
     * @param createdFrom         创建时间含头筛选
     * @param createdTo           创建时间不含尾筛选
     */
    record AdminFilter(String state, String blockReason, String riskLevel,
                       Boolean disputeOpen, Boolean pendingConfirmation, Instant now,
                       String sourceKind, PublicId sourceOrderId, String closeKind,
                       String orderNo, String sourceOrderNo, PublicId riderId, PublicId campusId,
                       Instant createdFrom, Instant createdTo) {
        public AdminFilter(String state, String blockReason, String riskLevel,
                           Boolean disputeOpen, Boolean pendingConfirmation, Instant now,
                           String sourceKind, PublicId sourceOrderId, String closeKind) {
            this(state, blockReason, riskLevel, disputeOpen, pendingConfirmation, now,
                    sourceKind, sourceOrderId, closeKind, null, null, null, null, null, null);
        }
    }

    /**
     * 催单事实（P1 催单）：发单人、骑手、履约状态、已催次数与最近催单时刻。
     * 供服务层做角色/状态/冷却三重裁决；事实不完整（未接单）时 riderId 为空。
     */
    record UrgeFacts(PublicId orderId, long tenantId, PublicId requesterId, PublicId riderId,
                     String state, int urgeCount, Instant lastUrgeAt) {

        /** 履约中（骑手正在送/取）才可催：接单后到待确认前。 */
        public boolean inFulfillment() {
            return "ACCEPTED".equals(state) || "PICKED_UP".equals(state);
        }
    }

    Optional<UrgeFacts> findUrgeFacts(long tenantId, PublicId orderId);

    /**
     * 催单冷却 CAS：仅当订单处于履约中且冷却窗已过（last_urge_at IS NULL 或 ≤ cooldownDeadline）
     * 时，原子推进 urge_count+1 并写 last_urge_at。影响行数 0 = 冷却中或状态已变，调用方按拒绝处理。
     *
     * @return true = 本次催单生效
     */
    boolean casUrge(long tenantId, PublicId orderId, java.util.List<String> fulfillmentStates,
                    Instant now, java.time.Duration cooldown);

    /** 骑手收益聚合（P1 收益看板）：[from, ∞) 内完结订单的单量与骑手收入合计（分；无收入行按 0 计）。 */
    record EarningsBucket(long completedCount, long incomeMinor) {

        public static EarningsBucket empty() {
            return new EarningsBucket(0, 0);
        }
    }

    /**
     * 完成口径 = 三种 COMPLETED 状态及保留原完成事实的 POST_COMPLETION_DISPUTE，时间基准 =
     * completed_at；income 只合计 settlement_state=SETTLED 的 rider_income_minor，待结算单收入计 0；
     * 单量仍反映完成事实。售后争议不抹去完成单量，也不抹去已经结算的收益。
     */
    EarningsBucket riderEarningsSince(long tenantId, PublicId riderId, Instant from);
}
