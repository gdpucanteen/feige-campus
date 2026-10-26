package com.feige.v2.web.rest.admin;

import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端资金流水（契约 {@code GET /api/v2/admin/funds/ledger}）。
 *
 * <p>入款出款一本账：充值（TOP_UP）、支付入账（PAYMENT_CAPTURE）、退款（REFUND）、
 * 提现出款与结算（SETTLEMENT/WITHDRAWAL）、冻结解冻（FREEZE/UNFREEZE）与红冲
 * （REVERSAL）都是同一张追加式分录表上的事实，方向与来源在落账时固化。
 * 本端点按<b>管理员令牌里的租户</b>读当前校区的全部分录——校级管理员天然只见本校区，
 * 平台管理员切到哪个校区就看哪个校区的账；租户不是查询参数，跨校读取结构性不可达。
 *
 * <p>只读端点：资金事实只能由领域写路径产生，这里不提供任何写动作
 * （提现裁决走 {@code V2AdminWithdrawalController}，退款裁决走订单管理）。
 */
@RestController
@RequestMapping("/api/v2/admin/funds")
public class V2AdminFundsController {

    private static final int MAX_PAGE_SIZE =
            com.feige.v2.platform.operation.AdminQueryService.MAX_PAGE_SIZE;

    private final WalletApplicationService wallets;

    public V2AdminFundsController(WalletApplicationService wallets) {
        this.wallets = Objects.requireNonNull(wallets, "wallets");
    }

    @GetMapping("/ledger")
    public FundsLedgerPage ledger(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) LedgerSourceType sourceType,
                                  @RequestParam(required = false) LedgerDirection direction,
                                  HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
        Set<LedgerSourceType> sourceTypes = sourceType == null ? Set.of() : Set.of(sourceType);
        CursorPage<LedgerEntry> page = wallets.tenantLedgerOf(actor.tenantId(), sourceTypes, direction,
                blankToNull(cursor), limit);
        return new FundsLedgerPage(page.items().stream().map(V2AdminFundsController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    /**
     * 契约 {@code AdminFundsLedgerEntry}：分录事实原样下发——金额恒正、方向由
     * {@code direction} 表达；{@code balanceAfter} 是该分录落账后的账户槽位余额。
     * 账户/操作者是内部标识，只给可读的短后缀用于人工核对，不下发全量 UUID。
     */
    private static FundsLedgerEntryView viewOf(LedgerEntry entry) {
        return new FundsLedgerEntryView(
                entry.entryId().value(),
                entry.occurredAt(),
                AdminStateVocabulary.requireEmitted("AdminFundsLedgerEntry.direction", entry.direction().name(),
                        entry.entryId()),
                AdminStateVocabulary.requireEmitted("AdminFundsLedgerEntry.slot", entry.slot().name(),
                        entry.entryId()),
                AdminStateVocabulary.requireEmitted("AdminFundsLedgerEntry.sourceType", entry.sourceType().name(),
                        entry.entryId()),
                entry.businessEventId(),
                entry.amount().minor(),
                entry.amount().currency(),
                entry.balanceAfter().minor(),
                tail(entry.accountId().value()),
                entry.operatorId() == null ? null : tail(entry.operatorId().value()),
                entry.reversalOf() == null ? null : tail(entry.reversalOf().value()));
    }

    private static String tail(String id) {
        return id.length() <= 8 ? id : id.substring(id.length() - 8);
    }

    /** 契约 {@code FundsLedgerPage}。 */
    public record FundsLedgerPage(java.util.List<FundsLedgerEntryView> items, String nextCursor,
                                  boolean hasMore) {
    }

    /** 契约 {@code AdminFundsLedgerEntry}。 */
    public record FundsLedgerEntryView(String entryId,
                                       java.time.Instant occurredAt,
                                       String direction,
                                       String slot,
                                       String sourceType,
                                       String businessEventId,
                                       long amountMinor,
                                       String currency,
                                       long balanceAfterMinor,
                                       String accountTail,
                                       String operatorTail,
                                       String reversalOfTail) {
    }
}
