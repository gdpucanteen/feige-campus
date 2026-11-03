package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.identity.application.WechatPayerQueryService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminAuditService.SensitiveAction;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提现队列与裁决（契约 {@code /api/v2/admin/withdrawals*}，V77）。
 *
 * <p>资金事实的领域闸全部在 {@link WalletApplicationService}：放款只消费已冻结槽位、
 * 驳回只在 PENDING 态解冻回可用余额，两者都走结算记录的版本 CAS 并落资金侧审计。
 * 本控制器只做三件事：moneyOperator 角色闸、租户收窄的队列读、动作回执与
 * operation_audit 登记（与资金侧审计双轨——这边记"哪个管理员何时裁决"，那边记"账怎么动的"）。
 */
@RestController
@RequestMapping("/api/v2/admin/withdrawals")
public class V2AdminWithdrawalController {

    /** 管理端列表分页上限：与管理端其它队列同一口径（AdminQueryService.MAX_PAGE_SIZE）。 */
    private static final int MAX_PAGE_SIZE =
            com.feige.v2.platform.operation.AdminQueryService.MAX_PAGE_SIZE;

    private static final Set<SettlementRecord.State> QUEUE_STATES =
            Set.of(SettlementRecord.State.PENDING, SettlementRecord.State.PAYOUT_ACCEPTED,
                    SettlementRecord.State.STUCK, SettlementRecord.State.SETTLED,
                    SettlementRecord.State.FAILED, SettlementRecord.State.REVERSED);

    private final WalletApplicationService wallets;
    private final AdminAuditService adminAudit;
    private final WechatPayerQueryService payerQuery;
    /** P1-05：提现裁决是单点即可动他人资金的动作，必须先过管理员二次因子。 */
    private final AdminMfaService adminMfa;

    private static final String MFA_HEADER = "X-MFA-Code";

    public V2AdminWithdrawalController(WalletApplicationService wallets, AdminAuditService adminAudit,
                                       WechatPayerQueryService payerQuery, AdminMfaService adminMfa) {
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.payerQuery = Objects.requireNonNull(payerQuery, "payerQuery");
        this.adminMfa = Objects.requireNonNull(adminMfa, "adminMfa");
    }

    @GetMapping
    public WithdrawalListView queue(@RequestParam(required = false) String cursor,
                                    @RequestParam(defaultValue = "20") int limit,
                                    @RequestParam(required = false) SettlementRecord.State state,
                                    HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
        Set<SettlementRecord.State> states = state == null ? QUEUE_STATES : Set.of(state);
        CursorPage<SettlementRecord> page = wallets.withdrawalQueueInTenant(actor.tenantId(), cursor, limit, states);
        return new WithdrawalListView(page.items().stream().map(V2AdminWithdrawalController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 放款（出款给用户）：只消费已冻结槽位；理由进 operation_audit，资金侧结算审计双轨。 */
    @PostMapping("/{id}/complete")
    public WithdrawalView complete(@PathVariable String id,
                                   @RequestBody @Valid WithdrawalActionRequest body,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId withdrawalId = parseId(id);
        adminMfa.requireSecondFactor(actor, V2Requests.context(request), HighRiskAction.WITHDRAWAL_PAYOUT,
                request.getHeader(MFA_HEADER));
        var record = wallets.requireWithdrawalInTenant(actor.tenantId(), withdrawalId);
        // 真实出款渠道接通时解析收款人 openid（转账 appId 下）。
        // payerAccountId 是钱包**账本账户** id，不是用户身份账户 id：openid 绑定按 owner 查，
        // 直接拿钱包账户 id 去查必然为空（随后被 fail-closed 拒绝，或旧实现静默跳过出款）。
        String payeeIdentifier = null;
        if (wallets.payoutGatewayConfigured()) {
            var wallet = wallets.requireWallet(record.payerAccountId());
            payeeIdentifier = payerQuery.openidOf(actor.tenantId(), wallet.ownerId()).orElse(null);
        }
        var result = wallets.completeWithdrawal(withdrawalId, actor.actorId(), payeeIdentifier);
        adminAudit.record(actor, SensitiveAction.WITHDRAWAL_RELEASE, "settlement_record", withdrawalId,
                body.reason(), null, null,
                "amount=" + result.amount() + " state=" + result.state(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(result, wallets.requireWithdrawalInTenant(actor.tenantId(), withdrawalId));
    }

    /** 驳回（解冻回可用余额）：只有 PENDING 可驳回，状态闸在领域内；理由必填。 */
    @PostMapping("/{id}/reject")
    public WithdrawalView reject(@PathVariable String id,
                                 @RequestBody @Valid WithdrawalActionRequest body,
                                 HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId withdrawalId = parseId(id);
        adminMfa.requireSecondFactor(actor, V2Requests.context(request), HighRiskAction.WITHDRAWAL_REJECT,
                request.getHeader(MFA_HEADER));
        wallets.requireWithdrawalInTenant(actor.tenantId(), withdrawalId);
        var result = wallets.rejectWithdrawal(withdrawalId, body.reason(), actor.actorId());
        adminAudit.record(actor, SensitiveAction.WITHDRAWAL_REJECT, "settlement_record", withdrawalId,
                body.reason(), null, null,
                "amount=" + result.amount() + " state=" + result.state(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new WithdrawalView(result.withdrawalId().value(), result.walletAccountId().value(),
                result.amount().minor(), result.amount().currency(),
                AdminStateVocabulary.requireEmitted("AdminWithdrawalView.state", result.state().name()),
                body.reason(), null, null);
    }

    /** P0-04：渠道/人工确认到账——只落账不改渠道，PAYOUT_ACCEPTED/STUCK → SETTLED。 */
    @PostMapping("/{id}/payout-succeeded")
    public WithdrawalView payoutSucceeded(@PathVariable String id,
                                          @RequestBody @Valid WithdrawalActionRequest body,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId withdrawalId = parseId(id);
        adminMfa.requireSecondFactor(actor, V2Requests.context(request), HighRiskAction.WITHDRAWAL_PAYOUT,
                request.getHeader(MFA_HEADER));
        wallets.requireWithdrawalInTenant(actor.tenantId(), withdrawalId);
        var result = wallets.confirmPayoutSucceeded(withdrawalId, actor.actorId());
        adminAudit.record(actor, SensitiveAction.WITHDRAWAL_RELEASE, "settlement_record", withdrawalId,
                body.reason(), null, null,
                "amount=" + result.amount() + " state=" + result.state() + " channelConfirmed=SUCCEEDED",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(result, wallets.requireWithdrawalInTenant(actor.tenantId(), withdrawalId));
    }

    /** P0-04：渠道/人工确认失败——唯一解冻出口，PAYOUT_ACCEPTED/STUCK → FAILED。 */
    @PostMapping("/{id}/payout-failed")
    public WithdrawalView payoutFailed(@PathVariable String id,
                                       @RequestBody @Valid WithdrawalActionRequest body,
                                       HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId withdrawalId = parseId(id);
        adminMfa.requireSecondFactor(actor, V2Requests.context(request), HighRiskAction.WITHDRAWAL_PAYOUT,
                request.getHeader(MFA_HEADER));
        wallets.requireWithdrawalInTenant(actor.tenantId(), withdrawalId);
        var result = wallets.confirmPayoutFailed(withdrawalId, body.reason(), actor.actorId());
        adminAudit.record(actor, SensitiveAction.WITHDRAWAL_REJECT, "settlement_record", withdrawalId,
                body.reason(), null, null,
                "amount=" + result.amount() + " state=" + result.state() + " channelConfirmed=FAILED",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        var record = wallets.requireWithdrawalInTenant(actor.tenantId(), withdrawalId);
        return new WithdrawalView(result.withdrawalId().value(), result.walletAccountId().value(),
                result.amount().minor(), result.amount().currency(),
                AdminStateVocabulary.requireEmitted("AdminWithdrawalView.state", result.state().name()),
                body.reason(), record.channelRef(), record.channelAcceptedAt());
    }

    public record WithdrawalListView(List<WithdrawalRecord> items, String nextCursor, boolean hasMore) {
    }

    public record WithdrawalRecord(String withdrawalId, String walletAccountId, Long amountMinor, String currency,
                                   String state, Instant requestedAt, Instant settledAt, String failureReason,
                                   String channelRef, Instant channelAcceptedAt, long version) {
    }

    public record WithdrawalView(String withdrawalId, String walletAccountId, Long amountMinor, String currency,
                                 String state, String rejectReason, String channelRef, Instant channelAcceptedAt) {
    }

    public record WithdrawalActionRequest(@NotBlank @Size(min = 2, max = 512) String reason) {
    }

    /** 动作回执：状态词表走同一枚 vocabulary 键；渠道受理事实随回执透出（P0-04）。 */
    private static WithdrawalView viewOf(WalletApplicationService.WithdrawalResult result,
                                         SettlementRecord record) {
        return new WithdrawalView(result.withdrawalId().value(), result.walletAccountId().value(),
                result.amount().minor(), result.amount().currency(),
                AdminStateVocabulary.requireEmitted("AdminWithdrawalView.state", result.state().name()),
                null, record.channelRef(), record.channelAcceptedAt());
    }

    /** 包内共享：骑手收益看板内嵌的提现行与队列行同形（同一映射函数，不复制第二份口径）。 */
    static WithdrawalRecord toView(SettlementRecord record) {
        return new WithdrawalRecord(record.settlementId().value(),
                record.payerAccountId() == null ? null : record.payerAccountId().value(),
                AdminStateVocabulary.requirePresent("AdminWithdrawalRecord.amountMinor", record.amount().minor(),
                        record.settlementId()),
                AdminStateVocabulary.requirePresent("AdminWithdrawalRecord.currency", record.amount().currency(),
                        record.settlementId()),
                AdminStateVocabulary.requireEmitted("AdminWithdrawalRecord.state", record.state().name(),
                        record.settlementId()),
                record.requestedAt(), record.settledAt(), record.failureReason(),
                record.channelRef(), record.channelAcceptedAt(), record.version());
    }

    private static PublicId parseId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("提现单不存在");
        }
    }
}
