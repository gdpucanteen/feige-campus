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
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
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
 *   <li>{@code reviewNote}：仅当单被驳回/红冲时，把聚合上真实存在的 {@code failureReason}
 *       回显为审核意见；申请阶段没有审核意见时该字段省略（non_null）。
 *       {@code reviewerId} 仍省略：结算记录的 {@code operatorId} 是<b>申请人</b>
 *       （{@code settled()} 不会改写它），把它当 {@code reviewerId} 回显是凭空造一个审核事实。</li>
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
                            // P0-04：渠道已受理/转人工核实仍属"处理中"（冻结保持），对用户口径同 REQUESTED。
                            case REQUESTED -> Set.of(SettlementRecord.State.PENDING,
                                    SettlementRecord.State.PAYOUT_ACCEPTED, SettlementRecord.State.STUCK);
                            case PAID -> Set.of(SettlementRecord.State.SETTLED);
                            case FAILED -> Set.of(SettlementRecord.State.FAILED, SettlementRecord.State.REVERSED);
                        });
        return new WithdrawalPage(page.items().stream().map(V2WithdrawalController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 自助提现能力（契约 {@code GET /api/v2/withdrawals/capability}）。
     *
     * <p>前端用它在进入页面时决定「提现入口是否可用」，而不是让用户填完金额、点确认后
     * 才收到 503。出款轨道未装配时 {@link #requestWithdrawal} 仍然 fail-closed，二者同源：
     * {@code enabled=false} 时申请端点必然拒绝。
     */
    @GetMapping("/capability")
    public WithdrawalCapabilityView capability(HttpServletRequest request) {
        V2Requests.tenant(request);
        // D1（PM 2026-11-03）：自助提现首发关闭——即使出款渠道已配置也不面向用户开放。
        // capability 与 POST 同源：enabled=false 时申请端点必然 503（同一条产品口径，两种表象）。
        return new WithdrawalCapabilityView(false, true, "SELF_WITHDRAWAL_DISABLED");
    }

    /**
     * 提现单详情（契约 {@code GET /api/v2/withdrawals/{id}}）。
     */
    @GetMapping("/{id}")
    public WithdrawalView getWithdrawal(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return viewOf(wallets.findWithdrawalForOwner(actor.tenantId(), actor.actorId(), requireId(id)));
    }

    /**
     * 发起提现申请（契约 {@code POST /api/v2/withdrawals}）。
     *
     * <p><b>fail-closed</b>：当前没有真实出款轨道（无持久化收款目标、无生产出款调用方），
     * 一旦调用 {@code requestWithdrawal} 就会把可用余额冻结成 FROZEN 却永远无法出款/解回。
     * 因此本路由在<b>任何写之前</b>校验幂等键与金额，然后抛 503
     * {@code CAPABILITY_NOT_CONFIGURED}——绝不产生挂起冻结。接通出款渠道后，把此处替换为
     * {@code wallets.requestWithdrawal(...) } 调用即可，请求/响应形状不变。
     *
     * <p>守卫顺序：401 → 400（缺 Idempotency-Key / 金额非法）→ 503（出款轨道未装配）。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WithdrawalView requestWithdrawal(@RequestBody @Valid WithdrawalCreateRequest body,
                                            HttpServletRequest request) {
        V2Requests.tenant(request); // 登录态闸：自助提现未接通，上下文不参与后续逻辑
        requireIdempotencyKey(request, "提现申请");
        // 不读余额、不开户、不冻结：直接拒绝，免得留下永远出不了款的挂起单。
        // D1：自助提现首发关闭，能力面 capability 同源 false；需要提现请走管理员后台人工处理。
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "自助提现首发暂未开放：如需提现请联系管理员在后台登记收款方式并人工处理");
    }

    public enum WithdrawalStatus {
        REQUESTED, PAID, FAILED
    }

    /** 契约 {@code WithdrawalCapability}：enabled=false 时 reason 给出机器可读原因；disabled 供低代码条件显隐。 */
    public record WithdrawalCapabilityView(boolean enabled, boolean disabled, String reason) {
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code WithdrawalCreateRequest}；未声明字段由 fail-on-unknown-properties 拒成 400。 */
    public record WithdrawalCreateRequest(@NotNull @Min(value = 100, message = "提现金额至少 1 元") Long amountMinor,
                                          @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code WithdrawalListResponse}。 */
    public record WithdrawalPage(List<WithdrawalView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code WithdrawalOrder}；领域没有的字段见类注释。 */
    public record WithdrawalView(String id, Long amountMinor, String currency, String status, Instant paidAt,
                                 Instant createdAt, String reviewNote) {
    }

    // ------------------------------------------------------------------ 映射

    static WithdrawalView viewOf(SettlementRecord record) {
        return new WithdrawalView(record.settlementId().value(), record.amount().minor(), record.amount().currency(),
                statusOf(record.state()), record.settledAt(), record.requestedAt(), record.failureReason());
    }

    /** 领域结算状态 → 契约提现状态（词汇差见类注释）。 */
    static String statusOf(SettlementRecord.State state) {
        if (state == null) {
            return null;
        }
        return switch (state) {
            // 渠道受理/转人工核实都还在"钱没最终落地"的处理中态，对用户口径同 REQUESTED（P0-04）。
            case PENDING, PAYOUT_ACCEPTED, STUCK -> "REQUESTED";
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

    /** 契约把 {@code Idempotency-Key} 标为 required：缺头是 400，不能放进领域后炸成不可定位的 500。 */
    private static void requireIdempotencyKey(HttpServletRequest request, String what) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of(what + "必须携带 Idempotency-Key 头");
        }
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
