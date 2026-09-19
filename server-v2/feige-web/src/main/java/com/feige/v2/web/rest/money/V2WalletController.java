package com.feige.v2.web.rest.money;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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

    public V2WalletController(WalletApplicationService wallets) {
        this.wallets = Objects.requireNonNull(wallets, "wallets");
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
        return viewOf(wallets.walletOf(actor.tenantId(), actor.actorId()));
    }

    // ------------------------------------------------------------------ 充值下单

    /**
     * 充值下单（契约 {@code POST /api/v2/wallet/top-up}，201 + {@code TopUpResult}）。
     *
     * <p><b>本路由今天只能诚实失败（503）</b>，缺的是"商户号"这一项事实，而它是领域硬要求：
     * {@code PaymentOrder.create} 对空白商户号直接 {@code VALIDATION_FAILED}
     * （"支付订单必须绑定商户号"），回调侧又用 {@code Objects.equals(order.merchantId(),
     * callback.merchantId())} 拒收商户号不一致的收款确认。商户号只有两个存放处，都在交付层够不着的地方：
     * <ul>
     *   <li>{@code feige.v2.payment.wechat.merchant-id}：部署级配置，由 bootstrap 的配置类以
     *       {@code @Value} 读出后注入 infrastructure 的渠道适配器（{@code rest} 依赖这两个模块之一
     *       都是 ArchUnit 明令禁止的）；</li>
     *   <li>{@code MoneyConfiguration.merchantTenants}：商户号 → 租户的反向钉扎，服务于回调归属；
     *       一个租户可挂多个商户号，反查不是函数。</li>
     * </ul>
     * money 侧没有"租户 + 渠道 → 商户号"的解析用例，控制器也不该自己拿部署配置拼一个（那是把资金
     * 准入规则搬进适配器）。<b>需要补的用例</b>：{@code PaymentApplicationService#merchantIdOf(tenantId,
     * channel)}（或等价的渠道配置出口）。补齐后本方法按下列序列实现，字段都已核对：
     * <ol>
     *   <li>{@code wallets.findWalletAccount(tenantId, actorId)}，缺失则
     *       {@code wallets.openWalletAccount(tenantId, actorId, currency)} 建钱包账户；</li>
     *   <li>{@code payments.createPayment(new CreatePaymentCommand(tenantId, actorId, 钱包账户,
     *       同一钱包账户作 payeeAccountId, 商户号, PaymentChannel.WECHAT,
     *       Money.ofMinor(amountMinor, currency), key, traceId))}——入账账户就是申请人自己的钱包：
     *       {@code postCaptureFact} 正是用 {@code payee == wallet} 这个等式把来源判成 {@code TOP_UP}
     *       而不是 {@code PAYMENT_CAPTURE}；</li>
     *   <li>{@code payments.findForTenant(tenantId, 订单号)} 回读订单并翻成 {@code TopUpResult}：
     *       {@code paymentId}/{@code amountMinor}/{@code currency}/{@code state}/{@code expiresAt}
     *       都有事实，{@code gatewayParams} 没有——渠道调起参数由 {@code CheckoutTicket} 产生，
     *       而 {@code PaymentGatewayPort} 只能由 durable worker 调用（事务提交回调里发 HTTP 被禁止），
     *       所以创建响应里只能省略该可选字段。</li>
     * </ol>
     *
     * <p><b>为什么不是 {@code creditTopUp}</b>：{@code WalletApplicationService#creditTopUp} 的 javadoc
     * 写明它是"人工/补偿入账（正常充值入账由支付确认路径完成）"，并要求调用方给出
     * {@code businessEventId} 与 {@code sourceId}。让客户端一次 {@code POST /top-up} 就直接加钱，
     * 等于把"渠道是否真收到钱"交给请求方，而契约的 {@code summary} 正是"实际入账由渠道回调驱动"。
     * 因此本路由的正确实现是 {@code createPayment}，不是 {@code creditTopUp}。
     *
     * <p>缺 {@code Idempotency-Key} 的 400 排在能力缺口判定<b>之前</b>：契约把 400 列在本操作上，
     * 漏带头是客户端可自纠的错误，不该被 503 掩盖。
     */
    @PostMapping("/top-up")
    @ResponseStatus(HttpStatus.CREATED)
    public void walletTopUp(@RequestBody @Valid TopUpRequest body, HttpServletRequest request) {
        // 认证前置：未登录一律 401，能力缺口的 503 不允许变成匿名请求的探测面。
        V2Requests.tenant(request);
        requireIdempotencyKey(request, "钱包充值下单");
        requireNoDestinationHint(body.clientBackUrl());
        // 契约的 TopUpRequest.channel 是 [WECHAT, TIANQUE]，域内 PaymentChannel 只有
        // WECHAT / WECHAT_FALLBACK：天阙通道尚未迁入 V2。
        if (body.channel() == TopUpChannel.TIANQUE) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("充值渠道 TIANQUE 未装配：支付渠道枚举只有微信主渠道与备用渠道");
        }
        throw merchantNotResolvable("充值下单");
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
    public record TopUpRequest(@NotNull Long amountMinor,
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

    /** 契约 {@code WalletAccount}。 */
    public record WalletView(String accountId, String currency, long availableAmountMinor, long frozenAmountMinor,
                             Instant updatedAt) {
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

    static WalletView viewOf(WalletAccount wallet) {
        return new WalletView(wallet.accountId().value(), wallet.currency(), wallet.available().minor(),
                wallet.frozen().minor(), wallet.updatedAt());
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

    /** 商户号解析缺失的统一出口（成因见 {@link #walletTopUp}）。 */
    static V2Exception merchantNotResolvable(String what) {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of(what + "未装配：支付订单要求绑定商户号，"
                + "而 money 没有\"租户 + 渠道 → 商户号\"的解析用例（商户号只存在于部署配置与回调钉扎映射里）");
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
