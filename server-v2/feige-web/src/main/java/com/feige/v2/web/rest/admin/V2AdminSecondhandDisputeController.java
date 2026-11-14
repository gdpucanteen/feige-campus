package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.DisputeQueueReadPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手开放仲裁队列（P2-7）。
 *
 * <p>队列：拉出有仲裁行的订单，应用层筛出 state=FILED 的未决案件（含订单号、双方、主张、
 * 举证截止时间）。裁决：委托给 {@link TradeApplicationService#ruleArbitration}，领域层负责
 * 状态机、审计、Outbox 与幂等；本类只做命令组装与权限收口（角色校验在应用层）。
 *
 * <p>裁决口径映射：
 * <ul>
 *   <li>judgement=BUYER → REFUND_FULL（支持买家，全额退款）</li>
 *   <li>judgement=SELLER → RELEASE_ESCROW（支持卖家，放款）</li>
 *   <li>judgement=MEDIATED → MEDIATED（双方已和解，平台不强制退款、不动资金、不扣信用分）</li>
 *   <li>judgement=PLATFORM → DISMISS_CLAIM（驳回买家诉求）</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/admin/secondhand/disputes")
public class V2AdminSecondhandDisputeController {

    private final DisputeQueueReadPort disputes;
    private final TradeApplicationService trade;

    public V2AdminSecondhandDisputeController(DisputeQueueReadPort disputes,
                                              TradeApplicationService trade) {
        this.disputes = Objects.requireNonNull(disputes, "disputes");
        this.trade = Objects.requireNonNull(trade, "trade");
    }

    /** 纠纷队列：未裁决（FILED）的仲裁案件分页。 */
    @GetMapping
    public DisputeQueueView queue(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireAdmin(actor);
        String trimmed = cursor == null || cursor.isBlank() ? null : cursor;
        if (trimmed != null && !PublicId.isValid(trimmed)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        CursorPage<SecondhandOrder> page =
                disputes.pageWithArbitrations(actor.tenantId(), trimmed, Math.max(1, Math.min(limit, 100)));
        // V179：一页一次批量取到账期截止，期外案件不能出退款裁决——让运营裁决前就看得到，而不是点了报错
        java.util.Map<PublicId, java.time.Instant> holdUntil = trade.payoutHoldUntilOf(actor.tenantId(),
                page.items().stream().map(SecondhandOrder::orderId).toList());
        List<DisputeItemView> items = page.items().stream()
                .flatMap(order -> order.arbitrations().stream()
                        .filter(caseItem -> caseItem.state() == ArbitrationCase.State.FILED)
                        .map(caseItem -> toItem(order, caseItem, holdUntil.get(order.orderId()))))
                .toList();
        return new DisputeQueueView(items, page.nextCursor(), page.hasMore());    }

    /** 裁决：判买家/卖家/平台，reason 必填。 */
    @PostMapping("/{orderId}/ruling")
    public RulingView rule(@PathVariable String orderId,
                           @Valid @RequestBody RulingRequest body,
                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireAdmin(actor);
        PublicId orderPk = requireId(orderId, "订单");
        SecondhandOrder order = disputes.findOrder(orderPk)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("订单不存在: " + orderId));
        ArbitrationCase openCase = order.arbitrations().stream()
                .filter(caseItem -> caseItem.state() == ArbitrationCase.State.FILED)
                .findFirst()
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该订单没有待裁决的仲裁案件"));

        ArbitrationCase.Ruling ruling = switch (body.judgement()) {
            case BUYER -> ArbitrationCase.Ruling.REFUND_FULL;
            case SELLER -> ArbitrationCase.Ruling.RELEASE_ESCROW;
            case MEDIATED -> ArbitrationCase.Ruling.MEDIATED;
            case PLATFORM -> ArbitrationCase.Ruling.DISMISS_CLAIM;
        };
        Money refund = ruling.requiresRefund() ? order.paidAmount() : null;

        TradeApplicationService.RuleArbitration command = new TradeApplicationService.RuleArbitration(
                actor.tenantId(), orderPk, openCase.caseId(), ruling, refund,
                body.approvalRef() == null || body.approvalRef().isBlank()
                        ? "admin-" + actor.actorId().value()
                        : body.approvalRef(),
                body.reason(),
                TraceIdFilter.of(request));
        SecondhandOrder ruled = trade.ruleArbitration(command, actor);
        ArbitrationCase after = ruled.arbitrations().stream()
                .filter(caseItem -> caseItem.caseId().equals(openCase.caseId()))
                .findFirst()
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("裁决后案件未找到"));
        // 出参值域闸：state 必发枚举格（域外值当场 500）；ruling 是可选格，null 如实省略。
        return new RulingView(ruled.orderId().value(), after.caseId().value(),
                AdminStateVocabulary.requireEmitted("DisputeRuling.state", after.state().name(),
                        after.caseId()),
                AdminStateVocabulary.emitOrOmit("DisputeRuling.ruling",
                        after.ruling() == null ? null : after.ruling().name()),
                after.ruledAt());
    }

    // ------------------------------------------------------------------ 契约形状

    public record DisputeItemView(String orderId, String orderNo, String listingId,
                                  String buyerId, String sellerId, String caseId,
                                  String claim, String applicantId, String respondentId,
                                  String state, java.time.Instant filedAt,
                                  java.time.Instant evidenceDeadline,
                                  /**
                                   * 货款到账期截止时刻（V179）：{@code null} = 没有到账期（未放款/已解冻/未启用），
                                   * 也就是"平台已退出资金强制"，只能调解结案。非空且已过 = 同上；非空未到 = 期内可判退款。
                                   */
                                  java.time.Instant payoutHoldUntil,
                                  /** 担保是否已放款：false = 钱还在担保户，退款随时可以判；true + 无到账期 = 期外只能调解。 */
                                  boolean escrowReleased,
                                  /** 买家实付（分）：judgement=BUYER 就是按这个金额全额退。 */
                                  long paidAmountMinor,
                                  /**
                                   * 本单当前最多可退（分，V184）：已取货时 = 可退金额 − 冻结运费。
                                   * 判买家全额退款超过它会被服务端 400 拒绝，运营应在点之前就看到。
                                   */
                                  long refundableCeilingMinor,
                                  /** 上述两个金额的币种（与订单实付同源，Money 值对象伴生）。 */
                                  String currency) {
    }

    public record DisputeQueueView(List<DisputeItemView> items, String nextCursor, boolean hasMore) {
    }

    public record RulingRequest(@NotNull Judgement judgement,
                                @NotBlank @Size(max = 500) String reason,
                                String approvalRef) {
    }

    /**
     * 裁决档位。MEDIATED 与 PLATFORM 的区别是大白话里的"谈成了"和"买家输了"：
     * 前者要运营把双方约定与履行情况写进 reason（必填），后者只表示诉求不成立。
     */
    public enum Judgement { BUYER, SELLER, PLATFORM, MEDIATED }

    public record RulingView(String orderId, String caseId, String state, String ruling,
                            java.time.Instant ruledAt) {
    }

    // ------------------------------------------------------------------ 内部

    private DisputeItemView toItem(SecondhandOrder order, ArbitrationCase caseItem,
                                   java.time.Instant payoutHoldUntil) {
        return new DisputeItemView(
                order.orderId().value(),
                order.orderNo(),
                order.listingId().value(),
                order.buyerId().value(),
                order.sellerId().value(),
                caseItem.caseId().value(),
                caseItem.claim(),
                caseItem.applicantId().value(),
                caseItem.respondentId().value(),
                AdminStateVocabulary.requireEmitted("DisputeQueueList.state", caseItem.state().name(),
                        caseItem.caseId()),
                caseItem.filedAt(),
                caseItem.evidenceDeadline(),
                payoutHoldUntil,
                order.escrowState() == com.feige.v2.commerce.domain.trade.TradeEscrowState.RELEASED,
                order.paidAmount().minor(),
                trade.refundCeilingOf(order).minor(),
                order.paidAmount().currency());
    }

    private static void requireAdmin(ActiveTenant actor) {
        if (actor.role() == null || !actor.role().administrative()) {
            throw ErrorCode.ACCESS_DENIED.of("仲裁管理需要管理员角色");
        }
    }

    private static PublicId requireId(String raw, String what) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of(what + "不是合法的资源 ID");
        }
        return PublicId.parse(raw);
    }
}
