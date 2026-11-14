package com.feige.v2.contracts.event;

import java.util.Arrays;
import java.util.List;

/**
 * 事件目录：每个 V2 事件的 owner、schema 版本与投递通道在此登记。
 *
 * <p>资金类（{@link Category#MONEY}）必须走独立队列且失败不得被通知/索引类事件阻塞；
 * 通知、索引、统计类允许丢弃后由对账任务重建，资金类不允许。
 */
public enum EventKind {

    // ---- 资金 / 结算 ----
    PAYMENT_SUCCEEDED("payment.succeeded", 1, "payment_order", "money", Category.MONEY, Priority.CRITICAL),
    PAYMENT_FAILED("payment.failed", 1, "payment_order", "money", Category.MONEY, Priority.CRITICAL),
    REFUND_REQUESTED("refund.requested", 1, "refund_order", "money", Category.MONEY, Priority.CRITICAL),
    REFUND_SUCCEEDED("refund.succeeded", 1, "refund_order", "money", Category.MONEY, Priority.CRITICAL),
    SETTLEMENT_REQUESTED("settlement.requested", 1, "settlement", "money", Category.MONEY, Priority.CRITICAL),
    SETTLEMENT_SUCCEEDED("settlement.succeeded", 1, "settlement", "money", Category.MONEY, Priority.CRITICAL),
    WITHDRAWAL_REQUESTED("withdrawal.requested", 1, "withdrawal", "money", Category.MONEY, Priority.HIGH),
    LEDGER_COMPENSATION_REQUIRED("ledger.compensationRequired", 1, "money_ledger", "money", Category.MONEY, Priority.CRITICAL),

    // ---- 交易状态机 ----
    SECONDHAND_SHIPPED("secondhand.shipped", 1, "secondhand_order", "commerce", Category.TRADE, Priority.HIGH),
    SECONDHAND_COMPLETED("secondhand.completed", 1, "secondhand_order", "commerce", Category.TRADE, Priority.HIGH),
    SECONDHAND_REFUND_FINAL("secondhand.refundFinal", 1, "secondhand_order", "commerce", Category.TRADE, Priority.HIGH),
    ERRAND_ACCEPTED("errand.accepted", 1, "errand_order", "commerce", Category.TRADE, Priority.HIGH),
    ERRAND_DELIVERED("errand.delivered", 1, "errand_order", "commerce", Category.TRADE, Priority.HIGH),
    ERRAND_SETTLEMENT_DUE("errand.settlementDue", 1, "errand_order", "commerce", Category.TRADE, Priority.HIGH),
    ERRAND_AUTO_COMPLETED("errand.autoCompleted", 1, "errand_order", "commerce", Category.TRADE, Priority.HIGH),
    ERRAND_AUTO_COMPLETION_BLOCKED("errand.autoCompletionBlocked", 1, "errand_order", "commerce", Category.TRADE,
            Priority.HIGH),
    ERRAND_DISPUTE_OPENED("errand.disputeOpened", 1, "errand_order", "commerce", Category.TRADE, Priority.HIGH),
    ERRAND_RECEIPT_CODE_LOCKED("errand.receiptCodeLocked", 1, "errand_order", "commerce", Category.TRADE,
            Priority.NORMAL),
    ERRAND_EVIDENCE_REJECTED("errand.evidenceRejected", 1, "errand_evidence", "commerce", Category.TRADE,
            Priority.NORMAL),
    ERRAND_LOCATION_STALE("errand.locationStale", 1, "errand_location_track", "commerce", Category.TRADE,
            Priority.NORMAL),
    /** 骑手资质审批通过（管理端 approve 落库后投递；收件人=骑手本人，通知其可开始接单）。 */
    ERRAND_RIDER_APPROVED("errand.riderApproved", 1, "rider_profile", "commerce", Category.TRADE,
            Priority.HIGH),
    /** 骑手资质驳回（管理端 deny 落库后投递；收件人=骑手本人，通知驳回原因并可补件重提）。 */
    ERRAND_RIDER_DENIED("errand.riderDenied", 1, "rider_profile", "commerce", Category.TRADE,
            Priority.HIGH),
    /**
     * 定向邀约（V175）：管理端点名请某位骑手接单，**不改订单状态**。
     * 收件人=被邀骑手；聚合根是邀约行而不是订单，故 aggregateType 单列，避免与订单状态事件混读。
     */
    ERRAND_RIDER_INVITED("errand.riderInvited", 1, "errand_rider_invite", "commerce", Category.TRADE,
            Priority.HIGH),

    // ---- 内容 / 访问策略 ----
    CONTENT_PUBLISHED("content.published", 1, "content", "content", Category.SEARCH, Priority.NORMAL),
    CONTENT_STATE_CHANGED("content.stateChanged", 1, "content", "content", Category.SEARCH, Priority.NORMAL),
    /** 人工审核结论：收件人=作者本人（消费端按 contentId 回查作者，事件载荷不携带真实用户 ID）。 */
    CONTENT_REVIEWED("content.reviewed", 1, "content", "content", Category.NOTIFY, Priority.NORMAL),
    /**
     * 管理动作（置顶/加精/折叠/隐藏/恢复）触达作者：收件人=作者本人，消费端按 contentId 回查。
     * 与审核结论分属两个事件：文案口径不同，且管理动作可反复发生（幂等令牌带修订号+动作），
     * 不复用 CONTENT_REVIEWED 的"一次性结论"语义。
     */
    CONTENT_MODERATED("content.moderated", 1, "content", "content", Category.NOTIFY, Priority.NORMAL),
    ACCESS_POLICY_CHANGED("accessPolicy.changed", 1, "school_access_policy", "identity", Category.SEARCH, Priority.HIGH),
    STUDENT_VERIFICATION_CHANGED("studentVerification.changed", 1, "student_verification", "identity", Category.CACHE, Priority.HIGH),

    // ---- 通知 / 实时 ----
    NOTIFICATION_ISSUED("notification.issued", 1, "notification", "platform", Category.NOTIFY, Priority.NORMAL),
    CHAT_MESSAGE_ROUTED("chat.messageRouted", 1, "chat_message", "social", Category.NOTIFY, Priority.HIGH),
    REMINDER_DUE("reminder.due", 1, "reminder", "platform", Category.NOTIFY, Priority.NORMAL),

    // ---- 索引 / 统计 / AI ----
    SEARCH_INDEX_UPSERT("search.indexUpsert", 1, "content", "platform", Category.SEARCH, Priority.LOW),
    SEARCH_INDEX_DELETE("search.indexDelete", 1, "content", "platform", Category.SEARCH, Priority.LOW),
    STATS_COUNTER_INCREMENTED("stats.counterIncremented", 1, "stats", "platform", Category.STATS, Priority.LOW),
    AI_USAGE_CHARGED("ai.usageCharged", 1, "ai_usage", "platform", Category.MONEY, Priority.HIGH),
    AI_USAGE_REFUNDED("ai.usageRefunded", 1, "ai_usage", "platform", Category.MONEY, Priority.HIGH),

    // ---- 页面 / 运营 ----
    PAGE_RELEASE_REQUESTED("page.releaseRequested", 1, "page_template", "platform", Category.JOB, Priority.NORMAL),
    ANNOUNCEMENT_PUBLISHED("announcement.published", 1, "announcement", "platform", Category.NOTIFY, Priority.NORMAL);

    /**
     * 事件分类决定队列与失败策略。
     *
     * <p>命名规则放在这里而不是散在各调用点：{@code docker-v2/rabbitmq/definitions.json} 里的队列名、
     * 死信路由键与 {@code DeadLetterReplayService} 重驱时定位的 DLQ 必须是同一个名字，
     * 由 {@link #queueName()} / {@link #deadLetterQueueName()} 单点持有，两侧才能互相对账。
     */
    public enum Category {
        MONEY, TRADE, NOTIFY, SEARCH, CACHE, STATS, AI, JOB;

        /** 工作队列名：与 definitions.json 的声明同源。 */
        public String queueName() {
            return "feige.v2." + name().toLowerCase() + ".queue";
        }

        /** 该分类的死信队列名，同时是 definitions.json 里 DLX 绑定的路由键。 */
        public String deadLetterQueueName() {
            return "feige.v2." + name().toLowerCase() + ".dlq";
        }
    }

    public enum Priority {
        CRITICAL, HIGH, NORMAL, LOW
    }

    private final String eventType;
    private final int eventVersion;
    private final String aggregateType;
    private final String producer;
    private final Category category;
    private final Priority priority;

    EventKind(String eventType, int eventVersion, String aggregateType, String producer,
              Category category, Priority priority) {
        this.eventType = eventType;
        this.eventVersion = eventVersion;
        this.aggregateType = aggregateType;
        this.producer = producer;
        this.category = category;
        this.priority = priority;
    }

    public String eventType() {
        return eventType;
    }

    public int eventVersion() {
        return eventVersion;
    }

    public String aggregateType() {
        return aggregateType;
    }

    public String producer() {
        return producer;
    }

    public Category category() {
        return category;
    }

    public Priority priority() {
        return priority;
    }

    /** 资金与交易事件失败必须重放且不得丢失；其余类别可在对账后重建。 */
    public boolean requiresDurableDelivery() {
        return category == Category.MONEY || category == Category.TRADE;
    }

    public String queueName() {
        return category.queueName();
    }

    public static EventKind resolve(String eventType, int eventVersion) {
        List<EventKind> matches = Arrays.stream(values())
                .filter(kind -> kind.eventType.equals(eventType) && kind.eventVersion == eventVersion)
                .toList();
        if (matches.size() != 1) {
            throw new IllegalArgumentException("未登记的事件: " + eventType + "@" + eventVersion);
        }
        return matches.get(0);
    }
}
