package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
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
            java.util.Map.entry("secondhand.meeting.proposed", new String[]{"收到面交改约建议", "订单 {orderNo} 的对方提出了新的面交安排，请查看并选择接受或拒绝"}),
            java.util.Map.entry("secondhand.meeting.accepted", new String[]{"面交改约已确认", "订单 {orderNo} 的双方已确认新的面交安排"}),
            java.util.Map.entry("secondhand.meeting.rejected", new String[]{"面交改约未通过", "订单 {orderNo} 的对方拒绝了面交改约建议，你可以重新提出建议"}),
            java.util.Map.entry("secondhand.meeting.withdrawn", new String[]{"面交改约建议已撤回", "订单 {orderNo} 的面交改约建议已由发起方撤回，当前预约未变"}),
            java.util.Map.entry("secondhand.meeting.expired", new String[]{"面交改约建议已过期", "订单 {orderNo} 的面交改约建议已过期，当前预约未变"}),
            java.util.Map.entry("secondhand.meeting.unavailable",
                    new String[]{"面交预约地点已不可用", "订单 {orderNo} 的预约地点或时段已不可用，请在订单内与对方重新约定"}),
            java.util.Map.entry("secondhand.order.closed", new String[]{"订单已关闭", "订单 {orderNo} 已关闭"}),
            java.util.Map.entry("secondhand.price.dropped", new String[]{"商品已降价", "订单 {orderNo} 的商品已降价"}),
            java.util.Map.entry("secondhand.want.price_dropped",
                    new String[]{"你想要的商品降价了", "《{title}》现在售价 {priceLabel}，快来看看"}),
            java.util.Map.entry(com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED,
                    new String[]{"你订阅的商品降价了", "《{title}》现价 {priceLabel}，你可以前往查看商品。"}),
            java.util.Map.entry(com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.SALE_REMINDER,
                    new String[]{"请确认商品是否仍在售", "请打开商品选择仍在售、下架或标记线下售出"}),
            java.util.Map.entry(com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.SALE_EXPIRY_WARNING,
                    new String[]{"商品即将到期隐藏", "请在 {deadline} 前确认仍在售，逾期可能从公开列表隐藏。"}),
            java.util.Map.entry(com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.SALE_EXPIRED,
                    new String[]{"商品已到期隐藏", "可打开商品重新上架，已有聊天和订单仍可查看。"}),
            java.util.Map.entry(com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.SALE_TAKEDOWN,
                    new String[]{"商品已违规下架", "该商品已停止公开展示，原订单仍可查看和处理。"}),
            java.util.Map.entry(com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.STOCK_RESTORED,
                    new String[]{"商品恢复在售", "你订阅的商品已有可售库存，可打开查看当前状态。"}),
            java.util.Map.entry(com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.CAMPAIGN_START,
                    new String[]{"你订阅的校园专题开始了", "专题《{title}》现已开始，点击查看活动内容。"}),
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
            java.util.Map.entry("errand.order.urged",
                    new String[]{"用户正在等待你的跑腿服务", "发单人已催单（第 {urgeCount} 次），请尽快更新履约进度"}),
            java.util.Map.entry("errand.order.picked", new String[]{"骑手已取货", "订单 {orderNo} 骑手已取货"}),
            java.util.Map.entry("errand.order.picked-up", new String[]{"骑手已取货", "订单 {orderNo} 骑手已取货"}),
            java.util.Map.entry("errand.handoff.offered",
                    new String[]{"有骑手邀请你承接订单", "订单 {orderNo} 有新的骑手交接邀请，请及时确认"}),
            java.util.Map.entry("errand.handoff.confirmed",
                    new String[]{"骑手交接已完成", "订单 {orderNo} 已由新的骑手继续履约"}),
            java.util.Map.entry("errand.handoff.withdrawn",
                    new String[]{"骑手交接邀请已撤回", "订单 {orderNo} 的交接邀请已由发起骑手撤回"}),
            java.util.Map.entry("errand.order.delivered", new String[]{"订单已送达", "订单 {orderNo} 已送达，请确认"}),
            java.util.Map.entry("errand.order.released", new String[]{"跑腿货款已结算", "订单 {orderNo} 的货款已结算"}),
            java.util.Map.entry("errand.order.expired", new String[]{"订单已过期", "订单 {orderNo} 超时未接单，已关闭"}),
            java.util.Map.entry("errand.order.admin-cancelled",
                    new String[]{"跑腿订单已由平台取消", "订单 {orderNo} 已由平台取消，请查看订单详情了解后续处理"}),
            java.util.Map.entry("errand.refund.final", new String[]{"退款已完成", "订单 {orderNo} 已退款"}),
            java.util.Map.entry("errand.refund.failed",
                    new String[]{"退款仍在处理中", "订单 {orderNo} 的退款暂未完成，平台将继续重试或人工处理"}),
            java.util.Map.entry("errand.rider.defaulted", new String[]{"骑手违约", "订单 {orderNo} 的骑手未按时履约"}),
            java.util.Map.entry("errand.settlement.done", new String[]{"跑腿结算完成", "订单 {orderNo} 已完成结算"}),
            java.util.Map.entry("errand.settlement.failed",
                    new String[]{"跑腿结算失败", "订单 {orderNo} 的结算失败，平台将自动重试"}),
            java.util.Map.entry("errand.dispute.opened", new String[]{"争议已开启", "订单 {orderNo} 已开启争议"}),
            java.util.Map.entry("errand.dispute.post-sale.opened",
                    new String[]{"跑腿订单进入售后争议", "订单 {orderNo} 已发起售后争议，请配合处理"}),
            java.util.Map.entry("errand.dispute.resolved",
                    new String[]{"跑腿争议已有裁决", "订单 {orderNo} 的争议已处理，请查看订单详情"}),
            java.util.Map.entry("errand.dispute.postsale.resolved",
                    new String[]{"跑腿售后争议已有裁决", "订单 {orderNo} 的售后争议已处理，请查看订单详情"}),
            java.util.Map.entry("errand.auto-completed", new String[]{"订单已自动完成", "订单 {orderNo} 已到期自动完成"}),
            java.util.Map.entry("errand.auto-completion.blocked",
                    new String[]{"自动完成被阻断", "订单 {orderNo} 自动完成被阻断，请查看详情"}),
            // V155 来源失效补偿：第二句刻意写清"钱怎么办"，避免用户以为要自己去找客服要钱。
            java.util.Map.entry("errand.source-invalidated",
                    new String[]{"跑腿订单已关闭", "订单 {orderNo} 因来源交易退款已关闭，跑腿费将原路退回"}),
            java.util.Map.entry("errand.source-refunded-pending",
                    new String[]{"来源交易已退款，配送待处置",
                            "订单 {orderNo} 的来源交易已退款；你已在履约，请联系客服处理补偿"}),
            // 两个真实发送却漏登记文案的键（此前收件人看到原始 kind + 参数 JSON）：二手额度保护告警、
            // 退款命令渠道失败。管理端"通知模板覆盖"同样允许覆盖它们（ALL 清单已同步）。
            java.util.Map.entry("secondhand.quota-guard",
                    new String[]{"发布额度提醒", "你的校园二手发布额度已调整，请查看发布页最新额度"}),
            java.util.Map.entry("secondhand.legacy.comment",
                    new String[]{"历史匿名留言待处理", "你有一条历史匿名商品留言仅自己可见，可前往个人页检查或删除"}),
            java.util.Map.entry("secondhand.legacy.listing",
                    new String[]{"历史匿名商品待处理", "你有一件历史匿名商品目前仅自己可见，请前往我的商品查看并选择后续处理"}),
            java.util.Map.entry("forum.legacy.comment",
                    new String[]{"历史匿名评论待处理", "你有历史匿名论坛评论或回复仅自己可见，可前往个人页检查或删除"}),
            java.util.Map.entry("secondhand.refund.failed",
                    new String[]{"退款处理失败", "订单 {orderNo} 的退款处理失败，平台将自动重试或人工介入"}));

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    /**
     * 后台"通知模板覆盖"消费口（2026-11-15 接线）：此前这条发送路径从不读覆盖——管理员改了
     * 14 个键的文案，保存成功、页面回显、审计落库，用户收到的永远是内置文案。现在渲染前先查覆盖，
     * 覆盖命中则整体替换内置文案（title 必有；body 缺席回落内置正文，与
     * {@code TradeOrderNotificationHandler} 同一口径）；未配置/查询失败一律内置文案兜底，不阻塞发送。
     */
    private final com.feige.v2.commerce.port.SecondhandNotificationTemplatePort templateOverrides;
    private final NotificationApplicationService platformNotifications;

    /** 本适配器认识的全部模板键；供 {@code JooqCommerceNotifierKeysTest} 与领域清单对账。 */
    static java.util.Set<String> copyKeys() {
        return COPY.keySet();
    }

    public JooqCommerceNotifier(DSLContext dsl, AesGcmCipher cipher) {
        this(dsl, cipher, null);
    }

    public JooqCommerceNotifier(DSLContext dsl, AesGcmCipher cipher,
                                com.feige.v2.commerce.port.SecondhandNotificationTemplatePort templateOverrides) {
        this(dsl, cipher, templateOverrides, null);
    }

    public JooqCommerceNotifier(DSLContext dsl, AesGcmCipher cipher,
                                com.feige.v2.commerce.port.SecondhandNotificationTemplatePort templateOverrides,
                                NotificationApplicationService platformNotifications) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.templateOverrides = templateOverrides;
        this.platformNotifications = platformNotifications;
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
        String target = (NotificationPort.TARGET_LEGACY_COMMENT.equals(notice.targetType())
                || NotificationPort.TARGET_LEGACY_LISTING.equals(notice.targetType())
                || NotificationPort.TARGET_LEGACY_FORUM_COMMENT.equals(notice.targetType()))
                ? java.util.HexFormat.of().withUpperCase().formatHex(
                        UuidBytes.toBytes(notice.relatedId().uuid()))
                : notice.relatedId().value();
        String dedupeKey = notice.templateKey() + ":" + notice.targetType() + ":" + target;
        if (NotificationPort.TARGET_LEGACY_COMMENT.equals(notice.targetType())
                || NotificationPort.TARGET_LEGACY_LISTING.equals(notice.targetType())
                || NotificationPort.TARGET_LEGACY_FORUM_COMMENT.equals(notice.targetType())) {
            int ordinal;
            try {
                ordinal = Integer.parseInt(notice.params().getOrDefault("_legacyReminderOrdinal", "1"));
            } catch (NumberFormatException invalid) {
                throw ErrorCode.VALIDATION_FAILED.of("历史匿名提醒序号无效");
            }
            if (ordinal < 1 || ordinal > 10) throw ErrorCode.VALIDATION_FAILED.of("历史匿名提醒序号无效");
            dedupeKey += ":reminder:" + ordinal;
        }
        String dedupeDiscriminator = notice.params().get("_dedupeDiscriminator");
        if (dedupeDiscriminator != null) {
            dedupeKey += ":" + com.feige.v2.commerce.domain.support.Invariant.requireText(
                    dedupeDiscriminator, ErrorCode.VALIDATION_FAILED, "通知去重区分符不能为空");
        }
        if (dedupeKey.length() > DEDUPE_WIDTH) {
            throw ErrorCode.VALIDATION_FAILED.of("通知去重键超过 " + DEDUPE_WIDTH + " 字符列宽: " + dedupeKey);
        }
        String noticeId = PublicId.random().value();
        // 渲染优先级（2026-11-15）：后台覆盖 > 内置文案表 > 未知键回退（kind 作标题、参数 JSON 作正文）。
        // 覆盖查询失败按未配置处理（内置文案兜底），通知发送不得被配置读取故障阻塞。
        String[] copy = COPY.get(notice.templateKey());
        java.util.Map<String, String> renderParams = notice.params().entrySet().stream()
                .filter(entry -> !entry.getKey().startsWith("_legacy")
                        && !entry.getKey().equals("_dedupeDiscriminator"))
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        java.util.Map.Entry::getKey, java.util.Map.Entry::getValue));
        var override = overrideOf(notice.tenantId(), notice.recipientId(), notice.templateKey());
        String title = override != null
                ? render(override.title(), renderParams)
                : copy == null ? notice.templateKey() : render(copy[0], renderParams);
        String body = override != null
                ? (override.body() == null
                        ? (copy == null ? new String(Json.params(renderParams), java.nio.charset.StandardCharsets.UTF_8)
                        : render(copy[1], renderParams))
                        : render(override.body(), renderParams))
                : copy == null
                ? new String(Json.params(renderParams), java.nio.charset.StandardCharsets.UTF_8)
                : render(copy[1], renderParams);
        if (platformNotifications != null && isOptionalSecondhandReminder(notice.templateKey())) {
            notifyOptionalReminder(notice, title, body, dedupeDiscriminator);
            return;
        }
        if (platformNotifications != null && isSecondhandTransactionNotice(notice.templateKey())) {
            notifySecondhandTransaction(notice, title, body, dedupeDiscriminator);
            return;
        }
        String responseDeadline = notice.params().get("responseDeadline");
        if (dedupeDiscriminator != null && dedupeDiscriminator.startsWith("overdue:") && responseDeadline != null) {
            var deadline = java.time.Instant.parse(responseDeadline).atZone(java.time.ZoneId.of("Asia/Shanghai"))
                    .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm 'UTC+08:00'"));
            body += "。请在 " + deadline + " 前处理。逾期未处理的历史内容将按学校规则进入软删除，平台保留审计记录。";
        }
        String targetType = NotificationPort.TARGET_CAMPAIGN.equals(notice.targetType())
                ? NotificationPort.TARGET_CAMPAIGN
                : NotificationPort.TARGET_LISTING.equals(notice.targetType())
                ? TARGET_TYPE_LISTING : NotificationPort.TARGET_LEGACY_COMMENT.equals(notice.targetType())
                        ? NotificationPort.TARGET_LEGACY_COMMENT
                        : NotificationPort.TARGET_LEGACY_LISTING.equals(notice.targetType())
                                ? NotificationPort.TARGET_LEGACY_LISTING
                                : NotificationPort.TARGET_LEGACY_FORUM_COMMENT.equals(notice.targetType())
                                        ? NotificationPort.TARGET_LEGACY_FORUM_COMMENT : TARGET_TYPE_ORDER;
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

    private static boolean isOptionalSecondhandReminder(String templateKey) {
        return com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED
                        .equals(templateKey)
                || com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.STOCK_RESTORED
                        .equals(templateKey)
                || com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.CAMPAIGN_START.equals(templateKey);
    }

    private static boolean isSecondhandTransactionNotice(String templateKey) {
        return templateKey.startsWith("secondhand.order.")
                || templateKey.startsWith("secondhand.meeting.")
                || templateKey.startsWith("secondhand.refund.")
                || templateKey.startsWith("secondhand.escrow.")
                || templateKey.startsWith("secondhand.arbitration.");
    }

    private void notifyOptionalReminder(Notice notice, String title, String body, String discriminator) {
        String source = notice.tenantId() + ":" + notice.recipientId().value() + ":" + notice.templateKey()
                + ":" + notice.relatedId().value() + ":" + Objects.toString(discriminator, "");
        String sourceEventId = UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8)).toString();
        String route = NotificationPort.TARGET_CAMPAIGN.equals(notice.targetType())
                ? "/v2/pages-trade/secondhand-campaign/index?campaignKey="
                        + java.net.URLEncoder.encode(notice.params().get("campaignKey"), StandardCharsets.UTF_8)
                        + "&__lc=native"
                : "/v2/pages-trade/secondhand-order/index?listingId="
                        + notice.relatedId().value() + "&__lc=native";
        platformNotifications.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                notice.tenantId(), notice.recipientId(), null, "SECONDHAND_OPTIONAL_REMINDER", notice.templateKey(),
                notice.targetType(), notice.relatedId(), null, sourceEventId, title, body, route, null, null,
                Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE, NotificationDelivery.Channel.WECHAT_OFFICIAL),
                null, discriminator));
    }

    private void notifySecondhandTransaction(Notice notice, String title, String body, String discriminator) {
        String dedupeKey = notice.templateKey() + ":" + notice.targetType() + ":" + notice.relatedId().value()
                + (discriminator == null ? "" : ":" + discriminator);
        String sourceEventId = UUID.nameUUIDFromBytes(
                (notice.tenantId() + ":" + notice.recipientId().value() + ":" + dedupeKey)
                        .getBytes(StandardCharsets.UTF_8)).toString();
        String route = "/v2/pages-trade/secondhand-order/index?id="
                + java.net.URLEncoder.encode(notice.relatedId().value(), StandardCharsets.UTF_8)
                + "&__lc=native";
        platformNotifications.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                notice.tenantId(), notice.recipientId(), null, notice.templateKey(), "TRADE_ORDER",
                "SECONDHAND_ORDER", notice.relatedId(), null, sourceEventId, title, body, route, null, null,
                Set.of(NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL),
                null, discriminator).withDeferredExternalDelivery());
    }

    /** 与平台收件箱网关同一 AAD 方案：{@code notification:<id>:title|body}，读侧才能解密。 */
    static String aad(String noticeId, String column) {
        return "notification:" + noticeId + ":" + column;
    }

    /** 覆盖查找：端口未装配/未配置/查询异常一律 null（内置文案兜底），与 Handler 同一口径。 */
    private com.feige.v2.commerce.port.SecondhandNotificationTemplatePort.Override overrideOf(
            long tenantId, PublicId recipientId, String templateKey) {
        if (templateOverrides == null) {
            return null;
        }
        try {
            return templateOverrides.find(tenantId, recipientId, templateKey).orElse(null);
        } catch (RuntimeException failure) {
            return null;
        }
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
