package com.feige.v2.web.rest.money;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 钱包交付面（契约 {@code getWallet} / {@code walletTopUp} / {@code listWalletLedger}）。
 *
 * <p>本类只做四件事：取服务端签名的租户与身份、把契约字段绑成 DTO、调用
 * {@link WalletApplicationService}、把领域读模型翻成契约形状。余额、冻结、幂等重放、
 * 归属判定全部留在用例里——尤其"能不能提现"由 {@code requestWithdrawal} 的余额链裁决，
 * 交付层先查一次余额只会多出一个可绕过闸门的窗口。
 *
 * <p><b>契约字段口径</b>（缺事实就省略，不填"看起来合理"的值；应用配置
 * {@code default-property-inclusion: non_null} 会省掉 null 字段）：
 * <ul>
 *   <li>{@code WalletAccount.escrowHeldAmountMinor} / {@code pointsBalance}：担保占用与积分余额不在
 *       钱包读模型上（担保在账本槽位与其它上下文的账户里，积分是 {@code SCORE} 科目），省略；
 *       {@code state}：钱包投影不持有账户状态位（风控冻结记在 {@code LedgerAccount.frozen} 上，
 *       而契约的 {@code CLOSED} 在领域没有对应形态），省略；</li>
 *   <li>{@code LedgerEntry.accountRole} / {@code counterpartyLabel} / {@code traceId}：分录事实里没有
 *       对手方角色、脱敏展示名与链路号（{@link LedgerEntry} 只有 {@code operatorId} 与
 *       {@code reversalOf}），省略；{@code relatedType} 同样省略——填领域枚举名等于把
 *       {@code PAYMENT_CAPTURE} 这类内部词汇固化成线上契约；</li>
 *   <li>{@code LedgerEntryListResponse.balanceSnapshotMinor} / {@code currency}：流水用例只返回分录页，
 *       补快照要再读一次钱包（未开户用户还会拿到 404），且两次读取可能落在不同余额上，
 *       因此省略——余额快照的唯一出口是 {@code GET /wallet}。</li>
 * </ul>
 *
 * <p><b>槽位</b>：契约没有槽位维度，对外流水固定读 {@link LedgerBalanceSlot#AVAILABLE}。
 * 提现出款记在 FROZEN 槽位（见 {@code WalletApplicationService#completeWithdrawal}），
 * 因此那一腿不出现在本列表里；可用侧只出现它的冻结腿。
 *
 * <p><b>category 过滤</b>：契约的 {@code LedgerCategory} 是展示归类，分录上的真相是
 * {@link LedgerSourceType}。两侧只在五个类别上有一一对应关系（映射表见 {@link #sourceTypesOf}），
 * 其余类别按 {@code statementOf} 的要求<b>显式拒绝而不是退化成"不过滤"</b>——
 * 退化成不过滤会让用户换个类别就看到全量流水。
 */
@RestController
@RequestMapping("/api/v2/wallet")
public class V2WalletController {

    private final WalletApplicationService wallets;
    private final PaymentApplicationService payments;
    private final ChannelPaymentSupport channelSupport;

    public V2WalletController(WalletApplicationService wallets, PaymentApplicationService payments,
                              ChannelPaymentSupport channelSupport) {
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.channelSupport = Objects.requireNonNull(channelSupport, "channelSupport");
    }

    // ------------------------------------------------------------------ 余额快照

    /**
     * 钱包余额快照（契约 {@code GET /api/v2/wallet}）。
     *
     * <p>归属由用例侧"租户 + ownerId"两个条件同时决定，客户端不传账户号也就无从指定别人的账户。
     * 钱包读模型在首笔资金事实投影时才建档（建档是 {@code openWalletAccount} 的写职责），
     * 因此从未发生过资金动作的用户得到 404；本类不在读路径上顺手开户。
     */
    @GetMapping
    public WalletView getWallet(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        WalletAccount wallet = wallets.walletOf(actor.tenantId(), actor.actorId());
        // V173 售后冻结：卖家能看见"这部分钱为什么提不走"（口径与提现闸门完全同一个来源）
        return viewOf(wallet, wallets.afterSaleHold(actor.tenantId(), wallet.accountId()));
    }

    // ------------------------------------------------------------------ 充值下单

    /**
     * 充值下单（契约 {@code POST /api/v2/wallet/top-up}，201 + {@code TopUpResult}）。
     *
     * <p>本路由建的是<b>支付意图</b>，不是入账：钱有没有真收到由渠道回调决定（回调走
     * {@code PaymentCallbackApplicationService}），所以响应里没有任何余额变化，
     * 也绝不调用 {@code WalletApplicationService#creditTopUp}——那是人工/补偿入账的入口，
     * 让一次 POST 直接加钱等于把"渠道是否收到钱"交给请求方。
     *
     * <p>三步顺序是刻意的：
     * <ol>
     *   <li><b>先解析商户号再产生任何写</b>：{@code payments.merchantIdOf} 解析不出收单主体时抛
     *       503，此时既没开户也没建单——反过来先开户再失败，会在账本里留下一批空账户；</li>
     *   <li><b>钱包账户按"缺才开"处理</b>：{@code findWalletAccount} 命中就直接复用，
     *       {@code openWalletAccount} 自身对唯一键幂等（并发首充只会有一条账户行）；
     *       入账账户与申请人钱包是同一个账户，{@code postCaptureFact} 正是用
     *       {@code payee == wallet} 这个等式把来源判成 {@code TOP_UP} 而不是 {@code PAYMENT_CAPTURE}；</li>
     *   <li><b>回读订单而不是照抄入参</b>：响应来自 {@code findForTenant} 的那一行，
     *       幂等重放（同键同摘要）因此返回首次那笔订单的真实状态，而不是请求体里的数字。</li>
     * </ol>
     *
     * <p><b>{@code gatewayParams} 的时序</b>（契约里是可选对象）：渠道调起参数由
     * {@code PaymentGatewayPort.createPayment} 产生，而该端口只能由 durable worker 异步调用。
     * 新单响应里它必然缺席（worker 还没外呼）；幂等重放回读已授权订单时会随响应下发。
     * 客户端的正规路径是拿 {@code paymentId} 轮询 {@code GET /api/v2/payments/{id}}——
     * 订单 AUTHORIZED 后收银台参数随详情下发（V20 checkout_params 落点）。
     *
     * <p>守卫顺序：401（未认证）→ 400（缺 Idempotency-Key，契约把 400 列在本操作上，
     * 漏带头是客户端可自纠的错误，不该被 503 掩盖）→ 503（付款人未绑定微信、
     * {@code clientBackUrl} 无落点、商户号未登记）。
     */
    @PostMapping("/top-up")
    @ResponseStatus(HttpStatus.CREATED)
    public TopUpView walletTopUp(@RequestBody @Valid TopUpRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "钱包充值下单");
        requireNoDestinationHint(body.clientBackUrl());
        // 客户端的 channel 是建议值：学校收款账号挂在天阙收单时由部署配置
        // （feige.v2.payment.tenant-channels）按租户改写为 TIANQUE，客户端无需感知渠道差异。
        PaymentChannel channel = channelSupport.channelOf(actor.tenantId(), switch (body.channel()) {
            case WECHAT -> PaymentChannel.WECHAT;
            case TIANQUE -> PaymentChannel.TIANQUE;
        });
        String merchantId = payments.merchantIdOf(actor.tenantId(), channel);
        String payerOpenid = channelSupport.payerOpenidOf(actor.tenantId(), actor.actorId());
        Money amount = Money.ofMinor(body.amountMinor(), body.currency());
        LedgerAccount wallet = wallets.findWalletAccount(actor.tenantId(), actor.actorId(), amount.currency())
                .orElseGet(() -> wallets.openWalletAccount(actor.tenantId(), actor.actorId(), amount.currency()));
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(actor.tenantId(), actor.actorId(),
                        wallet.accountId(), wallet.accountId(), merchantId, channel, amount,
                        com.feige.v2.contracts.money.PaymentBizType.WALLET_TOP_UP.name(), wallet.accountId(),
                        V2Requests.idempotencyKey(request), TraceIdFilter.of(request), payerOpenid));
        PaymentOrder order = payments.findForTenant(actor.tenantId(), created.paymentOrderId());
        // 幂等重放回读的订单若已 AUTHORIZED，收银台参数随首次响应下发；新单为空（worker 尚未外呼），
        // 客户端随后轮询 GET /payments/{id} 获取。
        Map<String, String> gatewayParams =
                order.checkoutParams().isEmpty() ? null : order.checkoutParams();
        return new TopUpView(order.orderId().value(), order.amount().minor(), order.amount().currency(),
                V2PaymentController.statusOf(order.state()), gatewayParams, order.expiresAt());
    }

    // ------------------------------------------------------------------ 流水

    /**
     * 钱包流水（契约 {@code GET /api/v2/wallet/ledger}）。
     *
     * <p>账户收敛、槽位与来源集合都交给 {@code statementOf}：它按"租户 + ownerId"解析账户，
     * 客户端不传 accountId，游标翻页因此不是遍历别人账本的通道。未开户用户得到空页而不是 404。
     */
    @GetMapping("/ledger")
    public LedgerPage listWalletLedger(@RequestParam(required = false) String cursor,
                                       @RequestParam(defaultValue = "20") int limit,
                                       @RequestParam(required = false) String category,
                                       HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        Set<LedgerSourceType> sourceTypes = sourceTypesOf(category);
        CursorPage<LedgerEntry> page = wallets.statementOf(actor.tenantId(), actor.actorId(),
                LedgerBalanceSlot.AVAILABLE, sourceTypes, blankToNull(cursor), limit);
        return new LedgerPage(page.items().stream().map(V2WalletController::viewOf).toList(), page.nextCursor(),
                page.hasMore());
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code TopUpRequest}；未声明字段由 {@code fail-on-unknown-properties} 拒成 400。 */
    public record TopUpRequest(@NotNull @Min(value = 100, message = "充值金额至少 1 元") Long amountMinor,
                               @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
                               @NotNull TopUpChannel channel,
                               @Size(max = 512) String clientBackUrl) {
    }

    /** 契约 {@code TopUpRequest.channel} 的取值集合（比全局 {@code PaymentChannel} 窄）。 */
    public enum TopUpChannel {
        WECHAT, TIANQUE
    }

    /** 契约 {@code LedgerCategory}。 */
    public enum LedgerCategory {
        TOP_UP, PAYMENT, REFUND, SETTLEMENT, WITHDRAWAL, TIP, SCORE_REDEEM, AI_USAGE, AI_REFUND, ADJUSTMENT
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code TopUpResult}；{@code gatewayParams} 仅在重放已授权订单时非空，见 {@link #walletTopUp}。 */
    public record TopUpView(String paymentId, long amountMinor, String currency, String state,
                            Map<String, String> gatewayParams, Instant expiresAt) {
    }

    /**
     * 契约 {@code WalletAccount}。
     *
     * <p>{@code afterSaleHoldMinor} 只在确有售后冻结时下发（非零），缺省表示没有——
     * 与 {@code default-property-inclusion: non_null} 一致，不给页面一个"0 元冻结中"的假条目。
     */
    public record WalletView(String accountId, String currency, long availableAmountMinor, long frozenAmountMinor,
                             Instant updatedAt, Long afterSaleHoldMinor) {
    }

    /** 契约 {@code LedgerEntryListResponse}。 */
    public record LedgerPage(List<LedgerEntryView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code LedgerEntry}。 */
    public record LedgerEntryView(String entryId, Instant occurredAt, String businessEventId, String category,
                                  String direction, long amountMinor, String currency, Long balanceAfterMinor,
                                  String relatedId) {
    }

    // ------------------------------------------------------------------ 映射

    static WalletView viewOf(WalletAccount wallet, Money afterSaleHold) {
        Long holdMinor = afterSaleHold == null || afterSaleHold.isZero() ? null : afterSaleHold.minor();
        return new WalletView(wallet.accountId().value(), wallet.currency(), wallet.available().minor(),
                wallet.frozen().minor(), wallet.updatedAt(), holdMinor);
    }

    static LedgerEntryView viewOf(LedgerEntry entry) {
        return new LedgerEntryView(entry.entryId().value(), entry.occurredAt(), entry.businessEventId(),
                categoryOf(entry.sourceType()).name(), entry.direction().name(), entry.amount().minor(),
                entry.amount().currency(), minorOrNull(entry.balanceAfter()), valueOrNull(entry.sourceId()));
    }

    /** 分录来源类型 → 契约归类；{@code ADJUSTMENT} 是"非标准资金动作"的粗粒度兜底桶。 */
    static LedgerCategory categoryOf(LedgerSourceType sourceType) {
        return switch (sourceType) {
            case TOP_UP -> LedgerCategory.TOP_UP;
            case PAYMENT_CAPTURE -> LedgerCategory.PAYMENT;
            case REFUND -> LedgerCategory.REFUND;
            case SETTLEMENT -> LedgerCategory.SETTLEMENT;
            case WITHDRAWAL -> LedgerCategory.WITHDRAWAL;
            // 冻结/解冻是同一账户内的槽位转移、红冲与期初导入不是业务进出账、争议挂账待人工裁决：
            // 契约没有这五个枚举位，并入 ADJUSTMENT 是"少披露"，要区分需契约补枚举。
            case FREEZE, UNFREEZE, REVERSAL, OPENING, CHANNEL_DISPUTE -> LedgerCategory.ADJUSTMENT;
        };
    }

    private static LedgerCategory parseCategory(String raw) {
        try {
            return LedgerCategory.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("category 不是契约取值", ex);
        }
    }

    /**
     * 契约归类 → 允许下推给 {@code statementOf} 的来源集合。只给 {@link #categoryOf} 的严格逆映射，
     * 其余一律 503。
     *
     * <p>尤其是 {@code WITHDRAWAL}：提现出款腿今天记的来源是 {@code SETTLEMENT}、冻结腿是
     * {@code FREEZE}（{@code statementOf} 的 javadoc 与 {@code TenantScopedReadTest} 都写明了），
     * 悄悄翻成"来源 = WITHDRAWAL"会稳定筛不出东西，翻成 {@code SETTLEMENT} 又会把放款/活动费混进来。
     */
    private static Set<LedgerSourceType> sourceTypesOf(String category) {
        if (category == null || category.isBlank()) {
            return Set.of();
        }
        LedgerCategory parsed = parseCategory(category);
        return switch (parsed) {
            case TOP_UP -> Set.of(LedgerSourceType.TOP_UP);
            case PAYMENT -> Set.of(LedgerSourceType.PAYMENT_CAPTURE);
            case REFUND -> Set.of(LedgerSourceType.REFUND);
            case SETTLEMENT -> Set.of(LedgerSourceType.SETTLEMENT);
            case ADJUSTMENT -> EnumSet.of(LedgerSourceType.FREEZE, LedgerSourceType.UNFREEZE,
                    LedgerSourceType.REVERSAL, LedgerSourceType.OPENING, LedgerSourceType.CHANNEL_DISPUTE);
            case WITHDRAWAL -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "按 category=WITHDRAWAL 筛选未装配：提现出款腿记的来源是 SETTLEMENT、冻结腿是 FREEZE，"
                            + "按 WITHDRAWAL 来源筛永远筛不出条目");
            case TIP, SCORE_REDEEM, AI_USAGE, AI_REFUND -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "按 category=" + parsed + " 筛选未装配：这类资金事实在分录上统统落成 SETTLEMENT 或 REVERSAL，"
                            + "按来源筛必然混入其它业务");
        };
    }

    /** 余额链上的槽位余额；分录金额为正数由领域保证（方向由 debit/credit 表达）。 */
    private static Long minorOrNull(Money money) {
        return money == null ? null : money.minor();
    }

    private static String valueOrNull(PublicId id) {
        return id == null ? null : id.value();
    }

    /**
     * 契约的 {@code clientBackUrl} 是"支付完成后回哪儿"，而 V2 的支付订单不持有回调后跳转地址
     * （{@code PaymentOrder} 无该列，渠道下单参数由适配器现拼）。收下即丢失会让用户在渠道收银台
     * 回跳到错误页面，因此非空时显式失败，而不是静默丢弃。
     */
    private static void requireNoDestinationHint(String clientBackUrl) {
        if (clientBackUrl != null && !clientBackUrl.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("clientBackUrl 未装配：支付订单不持有回跳地址字段");
        }
    }

    // ------------------------------------------------------------------ 三条资金路由共用的守卫

    /** 契约把 {@code Idempotency-Key} 标为 required：缺头是 400，不能放进领域后炸成不可定位的 500。 */
    static void requireIdempotencyKey(HttpServletRequest request, String what) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of(what + "必须携带 Idempotency-Key 头");
        }
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
