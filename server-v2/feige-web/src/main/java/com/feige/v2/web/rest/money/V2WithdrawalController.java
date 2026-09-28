package com.feige.v2.web.rest.money;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提现历史查询面（契约 {@code listWithdrawals} / {@code getWithdrawal}）。
 *
 * <p>提现申请必须先有真实出款轨道。当前仅有冻结与 PENDING 结算单，没有持久化的渠道、
 * 收款目标或生产出款调用方；申请入口因此拒绝写入，以免余额无限期冻结。已有记录仍可读取。
 *
 * <p>租户归属同样由用例承担：列表按"租户 + 当前用户"收敛（提现记录的付款方就是申请人在本租户的
 * 钱包账户，这一跳必须发生在用例内），详情走 {@code findWithdrawalForOwner}，同时复核
 * 租户、申请人钱包与 {@code kind}——同校其他人的提现单和放款单都按不存在处理。
 *
 * <p><b>领域没有的契约字段一律省略</b>（{@code default-property-inclusion: non_null}）：
 * <ul>
 *   <li>{@code WithdrawalOrder.channel}：结算记录里没有列；读取历史结算单时不虚构渠道。</li>
 *   <li>{@code feeAmountMinor} / {@code netAmountMinor}：手续费与到账净额没有事实来源
 *       （结算命令只有一个金额），省略——填 0 会让用户以为"免手续费、全额到账"；</li>
 *   <li>{@code reviewNote} / {@code reviewerId}：提现申请阶段没有审核人与审核意见。
 *       特别注意结算记录的 {@code operatorId} 是<b>申请人</b>（{@code settled()} 不会改写它），
 *       把它当 {@code reviewerId} 回显是凭空造一个审核事实，因此省略；
 *       聚合里的 {@code failureReason} 在契约里没有落点，同样只能省略。</li>
 * </ul>
 *
 * <p><b>状态词汇差</b>：领域结算状态是 {@code PENDING/SETTLED/FAILED/REVERSED}，契约
 * 仅提供 {@code REQUESTED/PAID/FAILED} 三种实际有事实支撑的状态；V2 提现没有人工审核档。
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
     * <p>{@code status} 在仓储里与租户、付款账户、提现类型一并过滤，然后才分页；
     * {@code FAILED} 包括出款失败与已红冲的记录。
     * 未开钱包的用户没有提现可查，得到空页而不是 404。
     */
    @GetMapping
    public WithdrawalPage listWithdrawals(@RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          @RequestParam(required = false) WithdrawalStatus status,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<SettlementRecord> page = status == null
                ? wallets.listWithdrawals(actor.tenantId(), actor.actorId(), blankToNull(cursor), limit)
                : wallets.listWithdrawals(actor.tenantId(), actor.actorId(), blankToNull(cursor), limit,
                        switch (status) {
                            case REQUESTED -> Set.of(SettlementRecord.State.PENDING);
                            case PAID -> Set.of(SettlementRecord.State.SETTLED);
                            case FAILED -> Set.of(SettlementRecord.State.FAILED, SettlementRecord.State.REVERSED);
                        });
        return new WithdrawalPage(page.items().stream().map(V2WithdrawalController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 提现单详情（契约 {@code GET /api/v2/withdrawals/{id}}）。
     */
    @GetMapping("/{id}")
    public WithdrawalView getWithdrawal(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return viewOf(wallets.findWithdrawalForOwner(actor.tenantId(), actor.actorId(), requireId(id)));
    }

    public enum WithdrawalStatus {
        REQUESTED, PAID, FAILED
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
            // 被拒、渠道失败、出款后红冲三者在契约里只有"没成"这一档可用。
            case FAILED, REVERSED -> "FAILED";
        };
    }

    // ------------------------------------------------------------------ 私有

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
