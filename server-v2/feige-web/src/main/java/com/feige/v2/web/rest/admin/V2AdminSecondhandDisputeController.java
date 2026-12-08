package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.port.DisputeQueueReadPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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
 * 二手仲裁工作台（P2-7 队列；2026-11-27 起裁决与订单页共用同一条闸门）。
 *
 * <p>队列：拉出有仲裁行的订单，应用层筛出 state=FILED 的未决案件（含订单号、双方、主张、
 * 举证截止时间与资金态）。
 *
 * <p><b>裁决</b>：完整六种结论（{@link ArbitrationCase.Ruling}）都可出，退款类可以给金额
 * （部分退款）。执行不在这里自己拼命令，而是转成一次 {@code RULE_ARBITRATION} 订单动作交给
 * {@link AdminOrderActions}——"动不动钱、要不要审批单与二次因子、拒绝留不留痕"与订单页
 * 永远是同一个答案。此前这个端点直接调应用服务：既不过二次因子也不校验审批单，
 * 还不写操作审计，管钱的退款裁决可以从这里绕过订单页的双闸。
 *
 * <p>兼容字段 {@code judgement}（四档口径）仍然接受，映射到裁决结论：
 * <ul>
 *   <li>BUYER → REFUND_FULL（支持买家，按当前可退上限全额退）</li>
 *   <li>SELLER → RELEASE_ESCROW（支持卖家，放款）</li>
 *   <li>MEDIATED → MEDIATED（双方已和解，平台不强制退款、不动资金、不扣信用分）</li>
 *   <li>PLATFORM → DISMISS_CLAIM（驳回买家诉求）</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/admin/secondhand/disputes")
public class V2AdminSecondhandDisputeController {

    private final DisputeQueueReadPort disputes;
    private final TradeApplicationService trade;
    private final AdminOrderActions actions;
    private final AdminAuditService adminAudit;
    private com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering;
    private com.feige.v2.web.rest.commerce.OrderListingSnapshotRendering listingSnapshotRendering;

    @org.springframework.beans.factory.annotation.Autowired
    void setAgreementRendering(com.feige.v2.web.rest.AgreementArchiveRendering agreementRendering) {
        this.agreementRendering = agreementRendering;
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setListingSnapshotRendering(com.feige.v2.web.rest.commerce.OrderListingSnapshotRendering rendering) {
        this.listingSnapshotRendering = rendering;
    }

    public V2AdminSecondhandDisputeController(DisputeQueueReadPort disputes,
                                              TradeApplicationService trade,
                                              ErrandApplicationService errands,
                                              AdminAuditService adminAudit,
                                              AuditTrailPort auditTrail,
                                              ApprovalApplicationService approvals,
                                              AdminMfaService adminMfa,
                                              TimeProvider time,
                                              UnitOfWork unitOfWork, ErrandFundsGuard funds) {
        this.disputes = Objects.requireNonNull(disputes, "disputes");
        this.trade = Objects.requireNonNull(trade, "trade");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.actions = new AdminOrderActions(trade, errands, adminAudit, auditTrail, approvals, adminMfa, time,
                unitOfWork, funds);
    }

    /**
     * 仲裁队列：按案件状态分页（游标）。
     *
     * <p>{@code state} 缺省只出未决案件（待裁决）。2026-11-27 起另有两档：{@code RULED}=已裁决待执行、
     * {@code EXECUTED}=已执行。此前队列只认 FILED，案件一裁决就从列表里消失——而裁决本身不动钱，
     * 必须再执行一次资金才会移动，于是"已裁决、还没执行"的案件在整个后台没有任何入口，
     * 运营判完就找不到了，退款也就一直挂着。
     */
    @GetMapping
    public DisputeQueueView queue(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) ArbitrationCase.State state,
                                  HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireAdmin(actor);
        String trimmed = cursor == null || cursor.isBlank() ? null : cursor;
        if (trimmed != null && !PublicId.isValid(trimmed)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        ArbitrationCase.State wanted = state == null ? ArbitrationCase.State.FILED : state;
        CursorPage<SecondhandOrder> page =
                disputes.pageWithArbitrations(actor.tenantId(), trimmed, Math.max(1, Math.min(limit, 100)));
        // V179：一页一次批量取到账期截止，期外案件不能出退款裁决——让运营裁决前就看得到，而不是点了报错
        java.util.Map<PublicId, java.time.Instant> holdUntil = trade.payoutHoldUntilOf(actor.tenantId(),
                page.items().stream().map(SecondhandOrder::orderId).toList());
        List<DisputeItemView> items = page.items().stream()
                .flatMap(order -> order.arbitrations().stream()
                        .filter(caseItem -> caseItem.state() == wanted)
                        .map(caseItem -> toItem(order, caseItem, holdUntil.get(order.orderId()))))
                .toList();
        return new DisputeQueueView(items, page.nextCursor(), page.hasMore());
    }

    @GetMapping("/{orderId}/cases/{caseId}/terms")
    public OrderEvidenceView orderTerms(
            @PathVariable String orderId, @PathVariable String caseId, @RequestParam String reason,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        ActiveTenant actor = V2AdminRequests.administrator(request);
        String auditReason = reason.strip();
        if (auditReason.length() < 2 || auditReason.length() > 512) {
            throw ErrorCode.VALIDATION_FAILED.of("成交取证理由须为 2 至 512 字");
        }
        PublicId orderPk = requireId(orderId, "订单");
        PublicId casePk = requireId(caseId, "案件");
        var evidence = trade.arbitrationOrderEvidence(actor, orderPk, casePk);
        adminAudit.record(actor, AdminAuditService.SensitiveAction.SECONDHAND_ORDER_TERMS_VIEW,
                "secondhand_order", orderPk, auditReason, null, null,
                "caseId=" + casePk.value() + " terms=" + evidence.terms().size()
                        + " listingSnapshot=" + evidence.listingSnapshot().isPresent(),
                V2AdminRequests.clientIp(request), com.feige.v2.web.error.TraceIdFilter.of(request));
        var terms = evidence.terms().stream()
                .map(term -> com.feige.v2.web.rest.commerce.V2SecondhandOrderController.OrderAgreementTerm
                        .of(term, agreementRendering)).toList();
        var listing = evidence.listingSnapshot()
                .map(snapshot -> listingSnapshotRendering.render(actor.tenantId(), snapshot))
                .map(view -> new ListingSnapshotView(view.listingVersion(), view.description(),
                        AdminStateVocabulary.requireEmitted("SecondhandOrderListingSnapshot.conditionLevel",
                                view.conditionLevel().name()),
                        view.category(), view.imageCount(), view.images(), view.disclosure()))
                .orElse(null);
        return new OrderEvidenceView(terms, listing, com.feige.v2.web.rest.commerce.SellerPublicationView.of(
                evidence.sellerPublication(), agreementRendering));
    }

    public record OrderEvidenceView(
            java.util.List<com.feige.v2.web.rest.commerce.V2SecondhandOrderController.OrderAgreementTerm> terms,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            ListingSnapshotView listingSnapshot,
            com.feige.v2.web.rest.commerce.SellerPublicationView sellerPublication) {
        public OrderEvidenceView {
            terms = java.util.List.copyOf(terms);
        }
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record ListingSnapshotView(long listingVersion, String description, String conditionLevel,
                                      String category, int imageCount,
                                      java.util.List<com.feige.v2.web.rest.commerce.OrderListingSnapshotRendering.Image> images,
                                      com.feige.v2.web.rest.commerce.ListingDisclosureView disclosure) {
        public ListingSnapshotView {
            images = java.util.List.copyOf(images);
        }
    }

    /**
     * 裁决：{@code ruling} 给出结论，退款类同时给 {@code refundAmountMinor}；{@code reason} 必填。
     * 退款类裁决还必须带审批单并过二次因子（见 {@link AdminOrderActions}）。
     */
    @PostMapping("/{orderId}/ruling")
    public RulingView rule(@PathVariable String orderId,
                           @Valid @RequestBody RulingRequest body,
                           HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId orderPk = requireId(orderId, "订单");
        // 入参先于任何读取把门：结论缺失、部分退款缺金额、不动钱的结论带金额，都在查订单之前 400，
        // 既不把"这单有没有未决案件"变成畸形请求可探测的事实，也不让 404 盖掉参数错误。
        ArbitrationCase.Ruling ruling = resolveRuling(body);
        requireAmountShape(body, ruling);
        // 带租户谓词读订单：跨校单在这里就 404，不把"该订单有没有未决案件"变成可探测的事实。
        SecondhandOrder order = trade.findForActor(actor, orderPk);
        ArbitrationCase openCase = order.arbitrations().stream()
                .filter(caseItem -> caseItem.state() == ArbitrationCase.State.FILED)
                .findFirst()
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该订单没有待裁决的仲裁案件"));
        Money refund = refundOf(body, ruling, order);

        actions.act(new AdminOrderActions.OrderActionRequest(orderPk,
                AdminOrderActions.OrderActionRequest.BizType.SECONDHAND,
                AdminOrderActions.OrderActionRequest.OrderAction.RULE_ARBITRATION, body.reason(),
                body.approvalId(), refund == null ? null : refund.minor(),
                refund == null ? null : refund.currency(), openCase.caseId(), ruling), actor, request);

        SecondhandOrder afterOrder = trade.findForActor(actor, orderPk);
        ArbitrationCase after = afterOrder.arbitrations().stream()
                .filter(caseItem -> caseItem.caseId().equals(openCase.caseId()))
                .findFirst()
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("裁决后案件未找到"));
        return toRulingView(order.orderId(), after, afterOrder.orderState().name());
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
                                  String currency,
                                  /** 裁决结论；未裁决（FILED）时缺席。 */
                                  String ruling,
                                  /** 裁决金额（分）；非退款结论或未裁决时缺席。币种与上面两枚金额同一个。 */
                                  Long refundAmountMinor,
                                  /** 裁决时刻；未裁决时缺席。 */
                                  java.time.Instant ruledAt) {
    }

    public record DisputeQueueView(List<DisputeItemView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 裁决请求。{@code ruling} 是完整结论（六种）；{@code judgement} 是兼容旧调用的四档口径——
     * 两者都给时以 {@code ruling} 为准，都不给是 400。
     * {@code refundAmountMinor} 只对 REFUND_PARTIAL 必填；REFUND_FULL 的金额由服务端按当前可退上限给出，
     * 不接受客户端自报。
     *
     * <p>{@code approvalRef} 是契约里兼容保留的旧版文本审批引用：留在请求体上只为不让旧调用方
     * 因多带一个字段被拒，服务端<b>不读它、也不赋予任何授权效力</b>——"审批引用"过去只是一个
     * 随手填的字符串，拿它当退款裁决的凭据正是这个端点此前的洞。退款类裁决只认审批中心的
     * {@code approvalId}（会被校验并消费）。
     */
    public record RulingRequest(Judgement judgement,
                                ArbitrationCase.Ruling ruling,
                                Long refundAmountMinor,
                                PublicId approvalId,
                                String currency,
                                @Size(max = 128) String approvalRef,
                                // 下限 2 字与操作审计同一口径（AdminAuditService.REASON_MINIMUM）：
                                // 成功收据必须写一行审计，理由不达标的裁决在这里就拒，不让它走进领域。
                                @Size(min = 2, max = 500) @NotBlank String reason) {
    }

    /**
     * 兼容档位。MEDIATED 与 PLATFORM 的区别是大白话里的"谈成了"和"买家输了"：
     * 前者要运营把双方约定与履行情况写进 reason（必填），后者只表示诉求不成立。
     */
    public enum Judgement { BUYER, SELLER, PLATFORM, MEDIATED }

    public record RulingView(String orderId, String caseId, String state, String ruling,
                             java.time.Instant ruledAt,
                             /**
                              * 裁决后的订单主流程态。裁决只落结论、不动钱，光看 caseId/state 看不出
                              * "这单已经在退款路上了"；回执里带上订单态，管理端不必再拉一次详情。
                              * 同时这也是本回执形状与队列行形状的分界（队列行没有这一格）。
                              */
                             String orderState) {
    }

    // ------------------------------------------------------------------ 内部

    private static ArbitrationCase.Ruling resolveRuling(RulingRequest body) {
        if (body.ruling() != null) {
            return body.ruling();
        }
        if (body.judgement() != null) {
            return switch (body.judgement()) {
                case BUYER -> ArbitrationCase.Ruling.REFUND_FULL;
                case SELLER -> ArbitrationCase.Ruling.RELEASE_ESCROW;
                case MEDIATED -> ArbitrationCase.Ruling.MEDIATED;
                case PLATFORM -> ArbitrationCase.Ruling.DISMISS_CLAIM;
            };
        }
        throw ErrorCode.VALIDATION_FAILED.of("必须给出裁决结论 ruling（或兼容字段 judgement）");
    }

    /**
     * 裁决金额：只有退款类裁决带金额。
     * <ul>
     *   <li>REFUND_FULL：取<b>当前可退上限</b>而不是毛额——已经部分退过的单"全额"是剩余可退，
     *       叫了跑腿且骑手已取货的单是扣掉运费后的上限（取货线闸：运费不参与退款）。
     *       按毛额判会在应用层被 400，运营点了才知道。</li>
     *   <li>REFUND_PARTIAL：金额由管理员独立给出，必须为正；是否超限由应用层按同一上限把门。</li>
     *   <li>其余结论不得携带金额——带了就是"顺手多退一笔"。</li>
     * </ul>
     */
    private Money refundOf(RulingRequest body, ArbitrationCase.Ruling ruling, SecondhandOrder order) {
        if (ruling == ArbitrationCase.Ruling.REFUND_FULL) {
            return trade.refundCeilingOf(order);
        }
        if (ruling == ArbitrationCase.Ruling.REFUND_PARTIAL) {
            String currency = body.currency() == null || body.currency().isBlank()
                    ? order.paidAmount().currency() : body.currency();
            return Money.ofMinor(body.refundAmountMinor(), currency);
        }
        return null;
    }

    /**
     * 金额形状把关，完全不依赖订单：{@code REFUND_PARTIAL} 必须给出正数，其余结论一律不得携带金额
     * （{@code REFUND_FULL} 的金额由服务端按可退上限算，同样不收客户端自报）。
     */
    private static void requireAmountShape(RulingRequest body, ArbitrationCase.Ruling ruling) {
        if (ruling == ArbitrationCase.Ruling.REFUND_PARTIAL) {
            if (body.refundAmountMinor() == null || body.refundAmountMinor() <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("部分退款必须给出大于 0 的 refundAmountMinor");
            }
            return;
        }
        rejectAmount(body, ruling);
    }

    private static void rejectAmount(RulingRequest body, ArbitrationCase.Ruling ruling) {
        if (body.refundAmountMinor() != null) {
            throw ErrorCode.VALIDATION_FAILED.of(ruling + " 的金额不由请求体给出，不得携带 refundAmountMinor");
        }
    }

    private static RulingView toRulingView(PublicId orderId, ArbitrationCase after,
                                           String orderState) {
        return new RulingView(orderId.value(), after.caseId().value(),
                AdminStateVocabulary.requireEmitted("DisputeRuling.state", after.state().name(),
                        after.caseId()),
                AdminStateVocabulary.emitOrOmit("DisputeRuling.ruling",
                        after.ruling() == null ? null : after.ruling().name()),
                after.ruledAt(),
                orderState);
    }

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
                AdminStateVocabulary.requireEmitted("DisputeQueueRow.state", caseItem.state().name(),
                        caseItem.caseId()),
                caseItem.filedAt(),
                caseItem.evidenceDeadline(),
                payoutHoldUntil,
                order.escrowState() == TradeEscrowState.RELEASED,
                order.paidAmount().minor(),
                trade.refundCeilingOf(order).minor(),
                order.paidAmount().currency(),
                AdminStateVocabulary.emitOrOmit("DisputeQueueRow.ruling",
                        caseItem.ruling() == null ? null : caseItem.ruling().name()),
                caseItem.refundAmount() == null ? null : caseItem.refundAmount().minor(),
                caseItem.ruledAt());
    }

    private static void requireAdmin(ActiveTenant actor) {
        if (actor.role() == null || !actor.role().administrative()) {
            throw ErrorCode.ACCESS_DENIED.of("仲裁管理需要管理员角色");
        }
    }

    private static PublicId requireId(String raw, String what) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of(what + " id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
