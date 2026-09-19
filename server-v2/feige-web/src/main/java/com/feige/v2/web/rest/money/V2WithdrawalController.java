package com.feige.v2.web.rest.money;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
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
 * 提现交付面（契约 {@code listWithdrawals} / {@code createWithdrawal} / {@code getWithdrawal}）。
 *
 * <p>提现是两阶段的：申请时把资金冻结到 FROZEN 槽位并登记 PENDING 结算记录，出款由
 * {@code completeWithdrawal} 消费同一笔冻结。本类只做"申请 + 读取"，
 * 余额是否够、能不能出款都由 {@link WalletApplicationService} 的余额链与状态机裁决；
 * 交付层预查余额只会多出一个可绕过闸门的窗口（并且必然与真正扣款时的余额不是一回事）。
 *
 * <p>租户归属同样由用例承担：列表按"租户 + 当前用户"收敛（提现记录的付款方就是申请人在本租户的
 * 钱包账户，这一跳必须发生在用例内），详情走 {@code findWithdrawalForTenant}，它除了租户还复核
 * {@code kind}——拿放款单号来查提现同样 404，提现单因此不是一个可按任意结算记录遍历的入口。
 *
 * <p><b>领域没有的契约字段一律省略</b>（{@code default-property-inclusion: non_null}）：
 * <ul>
 *   <li>{@code WithdrawalOrder.channel}：出款渠道（契约的 {@code WECHANGE_BANK}/{@code WECHAT_CHANGE}/
 *       {@code CAMPUS_CARD}）在结算记录里没有列——V2 的提现结算只登记"从哪个钱包账户出多少钱"，
 *       打款轨道由出款侧决定。请求里的 {@code channel} 因此<b>不落库也不回显</b>，
 *       本类不把它写进响应去暗示"钱会走这条轨道"；</li>
 *   <li>{@code feeAmountMinor} / {@code netAmountMinor}：手续费与到账净额没有事实来源
 *       （结算命令只有一个金额），省略——填 0 会让用户以为"免手续费、全额到账"；</li>
 *   <li>{@code reviewNote} / {@code reviewerId}：提现申请阶段没有审核人与审核意见。
 *       特别注意结算记录的 {@code operatorId} 是<b>申请人</b>（{@code settled()} 不会改写它），
 *       把它当 {@code reviewerId} 回显是凭空造一个审核事实，因此省略；
 *       聚合里的 {@code failureReason} 在契约里没有落点，同样只能省略。</li>
 * </ul>
 *
 * <p><b>状态词汇差</b>：领域结算状态是 {@code PENDING/SETTLED/FAILED/REVERSED}，契约
 * {@code WithdrawalStatus} 多了 {@code APPROVED} 与 {@code REJECTED}。V2 提现是"申请即冻结、
 * 出款即结算"两阶段，<b>没有人工审核档</b>，所以 {@code APPROVED} 永不出现在响应里；
 * 被拒（{@code rejectWithdrawal}）与渠道失败都落 {@code FAILED}，出款后被红冲（{@code REVERSED}）
 * 也归 {@code FAILED}（三者共同的事实是"钱没有出去/已冲回"），要区分需契约与领域同时补阶段。
 */
@RestController
@RequestMapping("/api/v2/withdrawals")
public class V2WithdrawalController {

    private final WalletApplicationService wallets;

    public V2WithdrawalController(WalletApplicationService wallets) {
        this.wallets = Objects.requireNonNull(wallets, "wallets");
    }

    /**
     * 我的提现单（契约 {@code GET /api/v2/withdrawals}）。
     *
     * <p>{@code status} 过滤无法兑现：结算仓储的按账户查询没有状态谓词，而契约的
     * {@code WithdrawalStatus} 比领域状态多一档（见类注释），按它做谓词会静默返回错集，所以显式 503。
     * 未开钱包的用户没有提现可查，得到空页而不是 404。
     */
    @GetMapping
    public WithdrawalPage listWithdrawals(@RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          @RequestParam(required = false) String status,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (status != null && !status.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("按提现状态筛选未装配：提现结算记录没有状态谓词，"
                    + "且契约的 WithdrawalStatus 比领域状态多一档");
        }
        CursorPage<SettlementRecord> page = wallets.listWithdrawals(actor.tenantId(), actor.actorId(),
                blankToNull(cursor), limit);
        return new WithdrawalPage(page.items().stream().map(V2WithdrawalController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 发起提现（契约 {@code POST /api/v2/withdrawals}，201 + {@code WithdrawalOrder}）。
     *
     * <p>账户由"租户 + 当前用户"解析，客户端不传账户号：{@link WalletApplicationService}
     * 的两个入口都要求 {@code walletAccountId}，把用户收敛成账户这一跳必须有用例依据
     * （{@code findWalletAccount}），不能由客户端指定。尚未建钱包读模型的用户得到 404——
     * 提现必须有可冻结的余额，本类不在写路径上开一个空账户。
     *
     * <p>响应回读 {@code findWithdrawalForTenant}：{@code WithdrawalResult} 不带 {@code requestedAt}，
     * 而契约的 {@code createdAt} 必填。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WithdrawalView createWithdrawal(@RequestBody @Valid WithdrawalCreateRequest body,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        V2WalletController.requireIdempotencyKey(request, "提现申请");
        requireNoPayeeAccount(body.accountRef());
        PublicId walletAccountId = wallets.findWalletAccount(actor.tenantId(), actor.actorId())
                .map(account -> account.accountId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("当前用户在本校尚无钱包账户，无法提现"));
        WalletApplicationService.WithdrawalResult requested = wallets.requestWithdrawal(actor.tenantId(),
                walletAccountId, Money.ofMinor(body.amountMinor(), body.currency()),
                V2Requests.idempotencyKey(request), actor.actorId(), TraceIdFilter.of(request));
        return viewOf(wallets.findWithdrawalForTenant(actor.tenantId(), requested.withdrawalId()));
    }

    /**
     * 提现单详情（契约 {@code GET /api/v2/withdrawals/{id}}）。
     */
    @GetMapping("/{id}")
    public WithdrawalView getWithdrawal(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return viewOf(wallets.findWithdrawalForTenant(actor.tenantId(), requireId(id)));
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code WithdrawalCreateRequest}。 */
    public record WithdrawalCreateRequest(@NotNull Long amountMinor,
                                          @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
                                          @NotNull WithdrawalChannel channel,
                                          @Size(max = 64) String accountRef) {
    }

    /** 契约 {@code WithdrawalCreateRequest.channel} 的取值集合（与支付渠道不通用）。 */
    public enum WithdrawalChannel {
        WECHANGE_BANK, WECHAT_CHANGE, CAMPUS_CARD
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code WithdrawalListResponse}。 */
    public record WithdrawalPage(List<WithdrawalView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code WithdrawalOrder}；领域没有的字段见类注释。 */
    public record WithdrawalView(String id, Long amountMinor, String currency, String status, Instant paidAt,
                                 Instant createdAt) {
    }

    // ------------------------------------------------------------------ 映射

    static WithdrawalView viewOf(SettlementRecord record) {
        return new WithdrawalView(record.settlementId().value(), record.amount().minor(), record.amount().currency(),
                statusOf(record.state()), record.settledAt(), record.requestedAt());
    }

    /** 领域结算状态 → 契约提现状态（词汇差见类注释）。 */
    static String statusOf(SettlementRecord.State state) {
        if (state == null) {
            return null;
        }
        return switch (state) {
            case PENDING -> "REQUESTED";
            case SETTLED -> "PAID";
            // 被拒、渠道失败、出款后红冲三者在契约里只有"没成"这一档可用（APPROVED 无对应阶段）。
            case FAILED, REVERSED -> "FAILED";
        };
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 契约的 {@code accountRef} 是"收款账户引用（不是明文账号）"，而提现结算记录不持有任何收款目标。
     * 收下即丢失会让用户以为钱会打到这张卡/这个账户，所以非空时显式失败，而不是静默丢弃。
     */
    private static void requireNoPayeeAccount(String accountRef) {
        if (accountRef != null && !accountRef.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("accountRef 未装配：提现结算记录不持有收款账户，"
                    + "需先由资金域登记出款轨道与收款目标");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
