package com.feige.v2.web.rest.campus;

import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivitySignup;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import com.feige.v2.web.rest.money.ChannelPaymentSupport;
import com.feige.v2.web.rest.money.V2PaymentController;
import org.springframework.stereotype.Component;

/**
 * 活动票款的支付编排（V132）：把「报名锁座」与资金域的支付/退款能力接在一起。
 *
 * <p>放在 web 层而不是 platform 模块：platform 不依赖 money，票款只是交付面需要的能力。
 * 事务边界由调用方（{@link V2CampusController}）的外层 {@link UnitOfWork} 提供——
 * 支付意图创建、锁座回链与报名行必须同提交；取消时撤销报名与登记退款也必须同提交。
 *
 * <p>票价资金落在租户的 {@code PLATFORM_REVENUE} 收入户（V97 建校即开户）：活动票款是
 * 学校的已确认收入，不是平台代持的担保资金。退款从同一个收入户划出。
 */
@Component
public class ActivityTicketPaymentSupport {

    private final ActivitySignupApplicationService signups;
    private final PaymentApplicationService payments;
    private final RefundApplicationService refunds;
    private final WalletApplicationService wallets;
    private final LedgerApplicationService ledger;
    private final ChannelPaymentSupport channelSupport;
    private final UnitOfWork unitOfWork;

    public ActivityTicketPaymentSupport(ActivitySignupApplicationService signups,
                                        PaymentApplicationService payments,
                                        RefundApplicationService refunds,
                                        WalletApplicationService wallets,
                                        LedgerApplicationService ledger,
                                        ChannelPaymentSupport channelSupport,
                                        UnitOfWork unitOfWork) {
        this.signups = Objects.requireNonNull(signups, "signups");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.channelSupport = Objects.requireNonNull(channelSupport, "channelSupport");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /**
     * 确保这张报名有一笔可调起的支付意图：
     * <ul>
     *   <li>已绑定支付单 → 直接返回该单（含 AUTHORIZED 之后的收银台参数）；</li>
     *   <li>未绑定 → 在调用方事务内创建支付意图、回写锁座截止（= 支付单过期时刻），返回视图。</li>
     * </ul>
     * 免费活动返回 {@code null}（调用方据此不渲染支付字段）。
     */
    public V2PaymentController.PaymentView ensureIntent(ActiveTenant actor, Activity activity,
                                                        ActivitySignup signup, String traceId) {
        if (!activity.fee().isPositive()) {
            return null;
        }
        if (signup.paymentOrderId() != null) {
            return V2PaymentController.viewOf(
                    payments.findForTenant(actor.tenantId(), signup.paymentOrderId()));
        }
        return unitOfWork.inTransaction(() -> {
            Money amount = activity.fee();
            PaymentChannel channel = channelSupport.channelOf(actor.tenantId(), PaymentChannel.WECHAT);
            String merchantId = payments.merchantIdOf(actor.tenantId(), channel);
            String payerOpenid = channelSupport.payerOpenidOf(actor.tenantId(), actor.actorId());
            LedgerAccount wallet = wallets.findWalletAccount(actor.tenantId(), actor.actorId(), amount.currency())
                    .orElseGet(() -> wallets.openWalletAccount(actor.tenantId(), actor.actorId(),
                            amount.currency()));
            LedgerAccount revenue = ledger.findPlatformAccount(actor.tenantId(), LedgerAccountType.PLATFORM_REVENUE,
                            AccountNature.REVENUE, amount.currency())
                    .orElseGet(() -> ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(),
                            actor.tenantId(), LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE,
                            amount.currency())));
            // 幂等键带上报名版本：同一把锁座只建一单；锁座失效重开后会拿到新键。
            IdempotencyKey key = new IdempotencyKey("activity-ticket-" + signup.id().value()
                    + "-" + signup.version());
            PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                    new PaymentApplicationService.CreatePaymentCommand(actor.tenantId(), actor.actorId(),
                            wallet.accountId(), revenue.accountId(), merchantId, channel, amount,
                            PaymentBizType.ACTIVITY.name(), signup.id(), key, traceId, payerOpenid));
            var order = payments.findForTenant(actor.tenantId(), created.paymentOrderId());
            signups.attachPayment(actor, signup.id(), created.paymentOrderId(), order.expiresAt());
            return V2PaymentController.viewOf(order);
        });
    }

    /**
     * 取消已支付报名时登记原路退款。固定幂等键 {@code activity-refund-<paymentId>}：
     * 请求重试、事件重投都只产生一张退款单。
     *
     * <p>退款额取支付单实付额（回调强校验 paidAmount == order.amount()，订单额即实付额），
     * 不信任指令声称的金额——活动票价支付后可被调整，"当前票价"既可能少退用户，
     * 也可能触发 REFUND_EXCEEDS_PAID 把整个取消事务卡死。部分退款不存在：票款要么全额退、要么不退。
     */
    public V2PaymentController.RefundView refund(ActiveTenant actor,
                                                 ActivitySignupApplicationService.RefundInstruction instruction,
                                                 String traceId) {
        return unitOfWork.inTransaction(() -> {
            com.feige.v2.money.domain.payment.PaymentOrder order =
                    payments.findForTenant(actor.tenantId(), instruction.paymentOrderId());
            RefundApplicationService.RefundResult result = refunds.initiateRefund(
                    new RefundApplicationService.InitiateRefundCommand(actor.tenantId(),
                            instruction.paymentOrderId(), instruction.requestedBy(), null, order.amount(),
                            "活动报名取消，原路退款",
                            new IdempotencyKey("activity-refund-" + instruction.paymentOrderId().value()),
                            traceId));
            return V2PaymentController.refundViewOf(
                    refunds.findForTenant(actor.tenantId(), result.refundId()));
        });
    }
}
