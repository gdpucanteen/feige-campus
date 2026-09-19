package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompleteErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompletionResult;
import com.feige.v2.commerce.application.ErrandApplicationService.ListErrands;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordDelivery;
import com.feige.v2.commerce.application.ErrandApplicationService.RecordPickup;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.port.ErrandOrderRepository.PartyRole;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跑腿订单的交付面（契约 {@code createErrandOrder} / {@code listErrandOrders} /
 * {@code acceptErrandOrder} / {@code pickupErrandOrder} / {@code deliverErrandOrder} /
 * {@code completeErrandOrder} / {@code cancelErrandOrder}）。
 *
 * <p>与二手同一分工：本类只负责"已验签的租户与身份 + 契约字段绑成命令 + 调用
 * {@link ErrandApplicationService} + 三轴事实翻成契约单值 {@code state}"。谁能取货、谁能送达、
 * 抢单的唯一胜出者、骑手收益何时入账，全部留在状态机与资质核验里——{@code authorizeRider}
 * 与 {@code authorizePublisherOrAdmin} 是唯一判定点，这里再写一份只会两边不一致。
 *
 * <h2>动作路由调的是哪个用例</h2>
 * <ul>
 *   <li>{@code /accept} → {@link ErrandApplicationService#acceptOwnOrder}：契约的 accept <b>没有请求体</b>，
 *       而 {@code AcceptErrand.acceptedCountToday} 是资质配额的输入且明确禁止客户端自报
 *       （V1 就是靠请求体里的计数把每日上限刷穿的）。所以交付层不碰这个数，由服务端按
 *       {@code errand_order.accepted_at} 事实统计后填入；</li>
 *   <li>{@code /pickup}、{@code /deliver} → {@code markPickedUp} / {@code markDelivered}；</li>
 *   <li>{@code /complete} → {@link ErrandApplicationService#complete}：它返回
 *       {@code CompletionResult(order, submission)}，契约要的是订单，因此取 {@code order()}。
 *       骑手收益命令的投递结果不在订单视图里（契约无此字段），资金进度由后续
 *       {@code settlementState} 的迁移反映；</li>
 *   <li>{@code /cancel} → {@link ErrandApplicationService#cancel}。契约的 {@code x-roles} 允许管理员，
 *       而管理员动作在领域里必须带审批引用（{@code requireApproval}）——交付层没有 approvalRef 可传
 *       （契约 {@code OrderCancelRequest} 无此字段），于是管理员在这条路由上会拿到
 *       409 {@code ADMIN_ACTION_REQUIRES_APPROVAL}：这是契约自身的缺口，强操作请走
 *       {@code POST /api/v2/admin/orders}（带 approvalId）。这里不做"替管理员补一个引用"的事，
 *       那等于把二次确认变成服务端自签。</li>
 * </ul>
 *
 * <h2>契约与领域的词汇差（省略而不是编造）</h2>
 * 应用配置 {@code non_null}，以下字段因领域无对应事实而不下发：
 * <ul>
 *   <li>{@code serviceType}：V2 聚合不承载 V1 的配送类型分类（{@code JooqErrandOrderRepository}
 *       落库时也按既定口径写常量 {@code OTHER}）；请求里的 {@code serviceType} 因此<b>无处可存</b>，
 *       {@code itemDescription} 与 {@code contactPhone} 同理——恢复它们需要先补列与聚合字段；</li>
 *   <li>{@code paymentId}：订单只固化实付金额与付款/持有账户，渠道支付号不是订单事实；</li>
 *   <li>{@code settlementId}：结算幂等键 {@code <orderId>:RIDER_EARNING} 不是 UUID，
 *       契约该字段是 {@code UuidV7}，不换算；</li>
 *   <li>{@code pickupCode} 与 {@code proofMediaIds}：{@code DeliveryProof}/{@code ShipmentProof} 的凭证引用
 *       只用于"必须已登记凭证"的校验，落到订单上的只有时刻——{@code errand_order.pickup_code}
 *       与 {@code logistics_event} 当前都无写入口（见交付报告）。</li>
 * </ul>
 *
 * <p><b>{@code POST /api/v2/errand/orders} 当前显式 503</b>：见 {@link #createErrandOrder}。
 */
@RestController
@RequestMapping("/api/v2/errand/orders")
public class V2ErrandOrderController {

    private final ErrandApplicationService errands;
    private final com.feige.v2.content.port.AuthorQueryPort authors;

    public V2ErrandOrderController(ErrandApplicationService errands,
                                   com.feige.v2.content.port.AuthorQueryPort authors) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.authors = Objects.requireNonNull(authors, "authors");
    }

    // ------------------------------------------------------------------ 下单

    /**
     * 发布跑腿订单（契约 {@code POST /api/v2/errand/orders}）——<b>能力缺位，显式 503</b>。
     *
     * <p>接线后要做的调用是
     * {@code errands.placeOrder(new PlaceErrandOrder(actor.tenantId(), campusId, 1, distanceMeters,
     * windowStart, windowEnd, pickupLocation, dropoffLocation, Money.ofMinor(rewardAmountMinor, currency),
     * traceId), actor, key)}，缺的是三项服务端事实：
     * <ul>
     *   <li>{@code campusId}：V14 给 {@code errand_order} 加了 {@code campus_id NOT NULL}，聚合也要求非空，
     *       但 V2 <b>没有校园目录</b>（{@code school} 就是租户，库里没有 campus 表），契约
     *       {@code ErrandOrderCreateRequest} 也不传校园。随机造一个 UUID 会把"这单属于哪个校区"变成
     *       一个每次都不同的假标识，而骑手资质核验恰恰要复核它；</li>
     *   <li>{@code distanceMeters}：V2 没有地理编码出口，取/送两点只是自由文本；传 0 等于把
     *       "配送距离超出骑手可承接范围"这条判定永久关闭；</li>
     *   <li>{@code requiredRiderTier} 与服务时段：契约两个窗口时间都是可选的，聚合却要求
     *       {@code serviceWindowEnd >= serviceWindowStart} 且非空——替用户承诺一个服务时段，
     *       等于让平台替下单人宣布"这个点我必须有人送"。</li>
     * </ul>
     * 这三项都需要 schema 与聚合先动（V18 那批骑手自服务迁移同样没有引入校园目录），不是交付层能补的洞，
     * 所以宁可 503。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandOrderView createErrandOrder(@RequestBody @Valid ErrandOrderCreateRequest body,
                                             HttpServletRequest request) {
        // 认证前置：值在这里用不上，但这一行缺席就等于让未登录请求也先拿到"能力未配置"
        V2Requests.tenant(request);
        requireIdempotencyKey(request);
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("跑腿下单未装配：订单聚合要求校园 ID、配送距离与"
                + "服务时段三项服务端事实（当前币种 " + body.currency() + "），而 V2 既无校园目录也无测距出口，"
                + "契约也不传这三项");
    }

    // ------------------------------------------------------------------ 列表

    /**
     * 我发布的 / 我接的（契约 {@code GET /api/v2/errand/orders}）。
     *
     * <p>与二手列表同一谓词口径：租户 + 当事人两把锁同时进 {@code WHERE}，参数只能选视角。
     * {@code state} 过滤同二手一样无法兑现（契约状态是三轴的展示派生值）→ 显式 503。
     */
    @GetMapping
    public ErrandOrderPage listErrandOrders(@RequestParam(required = false) String cursor,
                                            @RequestParam(defaultValue = "20") int limit,
                                            @RequestParam(required = false) String role,
                                            @RequestParam(required = false) String state,
                                            HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireNoStateFilter(state);
        CursorPage<ErrandOrder> page = errands.listMine(actor,
                new ListErrands(partyRole(role), requireCursor(cursor), limit));
        return new ErrandOrderPage(page.items().stream().map(this::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 骑手履约与收尾

    /**
     * 骑手接单（契约 {@code POST /api/v2/errand/orders/{id}/accept}）。
     *
     * <p>并发抢单由领域的条件更新（{@code order_state = PAID AND version = ?}）决出唯一胜出者，
     * 落败方拿到 409 {@code ERRAND_ALREADY_TAKEN}；资质不符是 403 {@code ERRAND_RIDER_NOT_ELIGIBLE}。
     * 本类不预判"这单还有没有人接"。
     */
    @PostMapping("/{id}/accept")
    public ErrandOrderView acceptErrandOrder(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        return viewOf(errands.acceptOwnOrder(requireId(id), actor, TraceIdFilter.of(request)));
    }

    /**
     * 骑手取货（契约 {@code POST /api/v2/errand/orders/{id}/pickup}）。
     *
     * <p>契约的 {@code pickupCode}（取货码）是这一动作的<b>唯一凭证</b>，因此作为领域的
     * {@code evidenceReference} 传下去——领域要求"必须登记凭证引用"，取货码正是它的语义。
     * {@code weightKg} 无对应字段（重量只在纠纷受理时由人工复核），不下发也不落库。
     */
    @PostMapping("/{id}/pickup")
    public ErrandOrderView pickupErrandOrder(@PathVariable String id, @RequestBody @Valid ErrandPickupRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        ErrandOrder pickedUp = errands.markPickedUp(new RecordPickup(actor.tenantId(), requireId(id),
                body.pickupCode(), null, TraceIdFilter.of(request)), actor);
        return viewOf(pickedUp);
    }

    /**
     * 骑手送达（契约 {@code POST /api/v2/errand/orders/{id}/deliver}）。
     *
     * <p>契约要求至少一张凭证图，领域要求凭证引用非空：这里把媒体 ID 原样组成引用串传下去
     * （引用本体留在媒体上下文，交易域只留指针）。<b>注意</b>：聚合当前只保留"已送达 + 送达时刻"，
     * 引用串不会作为订单事实落库，因此 GET 回来的视图里没有 {@code proofMediaIds}——
     * 凭证要能被事后追查，需要 {@code logistics_event} 或仲裁举证的写入口（见交付报告）。
     */
    @PostMapping("/{id}/deliver")
    public ErrandOrderView deliverErrandOrder(@PathVariable String id, @RequestBody @Valid ErrandDeliverRequest body,
                                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        ErrandOrder delivered = errands.markDelivered(new RecordDelivery(actor.tenantId(), requireId(id),
                evidenceReference(body.proofMediaIds()), body.note(), TraceIdFilter.of(request)), actor);
        return viewOf(delivered);
    }

    /**
     * 完成订单（契约 {@code POST /api/v2/errand/orders/{id}/complete}）。
     *
     * <p>{@link ErrandApplicationService#complete} 一步做两件事：把订单落到完成态并固化骑手收益金额，
     * 然后投递 {@code RIDER_EARNING} 结算命令；重复点击只重投同一幂等键，不会出第二笔钱。
     */
    @PostMapping("/{id}/complete")
    public ErrandOrderView completeErrandOrder(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        CompletionResult result = errands.complete(new CompleteErrand(actor.tenantId(), requireId(id), null, null,
                TraceIdFilter.of(request)), actor);
        return viewOf(result.order());
    }

    /** 取消订单（契约 {@code POST /api/v2/errand/orders/{id}/cancel}）；管理员触发的口径见类注释。 */
    @PostMapping("/{id}/cancel")
    public ErrandOrderView cancelErrandOrder(@PathVariable String id, @RequestBody @Valid OrderCancelRequest body,
                                             HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        ErrandOrder cancelled = errands.cancel(new CancelErrand(actor.tenantId(), requireId(id), null,
                cancelReason(body), TraceIdFilter.of(request)), actor);
        return viewOf(cancelled);
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code ErrandOrderCreateRequest}。 */
    public record ErrandOrderCreateRequest(@NotNull ServiceType serviceType,
                                           @NotBlank @Size(min = 2, max = 200) String pickupLocation,
                                           @NotBlank @Size(min = 2, max = 200) String dropoffLocation,
                                           @Pattern(regexp = "^[+0-9*\\-]{6,20}$") String contactPhone,
                                           @Size(max = 1000) String itemDescription,
                                           @NotNull @PositiveOrZero Long rewardAmountMinor,
                                           @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
                                           Instant expectedWindowStart, Instant expectedWindowEnd) {

        /** 契约 {@code ErrandOrderCreateRequest.serviceType}。 */
        public enum ServiceType {
            PICKUP_PACKAGE, DELIVER_PACKAGE, BUY_ERRAND, QUEUE, OTHER
        }
    }

    /** 契约 {@code ErrandPickupRequest}。 */
    public record ErrandPickupRequest(@NotBlank @Pattern(regexp = "^[0-9A-Za-z]{4,12}$") String pickupCode,
                                      @PositiveOrZero @Max(200) Integer weightKg) {
    }

    /** 契约 {@code ErrandDeliverRequest}。 */
    public record ErrandDeliverRequest(@NotNull @Size(min = 1, max = 9) List<PublicId> proofMediaIds,
                                       @Size(max = 200) String note) {
    }

    /** 契约 {@code OrderCancelRequest}。 */
    public record OrderCancelRequest(@NotNull CancelReason reason, @Size(max = 500) String note) {

        /** 契约 {@code OrderCancelRequest.reason}。 */
        public enum CancelReason {
            PUBLISHER_CANCEL, NO_RIDER, WRONG_INFO, DUPLICATE, RIDER_UNAVAILABLE, OTHER
        }
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code ErrandOrderListResponse}。 */
    public record ErrandOrderPage(List<ErrandOrderView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code ErrandOrder}。
     *
     * <p>{@code state} 是三轴（订单/付款/结算）的展示派生值，映射见 {@link #stateOf}；
     * {@code rider} 在未接单时整个省略（契约该字段可选），不下发一个 {@code authorId} 为空的壳。
     */
    public record ErrandOrderView(PublicId id, PartyView publisher, PartyView rider, String serviceType,
                                  State state, String pickupLocation, String dropoffLocation, Long rewardAmountMinor,
                                  Long riderEarningAmountMinor, String currency, PublicId paymentId,
                                  PublicId settlementId, String pickupCode, List<PublicId> proofMediaIds,
                                  Instant expectedWindowStart, Instant expectedWindowEnd, Long version,
                                  Instant createdAt, Instant acceptedAt, Instant deliveredAt, Instant completedAt,
                                  Instant cancelledAt) {

        /** 契约 {@code ErrandOrderState}。 */
        public enum State {
            CREATED, AWAITING_PAYMENT, PAID, OPEN, ACCEPTED, PICKED_UP, DELIVERED, COMPLETED, CANCELLED
        }
    }

    /** 契约 {@code AuthorSnapshotPublic} 的可用子集：只有 {@code authorId}（理由见二手侧同一注释）。 */
    public record PartyView(PublicId authorId, String handle, String verification) {

        /** 契约 {@code AuthorSnapshotPublic} 要求 handle/verification 必填：由身份侧作者快照供给真实事实。 */
        public static PartyView of(com.feige.v2.content.port.AuthorQueryPort authors, PublicId accountId) {
            return authors.findAuthor(accountId)
                    .map(snapshot -> new PartyView(accountId, snapshot.handle(), snapshot.verification().name()))
                    .orElseGet(() -> new PartyView(accountId, null, null));
        }
    }

    // ------------------------------------------------------------------ 映射

    ErrandOrderView viewOf(ErrandOrder order) {
        Money fee = order.fee();
        return new ErrandOrderView(order.orderId(), PartyView.of(authors, order.publisherId()),
                order.riderId() == null ? null : PartyView.of(authors, order.riderId()), null, stateOf(order),
                order.pickUpPoint(), order.deliverToPoint(), fee.minor(),
                order.riderEarning() == null ? null : order.riderEarning().minor(), fee.currency(),
                null, null, null, null, order.serviceWindowStart(), order.serviceWindowEnd(), order.version(),
                order.createdAt(), order.acceptedAt(), order.deliveredAt(), order.completedAt(),
                order.cancelledAt());
    }

    /**
     * 订单主流程态 → 契约单值态。两处词汇差按"少披露而非错披露"折叠：
     * <ul>
     *   <li>域内 {@code CREATED}（已开单待支付）→ 契约 {@code AWAITING_PAYMENT}：付款轴为 {@code UNPAID}
     *       是唯一形态，契约的 {@code CREATED} 位因此空置（V2 开单即落库，没有"未提交"的中间态）；</li>
     *   <li>域内 {@code PAID}（已支付、尚无人接单）→ 契约 {@code OPEN}（待接单），
     *       契约的 {@code PAID} 位在跑腿侧空置；</li>
     *   <li>域内 {@code EXPIRED}（无人接单超时/骑手违约回退）→ 契约 {@code CANCELLED}：两者都是
     *       "中止且资金已进退款"的终态，契约缺 {@code EXPIRED} 位，页面因此无法区分二者。</li>
     * </ul>
     */
    static ErrandOrderView.State stateOf(ErrandOrder order) {
        ErrandOrderState state = order.orderState();
        return switch (state) {
            case CREATED -> ErrandOrderView.State.AWAITING_PAYMENT;
            case PAID -> ErrandOrderView.State.OPEN;
            case ACCEPTED -> ErrandOrderView.State.ACCEPTED;
            case PICKED_UP -> ErrandOrderView.State.PICKED_UP;
            case DELIVERED -> ErrandOrderView.State.DELIVERED;
            case COMPLETED -> ErrandOrderView.State.COMPLETED;
            case CANCELLED, EXPIRED -> ErrandOrderView.State.CANCELLED;
        };
    }

    // ------------------------------------------------------------------ 私有

    /** 凭证引用串：契约把送达凭证定义为媒体 ID 数组，领域只要一个非空引用（本体在媒体上下文）。 */
    private static String evidenceReference(List<PublicId> proofMediaIds) {
        return proofMediaIds == null ? null
                : proofMediaIds.stream().map(PublicId::value).collect(Collectors.joining(","));
    }

    private static String cancelReason(OrderCancelRequest body) {
        String note = body.note();
        return note == null || note.isBlank() ? body.reason().name() : body.reason().name() + "：" + note.trim();
    }

    private static PartyRole partyRole(String raw) {
        String value = raw == null || raw.isBlank() ? PartyRole.PUBLISHER.name() : raw.trim().toUpperCase(Locale.ROOT);
        try {
            return PartyRole.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("role 只支持 PUBLISHER/RIDER，收到 " + raw);
        }
    }

    /** 游标对外不透明，但当前形态就是"上一页最后一条订单的 UUIDv7"；先判形状免得解析抛 500。 */
    private static String requireCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的游标");
        }
        return raw;
    }

    private static void requireIdempotencyKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("跑腿订单写操作必须携带 Idempotency-Key 头");
        }
    }

    private static void requireNoStateFilter(String state) {
        if (state != null && !state.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("按状态筛选跑腿订单未装配：契约的 state 是订单/付款/结算"
                    + "三轴的展示派生值，订单仓储没有对应谓词列，静默忽略会返回错集");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
