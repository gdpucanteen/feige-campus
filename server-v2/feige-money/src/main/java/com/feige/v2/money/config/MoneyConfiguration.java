package com.feige.v2.money.config;

import java.security.SecureRandom;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.application.StatementApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.CallbackInboxRepository;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.ChannelStatementStore;
import com.feige.v2.money.port.CompensationCaseRepository;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.port.LedgerRepository;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.ReconciliationPort;
import com.feige.v2.money.port.RefundOrderRepository;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.money.port.WalletRepository;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 资金上下文的组装根。
 *
 * <p>与 {@code IdentityConfiguration} 同款约定：这里刻意不出现任何 Spring 注解——
 * {@code feige-money} 的编译期依赖只有 kernel 与 contracts，一旦在本模块写
 * {@code @Service/@Bean}，ArchUnit 门禁与 pom 都会立刻失败。交付层（feige-bootstrap）
 * 用 {@code @Bean + 本类} 把端口实现注入，构造顺序与不变量校验留在这里，
 * 使"接线"这件事在纯单测里就能被跑起来。
 *
 * <p>依赖方向（compose 内唯一确定，任何循环都说明应用服务拆错了）：
 * <pre>
 *   MoneyIdGenerator(TimeProvider)
 *   LedgerApplicationService   ← LedgerRepository, WalletRepository
 *   SettlementApplicationService ← LedgerApplicationService
 *   WalletApplicationService   ← LedgerApplicationService, SettlementApplicationService
 *   PaymentApplicationService  ← LedgerApplicationService, PaymentGatewayPort
 *   RefundApplicationService   ← LedgerApplicationService, PaymentGatewayPort
 *   PaymentCallbackApplicationService ← PaymentApplicationService, CallbackSignatureVerifier
 *   ReconciliationApplicationService  ← LedgerApplicationService, ReconciliationPort
 * </pre>
 * 一个 {@link MoneyIdGenerator} 实例被全部服务共享：分录、订单、工单、审计 ID 出自
 * 同一 UUIDv7 时间源，"ID 顺序即业务时间顺序"才对全上下文成立。
 */
public record MoneyConfiguration(MoneyPolicy policy, Map<String, Long> merchantTenants,
                                 MerchantRouting merchantRouting) {

    public MoneyConfiguration {
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(merchantTenants, "merchantTenants");
        Objects.requireNonNull(merchantRouting, "merchantRouting");
        for (Map.Entry<String, Long> entry : merchantTenants.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                throw new IllegalArgumentException("商户号→租户映射的 key 不能为空");
            }
            if (entry.getValue() == null || entry.getValue() <= 0) {
                throw new IllegalArgumentException("商户号 " + entry.getKey() + " 归属的租户 ID 必须为正");
            }
        }
        merchantTenants = Map.copyOf(merchantTenants);
    }

    /** 生产默认值：照 {@link MoneyPolicy#defaults()}；未登记任何商户映射，回调按 MERCHANT_MISMATCH 拒收。 */
    public static MoneyConfiguration defaults() {
        return new MoneyConfiguration(MoneyPolicy.defaults(), Map.of(), MerchantRouting.none());
    }

    /**
     * 组装七个用例入口。
     *
     * <p>{@code unitOfWork} 是必填参数而不是"两参退化入口"的默认值：资金的多步写一旦各步自动提交，
     * 崩溃在半路留下的就是真实的资金差异（有订单没任务、分录已落而收件行未判定、钱冻住但没有结算单），
     * 这类差异没有自愈路径，只能人工红冲。生产装配必须给 {@code JooqUnitOfWork}，
     * {@code UnitOfWork.passthrough()} 只属于内存测试台。
     */
    public MoneyServices compose(PortBundle ports, UnitOfWork unitOfWork) {
        return compose(ports, unitOfWork, V2Metrics.noop());
    }

    public MoneyServices compose(PortBundle ports, UnitOfWork unitOfWork, V2Metrics metrics) {
        Objects.requireNonNull(ports, "ports");
        Objects.requireNonNull(unitOfWork, "unitOfWork");
        Objects.requireNonNull(metrics, "metrics");
        MoneyIdGenerator ids = new MoneyIdGenerator(ports.time(), new SecureRandom());
        LedgerApplicationService ledger = new LedgerApplicationService(ports.ledger(), ports.wallets(), ids,
                ports.time(), policy, unitOfWork, metrics);
        SettlementApplicationService settlements = new SettlementApplicationService(ports.settlements(), ledger,
                ports.events(), ports.audit(), unitOfWork, ports.time(), ids);
        WalletApplicationService wallets = new WalletApplicationService(ledger, ports.ledger(), ports.wallets(),
                ports.settlements(), settlements, ports.idempotency(), ports.events(), ports.audit(), unitOfWork,
                ports.time(), ids, ports.jobs(), ports.cases());
        PaymentApplicationService payments = new PaymentApplicationService(ports.orders(), ports.inbox(),
                ports.cases(), ports.idempotency(), ledger, ports.gateway(), ports.events(), ports.jobs(),
                ports.audit(), policy, merchantRouting, unitOfWork, ports.time(), ids);
        RefundApplicationService refunds = new RefundApplicationService(ports.orders(), ports.refunds(),
                ports.cases(), ports.idempotency(), ledger, ports.gateway(), ports.events(), ports.jobs(),
                ports.audit(), policy, unitOfWork, ports.time(), ids);
        ReconciliationApplicationService reconciliations = new ReconciliationApplicationService(ports.orders(),
                ports.refunds(), ports.settlements(), ports.wallets(), ledger, ports.cases(), ports.channelBooks(),
                ports.events(), ports.audit(), unitOfWork, ports.time(), ids);
        reconciliations.setMetrics(metrics);
        StatementApplicationService statements = new StatementApplicationService(ports.gateway(),
                ports.statements(), ports.orders(), ports.jobs(), ports.audit(), policy, unitOfWork, ports.time(),
                ids);
        PaymentCallbackApplicationService callbacks = new PaymentCallbackApplicationService(ports.verifier(),
                payments, merchantTenants, metrics);
        return new MoneyServices(ledger, payments, refunds, wallets, settlements, reconciliations, callbacks,
                statements);
    }

    /** 端口清单：由基础设施层提供实现（jOOQ 仓储、渠道网关、验签器、审计与事件出口）。 */
    public record PortBundle(LedgerRepository ledger,
                             WalletRepository wallets,
                             PaymentOrderRepository orders,
                             RefundOrderRepository refunds,
                             CallbackInboxRepository inbox,
                             SettlementRepository settlements,
                             CompensationCaseRepository cases,
                             IdempotentCommandRepository idempotency,
                             DurableJobPort jobs,
                             ReconciliationPort channelBooks,
                             ChannelStatementStore statements,
                             PaymentGatewayPort gateway,
                             CallbackSignatureVerifier verifier,
                             DomainEventPublisher events,
                             AuditTrailPort audit,
                             TimeProvider time) {

        public PortBundle {
            Objects.requireNonNull(ledger, "ledger");
            Objects.requireNonNull(wallets, "wallets");
            Objects.requireNonNull(orders, "orders");
            Objects.requireNonNull(refunds, "refunds");
            Objects.requireNonNull(inbox, "inbox");
            Objects.requireNonNull(settlements, "settlements");
            Objects.requireNonNull(cases, "cases");
            Objects.requireNonNull(idempotency, "idempotency");
            Objects.requireNonNull(jobs, "jobs");
            Objects.requireNonNull(channelBooks, "channelBooks");
            Objects.requireNonNull(statements, "statements");
            Objects.requireNonNull(gateway, "gateway");
            Objects.requireNonNull(verifier, "verifier");
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(audit, "audit");
            Objects.requireNonNull(time, "time");
        }
    }

    /**
     * 七个用例入口：交付层只允许依赖本记录提取出的服务，不得自行 new 应用服务。
     * gateway/verifier 未配置时由拒绝式桩占位（渠道能力 503），服务本身始终可组装。
     */
    public record MoneyServices(LedgerApplicationService ledger,
                                PaymentApplicationService payments,
                                RefundApplicationService refunds,
                                WalletApplicationService wallets,
                                SettlementApplicationService settlements,
                                ReconciliationApplicationService reconciliations,
                                PaymentCallbackApplicationService callbacks,
                                StatementApplicationService statements) {

        public MoneyServices {
            Objects.requireNonNull(ledger, "ledger");
            Objects.requireNonNull(payments, "payments");
            Objects.requireNonNull(refunds, "refunds");
            Objects.requireNonNull(wallets, "wallets");
            Objects.requireNonNull(settlements, "settlements");
            Objects.requireNonNull(reconciliations, "reconciliations");
            Objects.requireNonNull(callbacks, "callbacks");
            Objects.requireNonNull(statements, "statements");
        }
    }
}
