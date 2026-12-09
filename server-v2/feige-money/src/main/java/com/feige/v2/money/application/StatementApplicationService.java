package com.feige.v2.money.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.application.MerchantStatementCalendar.Merchant;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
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

    /**
     * 渠道账单口径的时区：微信/天阙账单的 {@code bill_date} 都是<b>北京时间</b>的自然日。
     *
     * <p>本地 {@code paid_at} 以 UTC 存储，如果按 UTC 切日，账单日 D 的窗口会变成
     * [D 08:00, D+1 08:00)（CST）：D 日 00:00–08:00 的订单漏本地兜底，D+1 日 00:00–08:00
     * 的订单被误算进 D 日对账（账单里没有它 → 伪 CHANNEL_BILL_MISSING 补偿工单）。
     * 因此账单日的起止必须用渠道口径时区显式换算。
     */
    private static final ZoneId CHANNEL_BILLING_ZONE = MerchantStatementCalendar.DEFAULT_ZONE;

    /** 本地收款订单分页的安全上限：单租户单日超过 100 页（约 10 万单）视为数据异常，绝不静默截断。 */
    private static final int MAX_LOCAL_ORDER_PAGES = 100;

    private final PaymentGatewayPort gateway;
    private final ChannelStatementStore store;
    private final PaymentOrderRepository orders;
    private final DurableJobPort jobs;
    private final AuditTrailPort audit;
    private final MoneyPolicy policy;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final MoneyIdGenerator ids;
    private MerchantStatementCalendar.Repository statementHistory;
    private MerchantStatementCalendar statementCalendar;

    public void setStatementCalendar(MerchantStatementCalendar statementCalendar,
            MerchantStatementCalendar.Repository statementHistory) {
        this.statementCalendar = Objects.requireNonNull(statementCalendar);
        this.statementHistory = Objects.requireNonNull(statementHistory);
    }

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
        if (statementCalendar != null && !statementCalendar.merchant(tenantId, parsed.channel()).merchantId()
                .equals(parsed.merchantId())) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("账单任务商户已不属于当前学校渠道");
        }
        return importStatement(tenantId, parsed.channel(), parsed.merchantId(), parsed.statementDate(), traceId,
                parsed.billingZone());
    }

    public ImportResult importStatement(long tenantId, PaymentChannel channel, String merchantId,
                                        LocalDate statementDate, String traceId) {
        return importStatement(tenantId, channel, merchantId, statementDate, traceId, CHANNEL_BILLING_ZONE);
    }

    private ImportResult importStatement(long tenantId, PaymentChannel channel, String merchantId,
            LocalDate statementDate, String traceId, ZoneId billingZone) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(statementDate, "statementDate");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("账单导入必须归属具体租户");
        }
        if (merchantId == null || merchantId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("账单导入必须指定商户号");
        }
        List<ReconciliationPort.ChannelStatementLine> lines = fetchAll(channel, merchantId, statementDate);
        if (lines.stream().anyMatch(line -> line.channel() != channel || !merchantId.equals(line.merchantId())
                || !statementDate.equals(line.statementDate()))) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("账单行渠道、商户或账日与请求不一致");
        }
        Instant now = time.now();
        PublicId batchId = ids.next();
        var merchant = new Merchant(tenantId, channel, merchantId);
        var history = statementHistory;
        String digest = history == null ? null : digest(lines);
        try {
            return unitOfWork.inTransaction(() -> {
                if (history != null && !history.acceptSnapshot(merchant, statementDate, digest, lines.size(), now)) {
                    throw new StatementRevision();
                }
                try {
                    store.upsertAll(lines);
                } catch (V2Exception failure) {
                    if (history == null || failure.errorCode() != ErrorCode.CONFLICT) throw failure;
                    throw new StatementRevision();
                }
                int queued = scheduleReconciles(tenantId, channel, merchantId, statementDate, lines, now, traceId,
                        billingZone);
                audit.record(AuditTrailPort.AuditFact.system(batchId, tenantId, "CHANNEL_STATEMENT_IMPORTED",
                        "channel_statement_row", batchId, "OK",
                        "channel=" + channel + " merchant=" + merchantId + " date=" + statementDate
                                + " lines=" + lines.size() + " reconcilesQueued=" + queued,
                        traceId, now));
                return new ImportResult(tenantId, channel, merchantId, statementDate, lines.size(), queued);
            });
        } catch (StatementRevision revised) {
            unitOfWork.inTransaction(() -> {
                history.recordDifference(merchant, statementDate, digest, lines.size(), now);
                return null;
            });
            throw ErrorCode.CONFLICT.of("渠道修订账单已留存摘要，请复核原账单");
        }
    }

    private static final class StatementRevision extends RuntimeException { }

    private static String digest(List<ReconciliationPort.ChannelStatementLine> lines) {
        List<String> fingerprints = lines.stream()
                .map(line -> sha256(line.paymentOrderId(), line.channelTransactionId(),
                        line.billedAmount().minor(), line.billedAmount().currency(), line.paid(),
                        line.channelNotifiedAt() == null ? null
                                : line.channelNotifiedAt().truncatedTo(ChronoUnit.MICROS)))
                .distinct().sorted().toList();
        return sha256(String.join("", fingerprints));
    }

    private static String sha256(Object... values) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (Object value : values) {
                if (value == null) {
                    digest.update((byte) '-');
                } else {
                    byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
                    digest.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
                    digest.update(bytes);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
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

    /**
     * 对账对象 = 账单行点名的订单 ∪ 本地当天收款订单（渠道账单缺一单时差异才找得回来）。
     *
     * <p>本地侧必须按 {@code (paid_at, id)} keyset 分页拉全：单租户单日收款单数没有业务上限，
     * 截断会让超出 limit 的订单永远不排对账——而"渠道漏单"这类差异只有本地兜底能发现。
     */
    private int scheduleReconciles(long tenantId, PaymentChannel channel, String merchantId,
                                   LocalDate statementDate,
                                   List<ReconciliationPort.ChannelStatementLine> lines, Instant now,
                                   String traceId, ZoneId billingZone) {
        Set<PublicId> subjects = new LinkedHashSet<>();
        for (ReconciliationPort.ChannelStatementLine line : lines) {
            if (line.channel() == channel && Objects.equals(line.merchantId(), merchantId)
                    && line.paymentOrderId() != null) {
                orders.findById(line.paymentOrderId())
                        .filter(order -> order.tenantId() == tenantId
                                && order.channel() == channel
                                && Objects.equals(order.merchantId(), merchantId))
                        .map(PaymentOrder::orderId)
                        .ifPresent(subjects::add);
            }
        }
        // 起止使用排产时冻结的商户账日时区。旧任务保留北京时间口径。
        Instant dayStart = statementDate.atStartOfDay(billingZone).toInstant();
        Instant dayEnd = statementDate.plusDays(1).atStartOfDay(billingZone).toInstant();
        addLocalPaidOrderSubjects(tenantId, channel, merchantId, dayStart, dayEnd, subjects);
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

    /**
     * keyset 分页拉全"本地当天收款订单"，把订单号并入 {@code subjects}（账单行已点名的跳过）。
     *
     * <p>游标 = 上一页最后一条的 {@code (paidAt, orderId)}。用 offset 分页在"导入期间仍有收款
     * 落库"时会漏行，所以刻意不用 offset。
     */
    private void addLocalPaidOrderSubjects(long tenantId, PaymentChannel channel, String merchantId,
                                           Instant dayStart, Instant dayEnd,
                                           Set<PublicId> subjects) {
        int pageSize = policy.statementPageSize();
        Instant afterPaidAt = null;
        PublicId afterOrderId = null;
        for (int page = 0; ; page++) {
            if (page >= MAX_LOCAL_ORDER_PAGES) {
                // 到上限即中止而不是悄悄停止：宁可让本轮导入失败（差值可见），也不制造"部分订单没对账"的静默缺口。
                throw ErrorCode.INTERNAL_ERROR.of("本地收款订单分页超过上限 " + MAX_LOCAL_ORDER_PAGES
                        + " 页，拒绝按截断结果排对账：tenant=" + tenantId + " day=" + dayStart);
            }
            List<PaymentOrder> ordersInPage = orders.findPaidBetween(tenantId, dayStart, dayEnd,
                    afterPaidAt, afterOrderId, pageSize);
            for (PaymentOrder order : ordersInPage) {
                if (order.channel() == channel && Objects.equals(order.merchantId(), merchantId)) {
                    subjects.add(order.orderId());
                }
            }
            if (ordersInPage.size() < pageSize) {
                return;
            }
            PaymentOrder last = ordersInPage.get(ordersInPage.size() - 1);
            afterPaidAt = last.paidAt();
            afterOrderId = last.orderId();
        }
    }

    /** {@code IMPORT_CHANNEL_STATEMENT} / {@code RECONCILE_PAYMENT_ORDER} 任务的参数编解码。 */
    public record StatementJobParams(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                     ZoneId billingZone, int retryMinutes) {

        public static StatementJobParams forImport(PaymentChannel channel, String merchantId,
                                                   LocalDate statementDate) {
            return forImport(channel, merchantId, statementDate, CHANNEL_BILLING_ZONE, 0);
        }

        public static StatementJobParams forImport(PaymentChannel channel, String merchantId,
                LocalDate statementDate, ZoneId billingZone, int retryMinutes) {
            return new StatementJobParams(channel, merchantId, statementDate, billingZone, retryMinutes);
        }

        public static StatementJobParams forReconcile(LocalDate statementDate) {
            return new StatementJobParams(null, null, statementDate, CHANNEL_BILLING_ZONE, 0);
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
            if (!CHANNEL_BILLING_ZONE.equals(billingZone)) parts.add("zone=" + billingZone.getId());
            if (retryMinutes > 0) parts.add("retryMinutes=" + retryMinutes);
            return String.join("|", parts);
        }

        public static StatementJobParams decode(String params) {
            if (params == null || params.isBlank()) {
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("资金任务缺少参数（channel/merchant/date），拒绝猜测");
            }
            PaymentChannel channel = null;
            String merchant = null;
            LocalDate date = null;
            ZoneId zone = CHANNEL_BILLING_ZONE;
            int retryMinutes = 0;
            for (String part : params.split("\\|")) {
                int eq = part.indexOf('=');
                String key = eq < 0 ? part : part.substring(0, eq);
                String value = eq < 0 ? "" : part.substring(eq + 1);
                switch (key) {
                    case "channel" -> channel = PaymentChannel.valueOf(value);
                    case "merchant" -> merchant = value;
                    case "date" -> date = LocalDate.parse(value);
                    case "zone" -> zone = ZoneId.of(value);
                    case "retryMinutes" -> retryMinutes = Integer.parseInt(value);
                    default -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED
                            .of("资金任务参数含未知键 " + key + "，拒绝猜测");
                }
            }
            return new StatementJobParams(channel, merchant, date, zone, retryMinutes);
        }
    }
}
