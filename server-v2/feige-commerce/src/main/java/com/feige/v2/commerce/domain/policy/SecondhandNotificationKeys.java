package com.feige.v2.commerce.domain.policy;

import java.util.List;

/**
 * 二手交易真实会发送的通知模板键（单一事实源）。
 *
 * <p>管理端"通知模板覆盖"允许按模板键覆盖标题/正文，但覆盖是否生效取决于发送侧是否用同一个键发消息：
 * 键写错（多一个字符、少一段）不会报错，只是永远匹配不到 {@link SecondhandGlobalSettings.NotificationTemplates#overrideOf}
 * ——配置存进库、页面也回显，用户却永远收不到改过的文案。所以保存时按本清单校验，未知键直接 400。
 *
 * <p>适配器 {@code com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier} 的文案表由
 * {@code JooqCommerceNotifierKeysTest} 与本清单对账：任何一边新增模板而另一边没跟上，测试立刻红。
 */
public final class SecondhandNotificationKeys {

    /** 订单：创建 / 付款 / 发货 / 完成 / 关闭。 */
    public static final String ORDER_CREATED = "secondhand.order.created";
    public static final String ORDER_PAID = "secondhand.order.paid";
    public static final String ORDER_SHIPPED = "secondhand.order.shipped";
    public static final String ORDER_COMPLETED = "secondhand.order.completed";
    public static final String ORDER_CLOSED = "secondhand.order.closed";

    /** 收藏 / 降价提醒。 */
    public static final String PRICE_DROPPED = "secondhand.price.dropped";
    public static final String WANT_PRICE_DROPPED = "secondhand.want.price_dropped";

    /** 退款：申请 / 通过 / 拒绝 / 买家撤销 / 到账。 */
    public static final String REFUND_REQUESTED = "secondhand.refund.requested";
    public static final String REFUND_APPROVED = "secondhand.refund.approved";
    public static final String REFUND_REJECTED = "secondhand.refund.rejected";
    public static final String REFUND_WITHDRAWN = "secondhand.refund.withdrawn";
    public static final String REFUND_FINAL = "secondhand.refund.final";

    /** 资金托管：放款成功 / 放款失败。 */
    public static final String ESCROW_RELEASED = "secondhand.escrow.released";
    public static final String ESCROW_FAILED = "secondhand.escrow.failed";

    /** 仲裁：发起 / 裁决 / 执行。 */
    public static final String ARBITRATION_FILED = "secondhand.arbitration.filed";
    public static final String ARBITRATION_RULED = "secondhand.arbitration.ruled";
    public static final String ARBITRATION_EXECUTED = "secondhand.arbitration.executed";

    /** 全部可覆盖键，顺序即管理端下拉顺序。 */
    public static final List<String> ALL = List.of(
            ORDER_CREATED, ORDER_PAID, ORDER_SHIPPED, ORDER_COMPLETED, ORDER_CLOSED,
            PRICE_DROPPED, WANT_PRICE_DROPPED,
            REFUND_REQUESTED, REFUND_APPROVED, REFUND_REJECTED, REFUND_WITHDRAWN, REFUND_FINAL,
            ESCROW_RELEASED, ESCROW_FAILED,
            ARBITRATION_FILED, ARBITRATION_RULED, ARBITRATION_EXECUTED);

    private SecondhandNotificationKeys() {
    }

    public static boolean isKnown(String templateKey) {
        return templateKey != null && ALL.contains(templateKey);
    }
}
