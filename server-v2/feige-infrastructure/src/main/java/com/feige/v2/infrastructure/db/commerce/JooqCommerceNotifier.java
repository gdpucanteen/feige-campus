package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@link NotificationPort} 的落地：写 {@code notification} 行，模板渲染留给 platform 上下文的
 * 投递 worker——交易域只落模板键（{@code kind}）与参数（body 密文里的 JSON）。
 *
 * <p>列映射：{@code dedupe_key = <templateKey>:<relatedOrderId>}，配合
 * {@code uk_notification_dedupe (recipient_id, dedupe_key)}，同一订单同一模板的重放只会留下一条；
 * {@code target_type='order'}、{@code target_id=relatedOrderId} 使触达能回链到订单。
 * 标题与正文按 {@link #COPY} 渲染后 AES-GCM 加密落库（AAD 分别为 {@code notification:<id>:title|body}，
 * 与平台收件箱网关同一方案）；未知模板键退回"kind 作标题 + 参数 JSON 作正文"，不伪装成已渲染文案。
 *
 * <p>唯一键冲突 = 重复通知被抑制（尽力而为旁路的重放语义）；其余错误原样上抛——
 * "尽力而为"指的是通知不得阻塞状态迁移（调用方事务编排问题），不是把真 bug 静默吞掉。
 */
public final class JooqCommerceNotifier implements NotificationPort {

    /** 唯一允许"静默收敛"的那把键；其余 1062 一律上抛（见 {@code notify} 的 catch）。 */
    private static final String UK_NOTIFICATION_DEDUPE = "uk_notification_dedupe";

    private static final Table<?> NOTIFICATIONS = table(name("notification"));

    private static final Field<byte[]> ID = field(name("notification", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("notification", "tenant_id"), Long.class);
    private static final Field<byte[]> RECIPIENT_ID = field(name("notification", "recipient_id"), byte[].class);
    private static final Field<String> DEDUPE_KEY = field(name("notification", "dedupe_key"), String.class);
    private static final Field<String> KIND = field(name("notification", "kind"), String.class);
    private static final Field<byte[]> TITLE_CIPHERTEXT =
            field(name("notification", "title_ciphertext"), byte[].class);
    private static final Field<byte[]> BODY_CIPHERTEXT =
            field(name("notification", "body_ciphertext"), byte[].class);
    private static final Field<Integer> MASKED = field(name("notification", "masked"), Integer.class);
    private static final Field<String> TARGET_TYPE = field(name("notification", "target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("notification", "target_id"), byte[].class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("notification", "created_at"), java.time.LocalDateTime.class);

    private static final int KIND_WIDTH = 32;
    private static final int DEDUPE_WIDTH = 191;
    private static final String TARGET_TYPE_ORDER = "order";
    private static final String TARGET_TYPE_LISTING = "listing";

    /**
     * 模板键 → 展示文案（标题 / 正文模板）。
     *
     * <p>平台投递 worker 尚未落地时，收件箱直接读 title/body 两列；此前只写参数 JSON、不写 title，
     * 收件箱会把原始模板键（如 {@code secondhand.refund.rejected}）当成标题展示。
     * 文案收在适配器一处：交易域只声明"发生了什么"，同一事件无论由哪条路径触发，
     * 用户看到的都是同一句话。未知模板键保留原行为（kind 作标题、参数 JSON 作正文）。
     */
    private static final java.util.Map<String, String[]> COPY = java.util.Map.ofEntries(
            java.util.Map.entry("secondhand.order.created", new String[]{"新订单待发货", "订单 {orderNo} 已创建，请尽快发货"}),
            java.util.Map.entry("secondhand.order.paid", new String[]{"买家已付款", "订单 {orderNo} 已付款，请尽快发货"}),
            java.util.Map.entry("secondhand.order.shipped", new String[]{"订单已发货", "订单 {orderNo} 已发货，请及时确认收货"}),
            java.util.Map.entry("secondhand.order.completed", new String[]{"交易已完成", "订单 {orderNo} 已完成"}),
            java.util.Map.entry("secondhand.order.closed", new String[]{"订单已关闭", "订单 {orderNo} 已关闭"}),
            java.util.Map.entry("secondhand.price.dropped", new String[]{"商品已降价", "订单 {orderNo} 的商品已降价"}),
            java.util.Map.entry("secondhand.want.price_dropped",
                    new String[]{"你想要的商品降价了", "《{title}》现在售价 {priceLabel}，快来看看"}),
            java.util.Map.entry("secondhand.refund.requested",
                    new String[]{"买家申请退款", "订单 {orderNo} 有新的退款申请，请尽快处理"}),
            java.util.Map.entry("secondhand.refund.approved",
                    new String[]{"退款已通过", "订单 {orderNo} 的退款已通过，等待资金到账"}),
            java.util.Map.entry("secondhand.refund.rejected",
                    new String[]{"退款申请被拒绝", "订单 {orderNo} 的退款申请被拒绝"}),
            java.util.Map.entry("secondhand.refund.withdrawn",
                    new String[]{"买家撤销退款", "订单 {orderNo} 的退款申请已由买家撤销"}),
            java.util.Map.entry("secondhand.refund.final", new String[]{"退款已完成", "订单 {orderNo} 的退款已到账"}),
            java.util.Map.entry("secondhand.escrow.released", new String[]{"货款已结算", "订单 {orderNo} 的货款已放款"}),
            java.util.Map.entry("secondhand.escrow.failed", new String[]{"结算失败", "订单 {orderNo} 的放款失败，将自动重试"}),
            java.util.Map.entry("secondhand.arbitration.filed", new String[]{"新的仲裁申请", "订单 {orderNo} 已发起仲裁"}),
            java.util.Map.entry("secondhand.arbitration.ruled", new String[]{"仲裁已裁决", "订单 {orderNo} 的仲裁已有裁决"}),
            java.util.Map.entry("secondhand.arbitration.executed", new String[]{"仲裁已执行", "订单 {orderNo} 的仲裁裁决已执行"}),
            java.util.Map.entry("errand.order.paid", new String[]{"跑腿订单已付款", "订单 {orderNo} 已付款，等待接单"}),
            java.util.Map.entry("errand.order.accepted", new String[]{"跑腿订单已被接单", "订单 {orderNo} 已被骑手接单"}),
            java.util.Map.entry("errand.order.picked", new String[]{"骑手已取货", "订单 {orderNo} 骑手已取货"}),
            java.util.Map.entry("errand.order.delivered", new String[]{"订单已送达", "订单 {orderNo} 已送达，请确认"}),
            java.util.Map.entry("errand.order.released", new String[]{"跑腿货款已结算", "订单 {orderNo} 的货款已结算"}),
            java.util.Map.entry("errand.order.expired", new String[]{"订单已过期", "订单 {orderNo} 超时未接单，已关闭"}),
            java.util.Map.entry("errand.refund.final", new String[]{"退款已完成", "订单 {orderNo} 已退款"}),
            java.util.Map.entry("errand.rider.defaulted", new String[]{"骑手违约", "订单 {orderNo} 的骑手未按时履约"}),
            java.util.Map.entry("errand.settlement.done", new String[]{"跑腿结算完成", "订单 {orderNo} 已完成结算"}),
            java.util.Map.entry("errand.dispute.opened", new String[]{"争议已开启", "订单 {orderNo} 已开启争议"}),
            java.util.Map.entry("errand.auto-completed", new String[]{"订单已自动完成", "订单 {orderNo} 已到期自动完成"}),
            java.util.Map.entry("errand.auto-completion.blocked",
                    new String[]{"自动完成被阻断", "订单 {orderNo} 自动完成被阻断，请查看详情"}),
            // V155 来源失效补偿：第二句刻意写清"钱怎么办"，避免用户以为要自己去找客服要钱。
            java.util.Map.entry("errand.source-invalidated",
                    new String[]{"跑腿订单已关闭", "订单 {orderNo} 因来源交易退款已关闭，跑腿费将原路退回"}),
            java.util.Map.entry("errand.source-refunded-pending",
                    new String[]{"来源交易已退款，配送待处置",
                            "订单 {orderNo} 的来源交易已退款；你已在履约，请联系客服处理补偿"}));

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    /** 本适配器认识的全部模板键；供 {@code JooqCommerceNotifierKeysTest} 与领域清单对账。 */
    static java.util.Set<String> copyKeys() {
        return COPY.keySet();
    }

    public JooqCommerceNotifier(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public void notify(Notice notice) {
        Objects.requireNonNull(notice, "notice");
        if (notice.templateKey().length() > KIND_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("模板键超过 " + KIND_WIDTH + " 字符列宽: " + notice.templateKey());
        }
        // dedupe key 带目标维度：订单通知与商品通知（如降价）即便 relatedId 碰巧同值也不会互相抑制。
        // 降价通知的去重粒度：调用方把"新价"拼进 params 不合适（params 不进 key），
        // 改价应用服务靠 CAS 版本天然幂等（重放要么 409 要么无价差），这里 key=template:target:listingId 已足够。
        String dedupeKey = notice.templateKey() + ":" + notice.targetType() + ":" + notice.relatedId().value();
        if (dedupeKey.length() > DEDUPE_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("通知去重键超过 " + DEDUPE_WIDTH + " 字符列宽: " + dedupeKey);
        }
        String noticeId = PublicId.random().value();
        String[] copy = COPY.get(notice.templateKey());
        String title = copy == null ? notice.templateKey() : render(copy[0], notice.params());
        String body = copy == null
                ? new String(Json.params(notice.params()), java.nio.charset.StandardCharsets.UTF_8)
                : render(copy[1], notice.params());
        String targetType = NotificationPort.TARGET_LISTING.equals(notice.targetType())
                ? TARGET_TYPE_LISTING : TARGET_TYPE_ORDER;
        try {
            dsl.insertInto(NOTIFICATIONS)
                    .set(ID, UuidBytes.toBytes(noticeId))
                    .set(TENANT_ID, notice.tenantId())
                    .set(RECIPIENT_ID, UuidBytes.toBytes(notice.recipientId().uuid()))
                    .set(DEDUPE_KEY, dedupeKey)
                    .set(KIND, notice.templateKey())
                    .set(TITLE_CIPHERTEXT, cipher.encrypt(title, aad(noticeId, "title")))
                    .set(BODY_CIPHERTEXT, cipher.encrypt(body, aad(noticeId, "body")))
                    .set(MASKED, 0)
                    .set(TARGET_TYPE, targetType)
                    .set(TARGET_ID, UuidBytes.toBytes(notice.relatedId().uuid()))
                    .set(CREATED_AT, CommerceValues.utc(notice.at()))
                    .execute();
        } catch (RuntimeException ex) {
            // 非 1062（连接失败、约束外的 SQL 错误…）原样上抛：那是写入根本没发生，
            // 翻译成"撞上非去重键"会把故障伪装成一次可忽略的冲突。
            if (!CommerceValues.isDuplicateKey(ex)) {
                throw ex;
            }
            // 只收敛数据库点名的那把去重键：uk_notification_dedupe 命中 = 同一订单同一模板已通知过。
            // 其余 1062（尤其 PRIMARY）照抛——那说明 noticeId 被复用，是调用方 bug，
            // 把它当成"已通知过"就会留下"少了一条通知"这个查不出来的现象。
            if (CommerceValues.conflictsOn(ex, UK_NOTIFICATION_DEDUPE)) {
                return;
            }
            throw ErrorCode.CONFLICT.of("通知写入撞上非去重键 "
                    + CommerceValues.conflictKey(ex) + ": " + CommerceValues.duplicateKeyDetail(ex));
        }
    }

    /** 与平台收件箱网关同一 AAD 方案：{@code notification:<id>:title|body}，读侧才能解密。 */
    static String aad(String noticeId, String column) {
        return "notification:" + noticeId + ":" + column;
    }

    /** 占位符替换：{key} 形式，未知占位原样保留（不吞文本）。 */
    static String render(String template, java.util.Map<String, String> params) {
        String rendered = template;
        for (java.util.Map.Entry<String, String> entry : params.entrySet()) {
            rendered = rendered.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return rendered;
    }

    /** 参数表的 JSON 序列化（排序键保证同参数同字节，便于排查与测试断言）。 */
    private static final class Json {

        private Json() {
        }

        static byte[] params(java.util.Map<String, String> params) {
            StringBuilder json = new StringBuilder("{");
            boolean first = true;
            for (java.util.Map.Entry<String, String> entry : new java.util.TreeMap<>(params).entrySet()) {
                if (!first) {
                    json.append(',');
                }
                first = false;
                json.append(quote(entry.getKey())).append(':').append(quote(entry.getValue()));
            }
            return json.append('}').toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }

        private static String quote(String value) {
            String escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
            return "\"" + escaped + "\"";
        }
    }
}
