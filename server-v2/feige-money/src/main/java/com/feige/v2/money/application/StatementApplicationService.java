package com.feige.v2.money.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.ChannelStatementStore;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.ReconciliationPort;

/**
 * 渠道账单导入用例（{@code IMPORT_CHANNEL_STATEMENT} 的领域出口）。
 *
 * <p>三段式，边界只圈住写：
 * <ol>
 *   <li><b>取数（HTTP，边界外）</b>：经 {@link PaymentGatewayPort#fetchStatement} 分页拉全
 *       指定账单日的账单行——对账可复核的前提是"对账过程绝不现场调渠道"，所以取数与落库
 *       必须分离，落库后的行才是对账的事实源；</li>
 *   <li><b>落库 + 排产 + 审计（一个工作单元）</b>：账单行进 {@link ChannelStatementStore}
 *       （幂等导入，改写即 CONFLICT），并为每个涉事订单排 {@code RECONCILE_PAYMENT_ORDER}
 *       任务——涉事 = 账单里出现的订单 ∪ <b>本地收款但账单里没有的订单</b>（后者靠
 *       {@code findPaidBetween} 兜底，正是"渠道少了一单"这种最危险的差异）；</li>
 *   <li>任务本身幂等（去重键含账单日），重复导入/任务重放不会排出两张对账任务。</li>
 * </ol>
 *
 * <p>任务参数格式（feige-money 无 JSON 依赖，刻意用定长管道格式）：
 * {@code channel=WECHAT|merchant=1900007301|date=2026-09-19}；解析失败一律 503 响铃，
 * 绝不带病猜测字段含义。
 */
public class StatementApplicationService {

    /** 单次导入允许的最大账单页数；超过即视为渠道协议漂移，绝不无界循环。 */
    private static final int MAX_STATEMENT_PAGES = 100;

    private final PaymentGatewayPort gateway;
    private final ChannelStatementStore store;
    private final PaymentOrderRepository orders;
    private final DurableJobPort jobs;
    private final AuditTrailPort audit;
    private final MoneyPolicy policy;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final MoneyIdGenerator ids;

    public StatementApplicationService(PaymentGatewayPort gateway, ChannelStatementStore store,
                                       PaymentOrderRepository orders, DurableJobPort jobs, AuditTrailPort audit,
                                       MoneyPolicy policy, UnitOfWork unitOfWork, TimeProvider time,
                                       MoneyIdGenerator ids) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.store = Objects.requireNonNull(store, "store");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    public record ImportResult(long tenantId, PaymentChannel channel, String merchantId, LocalDate statementDate,
                               int importedLines, int reconcilesQueued) {
    }

    /** worker 入口：参数化任务的 params 解码后进用例。 */
    public ImportResult importFromJob(long tenantId, String params, String traceId) {
        StatementJobParams parsed = StatementJobParams.decode(params);
        return importStatement(tenantId, parsed.channel(), parsed.merchantId(), parsed.statementDate(), traceId);
    }

    public ImportResult importStatement(long tenantId, PaymentChannel channel, String merchantId,
                                        LocalDate statementDate, String traceId) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(statementDate, "statementDate");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("账单导入必须归属具体租户");
        }
        if (merchantId == null || merchantId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("账单导入必须指定商户号");
        }
        List<ReconciliationPort.ChannelStatementLine> lines = fetchAll(channel, merchantId, statementDate);
        Instant now = time.now();
        PublicId batchId = ids.next();
        return unitOfWork.inTransaction(() -> {
            store.upsertAll(lines);
            int queued = scheduleReconciles(tenantId, statementDate, lines, now, traceId);
            audit.record(AuditTrailPort.AuditFact.system(batchId, tenantId, "CHANNEL_STATEMENT_IMPORTED",
                    "channel_statement_row", batchId, "OK",
                    "channel=" + channel + " merchant=" + merchantId + " date=" + statementDate
                            + " lines=" + lines.size() + " reconcilesQueued=" + queued,
                    traceId, now));
            return new ImportResult(tenantId, channel, merchantId, statementDate, lines.size(), queued);
        });
    }

    private List<ReconciliationPort.ChannelStatementLine> fetchAll(PaymentChannel channel, String merchantId,
                                                                   LocalDate statementDate) {
        List<ReconciliationPort.ChannelStatementLine> all = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            PaymentGatewayPort.StatementPage page = gateway.fetchStatement(channel, merchantId, statementDate,
                    cursor);
            all.addAll(page.lines());
            cursor = page.hasMore() ? page.nextCursor() : null;
            if (++pages > MAX_STATEMENT_PAGES) {
                throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("账单 " + statementDate + " 页数超过 "
                        + MAX_STATEMENT_PAGES + "，按渠道协议漂移拒绝");
            }
        } while (cursor != null);
        return all;
    }

    /** 对账对象 = 账单行点名的订单 ∪ 本地当天收款订单（渠道账单缺一单时差异才找得回来）。 */
    private int scheduleReconciles(long tenantId, LocalDate statementDate,
                                   List<ReconciliationPort.ChannelStatementLine> lines, Instant now,
                                   String traceId) {
        Set<PublicId> subjects = new LinkedHashSet<>();
        for (ReconciliationPort.ChannelStatementLine line : lines) {
            if (line.paymentOrderId() != null) {
                subjects.add(line.paymentOrderId());
            }
        }
        Instant dayStart = statementDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant dayEnd = statementDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        subjects.addAll(orders.findPaidBetween(tenantId, dayStart, dayEnd, policy.statementPageSize()));
        int queued = 0;
        for (PublicId orderId : subjects) {
            // RECONCILE 的主体是订单（subjectId），账单日是参数（params）：两者都必须在任务上，
            // worker 才能把"对哪一单、按哪天的账单"原样交给用例。
            boolean first = jobs.schedule(new DurableJobPort.DurableJob(ids.next(),
                    DurableJobPort.Kind.RECONCILE_PAYMENT_ORDER,
                    DurableJobPort.Kind.RECONCILE_PAYMENT_ORDER.name() + ":" + orderId + ":" + statementDate,
                    tenantId, orderId, now, 0, traceId,
                    StatementJobParams.forReconcile(statementDate).encode()));
            if (first) {
                queued++;
            }
        }
        return queued;
    }

    /** {@code IMPORT_CHANNEL_STATEMENT} / {@code RECONCILE_PAYMENT_ORDER} 任务的参数编解码。 */
    public record StatementJobParams(PaymentChannel channel, String merchantId, LocalDate statementDate) {

        public static StatementJobParams forImport(PaymentChannel channel, String merchantId,
                                                   LocalDate statementDate) {
            return new StatementJobParams(channel, merchantId, statementDate);
        }

        public static StatementJobParams forReconcile(LocalDate statementDate) {
            return new StatementJobParams(null, null, statementDate);
        }

        public String encode() {
            List<String> parts = new ArrayList<>(3);
            if (channel != null) {
                parts.add("channel=" + channel.name());
            }
            if (merchantId != null) {
                parts.add("merchant=" + merchantId);
            }
            if (statementDate != null) {
                parts.add("date=" + statementDate);
            }
            return String.join("|", parts);
        }

        public static StatementJobParams decode(String params) {
            if (params == null || params.isBlank()) {
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("资金任务缺少参数（channel/merchant/date），拒绝猜测");
            }
            PaymentChannel channel = null;
            String merchant = null;
            LocalDate date = null;
            for (String part : params.split("\\|")) {
                int eq = part.indexOf('=');
                String key = eq < 0 ? part : part.substring(0, eq);
                String value = eq < 0 ? "" : part.substring(eq + 1);
                switch (key) {
                    case "channel" -> channel = PaymentChannel.valueOf(value);
                    case "merchant" -> merchant = value;
                    case "date" -> date = LocalDate.parse(value);
                    default -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED
                            .of("资金任务参数含未知键 " + key + "，拒绝猜测");
                }
            }
            return new StatementJobParams(channel, merchant, date);
        }
    }
}
