package com.feige.v2.money.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.PaymentBizType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.config.TradeFundsPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.CallbackInbox;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.CallbackInboxRepository;
import com.feige.v2.money.port.CompensationCaseRepository;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.PaymentOrderRepository;

/**
 * 支付用例编排：创建支付意图、由 durable worker 触发渠道调用、承接渠道回调事实。
 *
 * <p>三条硬规则：
 * <ol>
 *   <li><b>HTTP 不在事务提交回调里发生。</b>创建订单只写入订单 + 排队
 *       {@link DurableJobPort.Kind#CHANNEL_CREATE_PAYMENT}；渠道调用由 worker 重放，
 *       进程崩溃后同一订单最多再产生一次渠道下单。</li>
 *   <li><b>回调先入 Inbox。</b>"渠道说过什么"落库之后才做验签/商户号/金额/状态判定，
 *       已判定的收件直接返回首次结果。</li>
 *   <li><b>资金事实幂等。</b>capture 分录的幂等键由订单号派生（{@code payment:<id>:capture}），
 *       与订单状态 CAS 组合，使"重复回调 / 并发回调"只落一次账、只发一次事件。</li>
 * </ol>
 */
public class PaymentApplicationService {

    private static final String RESOURCE_PAYMENT_ORDER = "payment_order";
    private static final String RESOURCE_PAYMENT_CALLBACK = "payment_callback";

    private final PaymentOrderRepository orders;
    private final CallbackInboxRepository inbox;
    private final CompensationCaseRepository cases;
    private final IdempotentCommandRepository idempotency;
    private final LedgerApplicationService ledger;
    private final PaymentGatewayPort gateway;
    private final DomainEventPublisher events;
    private final DurableJobPort jobs;
    private final AuditTrailPort audit;
    private final MoneyPolicy policy;
    private final MerchantRouting merchantRouting;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final MoneyIdGenerator ids;

    /**
     * 交易资金模式（{@link TradeFundsPolicy}）：{@code MATCH_ONLY} 下平台不代收交易款。
     *
     * <p>缺省保留 {@code PLATFORM_COLLECT} 是为了让"直接 new 出来"的单测维持既有语义；
     * Spring 装配时由 {@code V2MoneyConfiguration} 按配置注入，配置缺省即撮合模式。
     */
    private volatile String tradeFundsMode = TradeFundsPolicy.MODE_PLATFORM_COLLECT;

    private ActionDecisionPort actionDecisions;

    public void setActionDecisions(ActionDecisionPort actions) {
        this.actionDecisions = Objects.requireNonNull(actions);
    }

    /** 由装配层设置；不在业务调用链里改。 */
    public void setTradeFundsMode(String mode) {
        this.tradeFundsMode = TradeFundsPolicy.normalize(mode);
    }

    public PaymentApplicationService(PaymentOrderRepository orders, CallbackInboxRepository inbox,
                                     CompensationCaseRepository cases, IdempotentCommandRepository idempotency,
                                     LedgerApplicationService ledger, PaymentGatewayPort gateway,
                                     DomainEventPublisher events, DurableJobPort jobs, AuditTrailPort audit,
                                     MoneyPolicy policy, MerchantRouting merchantRouting, UnitOfWork unitOfWork,
                                     TimeProvider time, MoneyIdGenerator ids) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.cases = Objects.requireNonNull(cases, "cases");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.events = Objects.requireNonNull(events, "events");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.merchantRouting = Objects.requireNonNull(merchantRouting, "merchantRouting");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    /**
     * 下单前的收单主体解析：交付层只需要"这个租户在这个渠道上用哪个商户号"，
     * 配置来源、两个方向的一致性都由 {@link MerchantRouting} 承担。
     *
     * <p>解析不出来时抛 {@code CAPABILITY_NOT_CONFIGURED}（503）而不是返回 null 或默认商户号：
     * 商户号会写进订单并被回调侧当作拒收判据，猜一个等于把资金事故推迟到对账日。
     */
    public String merchantIdOf(long tenantId, PaymentChannel channel) {
        return merchantRouting.merchantIdOf(tenantId, channel);
    }

    public Optional<String> configuredMerchantId(long tenantId, PaymentChannel channel) {
        return merchantRouting.configuredMerchantId(tenantId, channel);
    }

    /** 创建支付订单命令：{@code payeeAccountId} 决定这笔钱最终落在钱包还是担保户。 */
    public record CreatePaymentCommand(
            long tenantId,
            PublicId userId,
            PublicId walletAccountId,
            PublicId payeeAccountId,
            String merchantId,
            PaymentChannel channel,
            Money amount,
            String bizType,
            PublicId bizId,
            IdempotencyKey idempotencyKey,
            String traceId,
            String payerChannelId,
            ActiveTenant actor) {

        public CreatePaymentCommand(long tenantId, PublicId userId, PublicId walletAccountId,
                                    PublicId payeeAccountId, String merchantId, PaymentChannel channel,
                                    Money amount, String bizType, PublicId bizId,
                                    IdempotencyKey idempotencyKey, String traceId, String payerChannelId) {
            this(tenantId, userId, walletAccountId, payeeAccountId, merchantId, channel, amount, bizType, bizId,
                    idempotencyKey, traceId, payerChannelId, null);
        }

        /**
         * 无渠道付款人形态（{@code payerChannelId=null}）：余额/线下语义与既有测试世界使用；
         * 生产渠道入口（充值/二手/跑腿/会员）一律走十二参构造显式传入 openid，
         * 缺值由渠道网关在下单时以 CAPABILITY_NOT_CONFIGURED 拒绝。
         */
        public CreatePaymentCommand(long tenantId, PublicId userId, PublicId walletAccountId,
                                    PublicId payeeAccountId, String merchantId, PaymentChannel channel,
                                    Money amount, String bizType, PublicId bizId,
                                    IdempotencyKey idempotencyKey, String traceId) {
            this(tenantId, userId, walletAccountId, payeeAccountId, merchantId, channel, amount, bizType, bizId,
                    idempotencyKey, traceId, null);
        }

        public CreatePaymentCommand {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(walletAccountId, "walletAccountId");
            Objects.requireNonNull(payeeAccountId, "payeeAccountId");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(idempotencyKey, "idempotencyKey");
            // 业务归属（契约 PaymentOrder.bizType/bizId）：充值等尚无独立业务实体的场景允许为空，
            // 有值时必须是已登记的枚举名，绝不能下发未定义的业务字串。
            if (bizType != null) {
                try {
                    com.feige.v2.contracts.money.PaymentBizType.valueOf(bizType);
                } catch (IllegalArgumentException ex) {
                    throw ErrorCode.VALIDATION_FAILED.of("未登记的业务类型: " + bizType);
                }
            }
        }

        String requestDigest() {
            return paymentRequestDigest(tenantId, walletAccountId, payeeAccountId, merchantId,
                    channel, amount, bizType, bizId, payerChannelId);
        }

        private static String paymentRequestDigest(long tenantId, PublicId walletAccountId,
                PublicId payeeAccountId, String merchantId, PaymentChannel channel, Money amount,
                String bizType, PublicId bizId, String payerChannelId) {
            // bizType/bizId 必须在摘要里：缺了它们，同一把幂等键换一个业务对象会被判成"同一笔请求"，
            // 于是调用方拿到的是另一笔业务的订单号——比报错更糟，因为它看起来像成功。
            // （交易类支付的 bizId 由下单方传入，不像充值的 bizId 恒等于钱包账户那样自然同值。）
            // 摘要口径变更的一次性代价：改动前预留的幂等行（开发库冒烟数据）重放时会报
            // IDEMPOTENT_KEY_REUSED 而不是重放首次结果；V2 无生产流量，不做兼容分支。
            return String.join("|", String.valueOf(tenantId), walletAccountId.value(), payeeAccountId.value(),
                    String.valueOf(merchantId), channel.name(), amount.currency() + ':' + amount.minor(),
                    String.valueOf(bizType), bizId == null ? "" : bizId.value(),
                    payerChannelId == null ? "" : payerChannelId);
        }
    }

    public record CreatePaymentResult(PublicId paymentOrderId, PaymentState state, boolean replayed,
                                      String queuedJobKind) {
    }

    /** 渠道调用结果：worker 据此决定 ACK、退避重试还是转补偿。 */
    public record ChannelInvocationResult(PublicId paymentOrderId, PaymentState state, boolean skipped,
                                          String channelTransactionId, boolean retryable, String failure) {

        public boolean accepted() {
            return state == PaymentState.AUTHORIZED || state == PaymentState.PAID;
        }
    }

    /** 回调/查询处理结论。 */
    public record CallbackResult(PublicId paymentOrderId, Status status, PaymentState state, PublicId receiptId,
                                 PublicId compensationCaseId) {

        public enum Status {
            /** 本次回调首次确认收款，账本已落 capture 分录。 */
            PAID,
            /** 重复回调：返回首次结果，未产生任何新的资金事实。 */
            DUPLICATE,
            /** 渠道确认失败，订单已置 FAILED。 */
            FAILED,
            /** 渠道中间态或结果未知，等待终态回调/主动查询。 */
            IGNORED,
            /** 已超时关单，订单进入 CLOSED。 */
            CLOSED,
            /** 事实有效但本地无法承接（关单后到达），已转补偿工单。 */
            COMPENSATED,
            /** 校验未通过（验签/商户号/金额/订单），未产生任何资金事实。 */
            REJECTED
        }
    }

    /**
     * 单业务对象只允许一张在途支付单的业务：二手/跑腿（资金进担保池）与活动票款（V132）。
     * 钱包充值的多笔并存另有渠道侧语义，不在此列。
     */
    private static boolean hasExclusivePayment(String bizType) {
        return PaymentBizType.SECONDHAND.name().equals(bizType) || PaymentBizType.ERRAND.name().equals(bizType)
                || PaymentBizType.ACTIVITY.name().equals(bizType);
    }

    /**
     * 撮合模式下的收款闸：平台不代收交易款。
     *
     * <p>拦在"创建支付单"这一处，而不是拦在回调或结算处——钱一旦进平台商户号就已经形成
     * "代收"事实，事后拒绝只会让退款与对账更乱。历史在途订单不受影响：它们的支付单已经存在，
     * 退款/结算仍走原路径，否则切模式会把已收的钱卡死。
     */
    private void requireCollectionAllowed(String bizType) {
        if (TradeFundsPolicy.blocksCollection(tradeFundsMode, bizType)) {
            throw ErrorCode.TRADE_FUNDS_MATCH_ONLY.of(
                    "平台仅提供信息撮合，不代收交易款（bizType=" + bizType + "）：请与对方自行结算后确认订单");
        }
    }

    public CreatePaymentResult createPayment(CreatePaymentCommand command) {
        Objects.requireNonNull(command, "command");
        requireCollectionAllowed(command.bizType());
        requireSchoolAdmission(command);
        // 一个工作单元：订单 + 两张任务 + 幂等占有与完成 + 审计要么全在要么全无。
        // 崩溃在中间留下的"有订单没任务"或"幂等键被占住但订单不存在"都没有任何自愈路径
        // （前者永远不会调渠道，后者会让同一把键一直 IDEMPOTENT_REPLAY）。
        return unitOfWork.inTransaction(() -> createPaymentInTx(command));
    }

    private void requireSchoolAdmission(CreatePaymentCommand command) {
        if (actionDecisions == null || command.bizType() == null) return;
        BusinessAction action = switch (PaymentBizType.valueOf(command.bizType())) {
            case SECONDHAND -> BusinessAction.SECONDHAND_ORDER_PAY;
            case ERRAND -> BusinessAction.ERRAND_ORDER_PAY;
            case VIP -> BusinessAction.SECONDHAND_MEMBERSHIP_PURCHASE;
            default -> null;
        };
        if (action == null) return;
        ActiveTenant actor = command.actor();
        if (actor == null || !actor.actorId().equals(command.userId()) || command.bizId() == null) {
            throw ErrorCode.ACCESS_DENIED.of("支付业务缺少有效付款人或业务对象");
        }
        actor.requireSameTenant(command.tenantId());
        actionDecisions.require(actor, command.bizId(), null, action);
    }

    private CreatePaymentResult createPaymentInTx(CreatePaymentCommand command) {
        Instant now = time.now();
        // 先校验账户：宁可拒绝创建，也不要留下一个"永远无法入账"的支付订单。
        LedgerAccount wallet = ledger.account(command.walletAccountId());
        LedgerAccount payee = ledger.account(command.payeeAccountId());
        wallet.requireTenant(command.tenantId());
        payee.requireTenant(command.tenantId());
        wallet.requireCurrency(command.amount().currency());
        payee.requireCurrency(command.amount().currency());

        String scopedKey = command.idempotencyKey().scopedTo(command.userId(), "create-payment");
        // 已完成重放的快路径（W2-E2E-P0-3）：find 是无锁快照读，命中已完成即直接重放，
        // 不去排占有行的行锁。真库同键风暴里，重试者若重新排队，会在锁链尾部反复超时
        // （1205/1213）直到守卫预算耗尽——快路径让每次重试都廉价退出，锁链单调排空。
        // 未命中/未完成照常走 reserve：唯一键竞争仍是"恰好一张订单"的最终裁决。
        Optional<IdempotentCommandRepository.CommandRecord> decided = idempotency.find(scopedKey);
        if (decided.isPresent() && decided.get().completed()) {
            decided.get().requireSameRequest(command.requestDigest());
            PaymentOrder prior = orders.requireById(PublicId.parse(decided.get().resultRef()));
            return new CreatePaymentResult(prior.orderId(), prior.state(), true, null);
        }
        IdempotentCommandRepository.CommandRecord reserved =
                idempotency.reserve(scopedKey, command.userId(), command.requestDigest(), now);
        if (!reserved.createdThisCall()) {
            reserved.requireSameRequest(command.requestDigest());
            if (reserved.completed()) {
                PaymentOrder existing = orders.requireById(PublicId.parse(reserved.resultRef()));
                return new CreatePaymentResult(existing.orderId(), existing.state(), true, null);
            }
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的支付订单正在创建中，请稍后重试");
        }

        // 同一业务订单的重复支付受理闸（fullaudit-20261006 D-FA-012）：SECONDHAND/ERRAND 的
        // 资金进平台担保池，此前两张支付单可以并存——双双被支付后第二笔 capture 静默滞留担保池
        // （消费侧丢弃、对账按单笔自洽），放款/退款也只按第一笔走。V132 起活动票款（ACTIVITY）
        // 同理：一张锁座报名被两笔支付喂饱时，第二笔只能靠退款兜底。存在未终结支付单即拒绝新受理；
        // 旧单终态（CLOSED/FAILED）不拦，废弃 CREATED 由过期关单任务收掉。
        // 钱包充值不在此闸内（多笔并存是渠道侧语义，错收由渠道退款处理）。
        if (hasExclusivePayment(command.bizType()) && command.bizId() != null) {
            List<PaymentOrder> live = orders.findLiveByBiz(command.tenantId(), command.bizType(), command.bizId());
            if (!live.isEmpty()) {
                // 与退款短缺路径同一纪律：拒绝受理必须放弃幂等占有，否则这把键永远
                // IDEMPOTENT_REPLAY，旧单终态后客户端拿原键重试也救不回来。
                idempotency.abandon(scopedKey);
                throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of("业务订单 " + command.bizId()
                        + " 已有进行中的支付单 " + live.get(0).orderId() + "（" + live.get(0).state()
                        + "），待其到达终态后再发起（防担保资金重复 capture）");
            }
        }

        PaymentOrder order = PaymentOrder.create(ids.next(), command.tenantId(), command.userId(),
                command.walletAccountId(), command.payeeAccountId(), command.merchantId(), command.channel(),
                command.amount(), policy.paymentOrderTtl(), now, command.traceId(),
                command.bizType(), command.bizId(), command.payerChannelId());
        try {
            orders.insert(order);
        } catch (V2Exception ex) {
            if (ex.errorCode() == ErrorCode.PAYMENT_STATE_TRANSITION_DENIED) {
                // V96 担保 live 唯一键裁决：应用层 findLiveByBiz 在并发下双双放行时由数据库兜底。
                // 释放本请求的幂等占有，否则同一幂等键重试会永远 IDEMPOTENT_REPLAY。
                idempotency.abandon(scopedKey);
            }
            throw ex;
        }
        jobs.schedule(DurableJobPort.DurableJob.immediate(ids.next(), DurableJobPort.Kind.CHANNEL_CREATE_PAYMENT,
                order.tenantId(), order.orderId(), now, command.traceId()));
        // 每张订单出生时就带上关单任务：否则"过期未付"的订单会永远停在 CREATED，
        // 而渠道侧可能已经生成了收银台单据。延迟一个 gatewayQueryDelay 再关，
        // 是给"用户已付款但回调还在路上"留出收敛窗口——关单前 closeExpiredPayment 还会再查一次渠道。
        scheduleCloseJob(order, order.expiresAt().plus(policy.gatewayQueryDelay()));
        idempotency.complete(scopedKey, order.orderId().value(), now);
        auditSystem(order.tenantId(), "PAYMENT_ORDER_CREATED", RESOURCE_PAYMENT_ORDER, order.orderId(), "OK",
                "state=" + order.state() + " amount=" + order.amount(), order.traceId(), now);
        return new CreatePaymentResult(order.orderId(), order.state(), false,
                DurableJobPort.Kind.CHANNEL_CREATE_PAYMENT.name());
    }

    /**
     * durable worker 入口：向渠道下单。
     *
     * <p>渠道"可能已受理"（读超时）时改排查询任务而不是重发扣款请求，避免网络抖动造成重复收款。
     */
    public ChannelInvocationResult invokeChannelCreate(PublicId paymentOrderId) {
        PaymentOrder order = orders.requireById(paymentOrderId);
        Instant now = time.now();
        if (!order.state().payable()) {
            return new ChannelInvocationResult(order.orderId(), order.state(), true, order.channelTransactionId(),
                    false, "订单已终结，跳过渠道调用");
        }
        if (order.isExpired(now)) {
            return new ChannelInvocationResult(order.orderId(), order.state(), true, order.channelTransactionId(),
                    true, "订单已过期，交由关单任务处理");
        }
        try {
            PaymentGatewayPort.CheckoutTicket ticket = gateway.createPayment(order);
            // 外呼之后只剩"订单 CAS + 审计"两段写，它们必须同提交：只落一半会留下
            // "渠道已给预支付号、本地还是 CREATED"，下一次重投就是一次重复收款。
            // 边界刻意从 HTTP 之后才开始——事务跨越网络等待会把连接池变成串行队列。
            // 收银台参数随订单落库（V20 checkout_params）：客户端轮询详情时才有调起收银台的凭据。
            PaymentOrder updated = unitOfWork.inTransaction(() -> {
                PaymentOrder authorized = orders.save(
                        order.authorized(ticket.channelTransactionId(), ticket.clientParams(), now),
                        order.expectedVersion());
                auditSystem(authorized.tenantId(), "PAYMENT_CHANNEL_AUTHORIZED", RESOURCE_PAYMENT_ORDER,
                        authorized.orderId(), "OK", "channelTx=" + ticket.channelTransactionId(),
                        authorized.traceId(), now);
                return authorized;
            });
            return new ChannelInvocationResult(updated.orderId(), updated.state(), false,
                    updated.channelTransactionId(), false, null);
        } catch (GatewayUnavailableException ex) {
            if (ex.channelMayHaveAccepted()) {
                schedulePaymentQuery(order, now);
                auditSystem(order.tenantId(), "PAYMENT_CHANNEL_UNCERTAIN", RESOURCE_PAYMENT_ORDER, order.orderId(),
                        "RETRY", ex.detail(), order.traceId(), now);
            }
            return new ChannelInvocationResult(order.orderId(), order.state(), false, order.channelTransactionId(),
                    ex.retryable(), ex.detail());
        } catch (V2Exception ex) {
            if (ex.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                PaymentOrder concurrent = orders.requireById(paymentOrderId);
                return new ChannelInvocationResult(concurrent.orderId(), concurrent.state(), true,
                        concurrent.channelTransactionId(), false, "并发更新，已按最新状态返回");
            }
            throw ex;
        }
    }

    /**
     * 渠道回调入口：Inbox 先落库，再校验，最后落资金事实。
     *
     * <p>整个处理是一个工作单元（验签是本地密码学运算，不外呼）：收件行、订单状态、capture 分录、
     * 领域事件、审计必须一起成立。留下"分录已落但收件行没判定"这种半程状态，
     * 供应商重投时会因为收件行未判定而再落一次账——而那正是重复入账。
     *
     * @throws V2Exception 验签 / 商户号 / 金额 / 订单校验失败，且未产生任何资金事实
     */
    public CallbackResult handleCallback(PaymentGatewayPort.ChannelCallback callback) {
        Objects.requireNonNull(callback, "callback");
        return unitOfWork.inTransaction(() -> handleCallbackInTx(callback));
    }

    private CallbackResult handleCallbackInTx(PaymentGatewayPort.ChannelCallback callback) {
        Instant now = time.now();
        CallbackInbox pending = CallbackInbox.pending(ids.next(), callback.tenantId(), callback.channel(),
                callback.channelTransactionId(), callback.paymentOrderId(), callback.merchantId(),
                callback.paidAmount(), callback.outcome().name(), callback.payloadDigest(), now);
        CallbackInbox recorded = inbox.recordIfAbsent(pending);
        if (recorded.alreadyDecided()) {
            // 已判定过的收件：重复投递只返回首次结果，不再触碰任何资金事实。
            PublicId knownOrder = recorded.paymentOrderId();
            PaymentState knownState = knownOrder == null ? null : orders.requireById(knownOrder).state();
            return new CallbackResult(knownOrder, CallbackResult.Status.DUPLICATE, knownState, recorded.receiptId(),
                    null);
        }
        if (!gateway.verifySignature(callback)) {
            reject(recorded, "验签失败", now);
            throw ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID.of("渠道交易号 " + callback.channelTransactionId());
        }
        // 验签结论回写收件箱：insert 时只能写 false，不补这一次，"已验签"在审计面上永远缺席。
        inbox.markSignatureVerified(recorded.receiptId());
        PaymentOrder order = resolveCallbackOrder(callback, recorded, now);
        if (!Objects.equals(order.merchantId(), callback.merchantId())) {
            reject(recorded, "商户号不匹配:" + callback.merchantId(), now);
            throw ErrorCode.PAYMENT_CALLBACK_MERCHANT_MISMATCH
                    .of("回调 " + callback.merchantId() + " vs 订单 " + order.merchantId());
        }
        if (order.channel() != callback.channel()) {
            reject(recorded, "渠道不匹配:" + callback.channel(), now);
            throw ErrorCode.PAYMENT_CALLBACK_MERCHANT_MISMATCH
                    .of("回调渠道 " + callback.channel() + " 与订单渠道 " + order.channel() + " 不一致");
        }
        if (callback.paidAmount() == null || !callback.paidAmount().equals(order.amount())) {
            reject(recorded, "金额不匹配:" + callback.paidAmount(), now);
            throw ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH
                    .of("回调 " + callback.paidAmount() + " vs 订单 " + order.amount());
        }
        return switch (callback.outcome()) {
            case PAID -> applyChannelPaid(order, callback.channelTransactionId(),
                    callback.channelNotifiedAt() == null ? now : callback.channelNotifiedAt(), recorded, now);
            case FAILED -> applyChannelFailed(order, "渠道回调确认失败:" + callback.outcome(), recorded, now);
            case PENDING -> new CallbackResult(order.orderId(), CallbackResult.Status.IGNORED, order.state(),
                    recorded.receiptId(), null);
        };
    }

    /**
     * 收敛扫描：给"已过期但仍停在可支付态"的订单重排关单任务。
     *
     * <p>关单任务只在建单时排一次、键固定；预算耗尽转 FAILED 后订单会永久停在 CREATED/AUTHORIZED
     * （渠道侧收银台可能仍可用），且没有任何自动重排入口。调度器按固定节拍调这里；
     * 同键任务仍排队时 {@code schedule} 返回 false，不会叠加。
     */
    public int requeueExpiredCloseJobs(Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        if (limit < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("关单收敛扫描批次必须为正");
        }
        int scheduled = 0;
        for (PublicId orderId : orders.findExpiredPayable(now, limit)) {
            PaymentOrder order = orders.requireById(orderId);
            if (scheduleCloseJob(order, now)) {
                scheduled++;
            }
        }
        return scheduled;
    }

    private boolean scheduleCloseJob(PaymentOrder order, Instant runAfter) {
        return jobs.schedule(new DurableJobPort.DurableJob(ids.next(), DurableJobPort.Kind.CLOSE_EXPIRED_PAYMENT,
                DurableJobPort.Kind.CLOSE_EXPIRED_PAYMENT.name() + ":" + order.orderId(), order.tenantId(),
                order.orderId(), runAfter, 0, order.traceId()));
    }

    /** 回调丢失时的收敛手段：主动查询渠道事实，走与回调完全相同的落账路径。 */
    public CallbackResult confirmPaymentFromQuery(PublicId paymentOrderId) {
        PaymentOrder order = orders.requireById(paymentOrderId);
        Instant now = time.now();
        PaymentGatewayPort.PaymentStatus status;
        try {
            status = gateway.queryPayment(order);
        } catch (GatewayUnavailableException ex) {
            schedulePaymentQuery(order, now);
            return new CallbackResult(order.orderId(), CallbackResult.Status.IGNORED, order.state(), null, null);
        }
        if (status.outcome() == null) {
            return new CallbackResult(order.orderId(), CallbackResult.Status.IGNORED, order.state(), null, null);
        }
        if (status.isPaid()) {
            // 查询走的是外呼，因此边界从"拿到事实之后"才开始：落账那几步必须同提交。
            return unitOfWork.inTransaction(() -> applyChannelPaid(order, status.channelTransactionId(),
                    status.paidAt() == null ? now : status.paidAt(), null, now));
        }
        if (status.outcome() == PaymentGatewayPort.ChannelPayOutcome.FAILED) {
            return unitOfWork.inTransaction(() -> applyChannelFailed(order, "渠道查询确认失败", null, now));
        }
        return new CallbackResult(order.orderId(), CallbackResult.Status.IGNORED, order.state(), null, null);
    }

    /** 超时关单：先查询渠道再关单，防止把"渠道已收款"的订单关掉形成差异。 */
    public CallbackResult closeExpiredPayment(PublicId paymentOrderId) {
        PaymentOrder order = orders.requireById(paymentOrderId);
        Instant now = time.now();
        if (!order.state().payable()) {
            return new CallbackResult(order.orderId(), CallbackResult.Status.DUPLICATE, order.state(), null, null);
        }
        if (!order.isExpired(now)) {
            throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED
                    .of("订单 " + order.orderId() + " 尚未过期，不能关单");
        }
        CallbackResult confirmed = confirmPaymentFromQuery(order.orderId());
        if (confirmed.status() == CallbackResult.Status.PAID || confirmed.status() == CallbackResult.Status.COMPENSATED
                || confirmed.status() == CallbackResult.Status.DUPLICATE) {
            return confirmed;
        }
        PaymentOrder latest = orders.requireById(order.orderId());
        if (!latest.state().canTransitionTo(PaymentState.CLOSED)) {
            return new CallbackResult(latest.orderId(), CallbackResult.Status.IGNORED, latest.state(), null, null);
        }
        PaymentOrder closed = unitOfWork.inTransaction(() -> {
            PaymentOrder saved = orders.save(latest.closed("超时关单", now), latest.expectedVersion());
            auditSystem(saved.tenantId(), "PAYMENT_ORDER_CLOSED", RESOURCE_PAYMENT_ORDER, saved.orderId(), "OK",
                    "expiresAt=" + order.expiresAt(), saved.traceId(), now);
            return saved;
        });
        return new CallbackResult(closed.orderId(), CallbackResult.Status.CLOSED, closed.state(), null, null);
    }

    /**
     * durable worker 入口：关单后渠道仍收款的原路退回（{@code CHANNEL_REFUND_LATE_PAYMENT}）。
     *
     * <p>这条路径<b>没有本地退款单</b>：关单订单的资金从未入账，渠道退回的是"从未在账本上
     * 出现过的钱"，本地不落任何分录；差异事实由 {@code raiseCompensation} 开的补偿工单承载。
     * 出款号由订单号确定性派生，重复执行在渠道侧天然去重——本用例因此不需要本地幂等行。
     */
    public record LateRefundOutcome(PublicId orderId, PaymentGatewayPort.ChannelRefundOutcome outcome,
                                    boolean stale) {
    }

    public LateRefundOutcome refundLatePaymentFromChannel(PublicId paymentOrderId) {
        PaymentOrder order = orders.requireById(paymentOrderId);
        Instant now = time.now();
        if (order.state().holdsFunds() || order.state() == PaymentState.CREATED) {
            // 订单还能正常推进到 PAID：晚付退款的前提（本地关单/失败）不成立，按过时任务结单，
            // 真正的收款对齐交给回调/查询路径——在这里退款会把一笔本该入账的钱退回去。
            return new LateRefundOutcome(order.orderId(), null, true);
        }
        PaymentGatewayPort.RefundReceipt receipt = gateway.refundLatePayment(order);
        auditSystem(order.tenantId(), "PAYMENT_LATE_REFUND_" + receipt.outcome().name(), RESOURCE_PAYMENT_ORDER,
                order.orderId(), receipt.outcome() == PaymentGatewayPort.ChannelRefundOutcome.SUCCEEDED ? "OK"
                        : receipt.outcome().name(),
                "outRefundNo=" + PaymentGatewayPort.latePaymentRefundNo(order.orderId())
                        + " channelTx=" + order.channelTransactionId(),
                order.traceId(), now);
        return new LateRefundOutcome(order.orderId(), receipt.outcome(), false);
    }

    public PaymentOrder requireOrder(PublicId paymentOrderId) {
        return orders.requireById(paymentOrderId);
    }

    /**
     * 对外读取支付订单：只承认本租户的那一份。
     *
     * <p>跨租户一律 {@code RESOURCE_NOT_FOUND} 而不是 {@code TENANT_MISMATCH}——403 等于替别人
     * 确认"这个订单号在另一所学校存在"，支付订单号因此会变成一条跨校枚举信道。
     * 租户比对发生在用例内，REST 层不得自己拿 {@code tenantId()} 做判断。
     */
    public PaymentOrder findForTenant(long tenantId, PublicId paymentOrderId) {
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        PaymentOrder order = orders.requireById(paymentOrderId);
        if (order.tenantId() != tenantId) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + paymentOrderId);
        }
        return order;
    }

    /** Read the current resource bound to a participant's original trade payment request. */
    public Optional<PaymentOrder> completedTradePayment(long tenantId, PublicId payerId,
            PaymentBizType type, PublicId businessId, IdempotencyKey key) {
        if (type != PaymentBizType.ERRAND && type != PaymentBizType.SECONDHAND) {
            throw new IllegalArgumentException("Trade payment type required");
        }
        return idempotency.find(key.scopedTo(payerId, "create-payment"))
                .filter(IdempotentCommandRepository.CommandRecord::completed)
                .map(record -> {
                    if (!payerId.equals(record.actorId())) {
                        throw ErrorCode.RESOURCE_NOT_FOUND.of("Payment not found");
                    }
                    PaymentOrder order = findForOwner(tenantId, payerId, PublicId.parse(record.resultRef()));
                    if (!type.name().equals(order.bizType()) || !businessId.equals(order.bizId())) {
                        throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("Payment key belongs to a different business object");
                    }
                    String expected = CreatePaymentCommand.paymentRequestDigest(order.tenantId(),
                            order.walletAccountId(), order.payeeAccountId(), order.merchantId(), order.channel(),
                            order.amount(), order.bizType(), order.bizId(), order.payerChannelId());
                    if (!expected.equals(record.requestDigest())) {
                        throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("Original payment request digest mismatch");
                    }
                    return order;
                });
    }

    /** Public self-service read; tenant-only reads remain available for trusted internal workflows. */
    public PaymentOrder findForOwner(long tenantId, PublicId userId, PublicId paymentOrderId) {
        Objects.requireNonNull(userId, "userId");
        PaymentOrder order = findForTenant(tenantId, paymentOrderId);
        if (!order.userId().equals(userId)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + paymentOrderId);
        }
        return order;
    }

    /**
     * 我发起的支付订单（{@code GET /payments}）。按用户 + 租户过滤，游标由仓储用
     * {@code CursorCodec} 签发，客户端只回传不解析。
     *
     * <p>契约的 {@code status} 过滤本方法不提供：契约的 {@code PaymentStatus} 是
     * {@code (PaymentState, refundedAmount)} 的展示派生值（PAYING 覆盖 CREATED/AUTHORIZED，
     * REFUNDED/PARTIAL_REFUNDED 根本不是状态轴），按状态列做谓词会静默返回错集，
     * 需要先在领域内确立派生规则再开筛选。
     */
    public CursorPage<PaymentOrder> listForUser(long tenantId, PublicId userId, String cursor, int pageSize) {
        Objects.requireNonNull(userId, "userId");
        return orders.findByUser(tenantId, userId, cursor, MoneyPage.requireSize(pageSize, "支付订单"));
    }

    private CallbackResult applyChannelPaid(PaymentOrder order, String channelTransactionId, Instant paidAt,
                                            CallbackInbox receipt, Instant now) {
        if (order.state().holdsFunds()) {
            if (!order.matchesChannelTransaction(channelTransactionId)) {
                // 同一张本地订单收到第二笔"不同渠道交易号"的收款：本地资金事实只认第一笔，
                // 第二笔在渠道侧是真实出款。旧实现在这里抛 CONFLICT(500)：渠道按 5xx 无限重投，
                // 而重复扣款既没有补偿工单、也没有原路退款任务——一笔真实的资金差异只留在渠道账单里。
                // 现改为走与"关单后晚付"同一条补偿通道：开（或复用）工单 + 排 CHANNEL_REFUND_LATE_PAYMENT。
                return raiseCompensation(order, CompensationKind.LATE_CALLBACK_AFTER_CLOSE,
                        "同一支付订单出现第二笔渠道收款：本单已绑定渠道交易号 "
                                + order.channelTransactionId() + "，本次回调携带 " + channelTransactionId,
                        true, "PAYMENT_DUPLICATE_CAPTURE_COMPENSATED", receipt, now);
            }
            decide(receipt, CallbackInbox.Disposition.REPLAYED, now);
            return new CallbackResult(order.orderId(), CallbackResult.Status.DUPLICATE, order.state(),
                    receiptId(receipt), null);
        }
        if (!order.state().canTransitionTo(PaymentState.PAID)) {
            return compensateLatePayment(order, channelTransactionId, receipt, now);
        }
        // 1) 状态 CAS：并发回调只有一方进入落账。
        PaymentOrder paid = orders.save(order.paid(channelTransactionId, paidAt), order.expectedVersion());
        // 2) 资金事实：幂等键由订单号派生，重放不会二次入账。
        LedgerApplicationService.PostResult posted = postCaptureFact(paid, now);
        // 3) 事件只在首次落账时发布，避免下游收到两笔"已支付"。
        if (posted.appliedNow()) {
            events.publish(EventKind.PAYMENT_SUCCEEDED, ids.next(), paid.orderId(), paid.tenantId(), paidAt,
                    paid.traceId(), new MoneyEventPayloads.PaymentSucceeded(paid.orderId(), paid.userId(),
                            paid.channel(), paid.amount(), paid.payeeAccountId(), channelTransactionId,
                            paid.captureBusinessEventId(), paidAt));
        }
        decide(receipt, CallbackInbox.Disposition.ACCEPTED, now);
        auditSystem(paid.tenantId(), "PAYMENT_CAPTURED", RESOURCE_PAYMENT_ORDER, paid.orderId(), "OK",
                "captured=" + posted.posting().grossAmount() + " replayed=" + posted.replayed(), paid.traceId(), now);
        return new CallbackResult(paid.orderId(), CallbackResult.Status.PAID, paid.state(), receiptId(receipt), null);
    }

    private CallbackResult applyChannelFailed(PaymentOrder order, String reason, CallbackInbox receipt, Instant now) {
        if (order.state() == PaymentState.FAILED) {
            decide(receipt, CallbackInbox.Disposition.REPLAYED, now);
            return new CallbackResult(order.orderId(), CallbackResult.Status.DUPLICATE, order.state(),
                    receiptId(receipt), null);
        }
        if (!order.state().canTransitionTo(PaymentState.FAILED)) {
            // 订单已收款/已关单：渠道的"失败"结论与本地事实冲突，只登记工单，不改状态、不退款。
            decide(receipt, CallbackInbox.Disposition.COMPENSATED, now);
            return raiseCompensation(order, CompensationKind.GATEWAY_RESULT_UNKNOWN,
                    "渠道结论 FAILED 与本地状态 " + order.state() + " 冲突", false, "FACT_CONFLICT", receipt, now);
        }
        PaymentOrder failed = orders.save(order.failed(reason, now), order.expectedVersion());
        events.publish(EventKind.PAYMENT_FAILED, ids.next(), failed.orderId(), failed.tenantId(), now,
                failed.traceId(), new MoneyEventPayloads.PaymentFailed(failed.orderId(), failed.userId(),
                        failed.channel(), failed.amount(), reason, now));
        decide(receipt, CallbackInbox.Disposition.ACCEPTED, now);
        auditSystem(failed.tenantId(), "PAYMENT_FAILED", RESOURCE_PAYMENT_ORDER, failed.orderId(), "FAILED", reason,
                failed.traceId(), now);
        return new CallbackResult(failed.orderId(), CallbackResult.Status.FAILED, failed.state(), receiptId(receipt),
                null);
    }

    /**
     * 渠道已收款但本地订单已关单/失败：不改本地状态、不自动入账，
     * 只登记差异工单 + 排队原路退款任务。
     */
    private CallbackResult compensateLatePayment(PaymentOrder order, String channelTransactionId,
                                                 CallbackInbox receipt, Instant now) {
        return raiseCompensation(order, CompensationKind.LATE_CALLBACK_AFTER_CLOSE,
                "渠道 " + channelTransactionId + " 已收款，本地状态 " + order.state(), true,
                "PAYMENT_LATE_CALLBACK_COMPENSATED", receipt, now);
    }

    /**
     * 冲突事实的统一出口：开（或复用）一张补偿工单，必要时排队原路退款任务。
     *
     * <p>这里绝不出现"改订单状态"或"改余额"的动作——那是人工裁决后的红冲职责。
     */
    private CallbackResult raiseCompensation(PaymentOrder order, CompensationKind kind, String detail,
                                             boolean queueChannelRefund, String auditAction, CallbackInbox receipt,
                                             Instant now) {
        CompensationCase opening = CompensationCase.open(ids.next(), order.tenantId(), kind, RESOURCE_PAYMENT_ORDER,
                order.orderId(), order.amount(), detail, null, order.traceId(), now);
        CompensationCaseRepository.OpenResult opened = cases.openIfAbsent(opening);
        if (queueChannelRefund) {
            jobs.schedule(DurableJobPort.DurableJob.immediate(ids.next(),
                    DurableJobPort.Kind.CHANNEL_REFUND_LATE_PAYMENT, order.tenantId(), order.orderId(), now,
                    order.traceId()));
        }
        if (opened.createdThisCall()) {
            events.publish(EventKind.LEDGER_COMPENSATION_REQUIRED, ids.next(), opened.caseId(), order.tenantId(), now,
                    order.traceId(),
                    new MoneyEventPayloads.CompensationRequired(opened.caseId(), kind, RESOURCE_PAYMENT_ORDER,
                            order.orderId(), order.amount(), detail, now));
        }
        decide(receipt, CallbackInbox.Disposition.COMPENSATED, now);
        auditSystem(order.tenantId(), auditAction, RESOURCE_PAYMENT_ORDER, order.orderId(), "COMPENSATION",
                "case=" + opened.caseId() + " " + detail, order.traceId(), now);
        return new CallbackResult(order.orderId(), CallbackResult.Status.COMPENSATED, order.state(),
                receiptId(receipt), opened.caseId());
    }

    /** 收款入账：借平台备付金，贷入账账户（钱包或担保户）；两者都是"余额增加"方向的腿。 */
    private LedgerApplicationService.PostResult postCaptureFact(PaymentOrder order, Instant now) {
        LedgerAccount payee = ledger.account(order.payeeAccountId());
        // 平台现金户按"缺才开"解析：空库首笔 capture 必须自我完备，不能要求运维预置。
        // 账户按 (tenant, kind, currency) 定位；V103 的唯一键与读取谓词同源，跨校不会串户。
        LedgerAccount cash = ledger.findPlatformAccount(order.tenantId(), LedgerAccountType.USER_WALLET,
                        AccountNature.ASSET, order.amount().currency())
                .orElseGet(() -> ledger.openAccount(LedgerAccount.openPlatformAccount(ids.next(),
                        order.tenantId(), LedgerAccountType.USER_WALLET, AccountNature.ASSET,
                        order.amount().currency())));
        payee.requireCurrency(order.amount().currency());
        cash.requireCurrency(order.amount().currency());
        List<LedgerLeg> legs = new ArrayList<>(2);
        legs.add(new LedgerLeg(cash.accountId(), cash.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE,
                order.amount(), LedgerSourceType.PAYMENT_CAPTURE, order.orderId(), null));
        LedgerSourceType payeeSource = payee.accountId().equals(order.walletAccountId())
                ? LedgerSourceType.TOP_UP : LedgerSourceType.PAYMENT_CAPTURE;
        legs.add(new LedgerLeg(payee.accountId(), payee.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE,
                order.amount(), payeeSource, order.orderId(), null));
        return ledger.post(order.captureBusinessEventId(), order.tenantId(), legs, null);
    }

    private void schedulePaymentQuery(PaymentOrder order, Instant now) {
        jobs.schedule(new DurableJobPort.DurableJob(ids.next(), DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT,
                DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT.name() + ":" + order.orderId(), order.tenantId(),
                order.orderId(), now.plus(policy.gatewayQueryDelay()), 0, order.traceId()));
    }

    private PaymentOrder resolveCallbackOrder(PaymentGatewayPort.ChannelCallback callback, CallbackInbox receipt,
                                              Instant now) {
        if (callback.paymentOrderId() != null) {
            return orders.findById(callback.paymentOrderId())
                    .orElseGet(() -> unknownCallbackOrder(callback, receipt, now));
        }
        return orders.findByChannelTransaction(callback.channel(), callback.channelTransactionId())
                .orElseGet(() -> unknownCallbackOrder(callback, receipt, now));
    }

    private PaymentOrder unknownCallbackOrder(PaymentGatewayPort.ChannelCallback callback, CallbackInbox receipt,
                                              Instant now) {
        reject(receipt, "回调订单不存在", now);
        throw ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER
                .of("渠道交易号 " + callback.channelTransactionId() + " 无法定位本地订单");
    }

    private void reject(CallbackInbox receipt, String reason, Instant now) {
        decide(receipt, CallbackInbox.Disposition.REJECTED, now);
        auditSystem(receipt.tenantId(), "PAYMENT_CALLBACK_REJECTED", RESOURCE_PAYMENT_CALLBACK, receipt.receiptId(),
                "REJECTED", reason + " channelTx=" + receipt.channelTransactionId(), null, now);
    }

    private void decide(CallbackInbox receipt, CallbackInbox.Disposition disposition, Instant now) {
        if (receipt == null || receipt.disposition() == disposition || receipt.alreadyDecided()) {
            return;
        }
        inbox.decide(receipt.decide(disposition, disposition.name(), now));
    }

    private static PublicId receiptId(CallbackInbox receipt) {
        return receipt == null ? null : receipt.receiptId();
    }

    private void auditSystem(long tenantId, String action, String resourceType, PublicId resourceId, String outcome,
                             String detail, String traceId, Instant at) {
        audit.record(AuditTrailPort.AuditFact.system(ids.next(), tenantId, action, resourceType, resourceId, outcome,
                detail, traceId, at));
    }
}
