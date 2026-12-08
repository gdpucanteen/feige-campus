package com.feige.v2.kernel.observability;

import java.time.Duration;

/**
 * V2 业务指标端口。领域模块只依赖这些语义事件，不依赖 Micrometer 或 Spring。
 */
public interface V2Metrics {

    void contentRead(String surface);

    void contentVisibilityDenied();

    void cursorDecodeFailure();

    void ledgerImbalance();

    void paymentCallbackReceived(String channel);

    void paymentCallbackSignatureFailure(String channel);

    void tenantMismatch();

    void wsDelivery(String kind, Duration latency);

    void wsOnlineSessions(int count);

    /** 二手商品发布结果（outcome：ok / not_certified / quota_exceeded）。 */
    void secondhandListingPublish(String outcome);

    /** 到期超额处理自动下架件数（DELIST_OLDEST 策略，KEEP_ALL 恒不发）。 */
    void secondhandQuotaGuardDelist(long count);

    /** 到期超额处理单租户处理失败计数（原先异常只落日志、无告警面）。 */
    void secondhandQuotaGuardFailure();

    /**
     * 到期超额处理单轮触及 200 卖家上限（{@code truncated=true}）：超出的卖家本轮不处理。
     * 此前只落 log.info，注释自己写着「必须显式暴露（避免静默漏处理造成长期饥饿）」却没有
     * 任何告警面（台账 O-04 同族条）。每发生一轮计一次。
     */
    void secondhandQuotaGuardTruncated();

    /** 二手 360° 档案查看（查看即审计的观测面，与访问审计表同源）。 */
    void secondhandProfileAccessed();

    /** 发帖结果（result：success / failure；anonymous：是否匿名发布，观测匿名占比）。 */
    void contentPublish(String result, boolean anonymous);

    /** 跑腿下单结果（result：success / failure）。 */
    void errandOrderCreate(String result);

    /**
     * 跑腿单成功创建时的来源类型（sourceKind：NONE / SECONDHAND_ORDER）。
     *
     * <p>只在下单成功时计数，所以它同时是**分子和分母**：来源渗透率 =
     * {@code SECONDHAND_ORDER} 的增量 / 全部增量。NONE 不能省——省掉它就只能看到
     * "二手来源叫了多少单"，看不到"占全部单的多少"。
     */
    void errandSourceOrder(String sourceKind);

    /**
     * 同源去重命中：同一笔来源交易已有在途跑腿单，本次发单被 409 拦下（V154）。
     *
     * <p>它是"发单人以为能再叫一单"的可见面：命中率高说明入口没有把"已有在途单"
     * 说清楚，而不是用户在乱点。
     */
    void errandSourceDuplicateBlocked();

    /**
     * 对手方接单拦截命中：来源交易的买卖双方之一，去接同一笔交易产生的跑腿单被拒（V154）。
     *
     * <p>与"自己接自己发布的单"（自买自送）同族，但这一条是来源联动特有的伪装形态：
     * 买家接卖家叫的单，钱在他自己兜里转一圈。命中即有人在尝试，值得有读数。
     */
    void errandSourceCounterpartyRejected();

    /** 登录结果（method：wechat / password；result：success / failure）。 */
    void authLogin(String method, String result);

    /** 骑手认证审批结果（result：approved / denied）。 */
    void riderApproval(String result);

    /** 支付回调业务处理结果（channel：wechat；result：success / failure）。 */
    void paymentCallbackResult(String channel, String result);

    /** 内容人工审核结论（result：approved / rejected）；未下结论（权限/CAS冲突）不计入。 */
    void contentReview(String result);

    /** 评论/楼中楼发表结果（result：success / failure；anonymous：是否匿名，观测匿名占比）；幂等重放早退不计新成功。 */
    void commentCreate(String result, boolean anonymous);

    /** 表态成功次数（kind：like / bookmark / other；result：success）。 */
    void reaction(String kind, String result);

    /** 展示数修正命令（targetType: CONTENT/COMMENT；outcome: success/conflict/failure）。 */
    void reactionDisplayAdjustment(String targetType, String outcome);

    /** 评论置顶命令（source: AUTHOR/ADMIN；action: PIN/UNPIN/DEACTIVATE；outcome: success/conflict/failure）。 */
    void commentPin(String source, String action, String outcome);

    /** 二手退款申请结果（result：success / failure）。 */
    void refundRequest(String result);

    /** 通知落库成功次数（type：通知动作名如 COMMENT/LIKE/FOLLOW；result：success）。 */
    void notificationSend(String type, String result);

    /** 关注/取关成功次数（action：follow / unfollow；result：success）。 */
    void followAction(String action, String result);

    /** 搜索请求次数（scope：content）。 */
    void search(String scope);

    /** 账本分录写入（sourceType/direction 来自分录本身，不猜）。 */
    void ledgerEntry(String sourceType, String direction);

    /** 余额非负守卫拒绝次数（kind：账户类型）。 */
    void ledgerBalanceNegative(String kind);

    /** 对账差异检出（kind：差异类型）。 */
    void reconciliationDifference(String kind);

    /** 幂等重放命中（scope：money/commerce/content/social/identity）。 */
    void idempotentReplay(String scope);

    /** 业务配额拒绝（kind：业务配额种类）。 */
    void quotaExceeded(String kind);

    /** durable_job 单次执行耗时（与 job_run_history.duration_ms 同口径）。 */
    void durableJobDuration(String jobType, Duration duration);

    /**
     * durable_job FAILED 行被同键重排复活（attempts 归零、重拿全部重试预算）。
     * 复活即外呼预算重置：渠道持续拒绝时同一业务键会以退避节奏无限重烧预算，
     * 此前这一事实只落 SQL 层，没有任何信号面（台账 O-02）。仅真正复活（更新到行）时计数。
     */
    void durableJobRevived(String jobType);

    /** outbox 单条事件的投递尝试次数分布（含首次成功与重试后成功）。 */
    void outboxAttempt(String queueName, int attempts);

    /** 访问策略快照缓存结果（outcome：hit / miss）。 */
    void accessPolicyCache(String outcome);

    /** 外部调用耗时与结果（outcome：success / error / circuit_open）。 */
    void externalCall(String provider, String outcome, Duration duration);

    /** 外部依赖熔断器开合（provider：wechat）。 */
    void externalCallCircuitOpen(String provider, boolean open);

    /** AI 用量计费结果（outcome：CHARGED / REFUNDED）。 */
    void aiUsageCharged(String outcome);

    /** 实时投递退队（reason：no_session / session_gone / queue_full）。 */
    void wsDeliveryDropped(String reason);

    /** 跨实例中转结果（outcome：success / failure / delivered）。 */
    void wsRelayCrossInstance(String outcome);

    /**
     * 媒体上传受理点图片机审结论（CP-04）。outcome：pass（imgSecCheck 通过，自动过审）/
     * risky（微信判违规，留人工）/ error（通道故障，留人工）/ oversize（&gt;1M 大图，留人工）/
     * unsupported（视频/PDF，留人工）/ disabled（开关关闭）/ unavailable（通道未配置）。
     * 后四种是显式降级计数——降级不是放行，媒体仍停在人工审核队列。
     */
    void mediaMachineReview(String outcome);

    static V2Metrics noop() {
        return new V2Metrics() {
            @Override public void contentRead(String surface) { }
            @Override public void contentVisibilityDenied() { }
            @Override public void cursorDecodeFailure() { }
            @Override public void ledgerImbalance() { }
            @Override public void paymentCallbackReceived(String channel) { }
            @Override public void paymentCallbackSignatureFailure(String channel) { }
            @Override public void tenantMismatch() { }
            @Override public void wsDelivery(String kind, Duration latency) { }
            @Override public void wsOnlineSessions(int count) { }
            @Override public void secondhandListingPublish(String outcome) { }
            @Override public void secondhandQuotaGuardDelist(long count) { }
            @Override public void secondhandQuotaGuardFailure() { }
            @Override public void secondhandQuotaGuardTruncated() { }
            @Override public void secondhandProfileAccessed() { }
            @Override public void contentPublish(String result, boolean anonymous) { }
            @Override public void errandOrderCreate(String result) { }
            @Override public void errandSourceOrder(String sourceKind) { }
            @Override public void errandSourceDuplicateBlocked() { }
            @Override public void errandSourceCounterpartyRejected() { }
            @Override public void authLogin(String method, String result) { }
            @Override public void riderApproval(String result) { }
            @Override public void paymentCallbackResult(String channel, String result) { }
            @Override public void contentReview(String result) { }
            @Override public void commentCreate(String result, boolean anonymous) { }
            @Override public void reaction(String kind, String result) { }
            @Override public void reactionDisplayAdjustment(String targetType, String outcome) { }
            @Override public void commentPin(String source, String action, String outcome) { }
            @Override public void refundRequest(String result) { }
            @Override public void notificationSend(String type, String result) { }
            @Override public void followAction(String action, String result) { }
            @Override public void search(String scope) { }
            @Override public void ledgerEntry(String sourceType, String direction) { }
            @Override public void ledgerBalanceNegative(String kind) { }
            @Override public void reconciliationDifference(String kind) { }
            @Override public void idempotentReplay(String scope) { }
            @Override public void quotaExceeded(String kind) { }
            @Override public void durableJobDuration(String jobType, Duration duration) { }
            @Override public void durableJobRevived(String jobType) { }
            @Override public void outboxAttempt(String queueName, int attempts) { }
            @Override public void accessPolicyCache(String outcome) { }
            @Override public void externalCall(String provider, String outcome, Duration duration) { }
            @Override public void externalCallCircuitOpen(String provider, boolean open) { }
            @Override public void aiUsageCharged(String outcome) { }
            @Override public void wsDeliveryDropped(String reason) { }
            @Override public void wsRelayCrossInstance(String outcome) { }
            @Override public void mediaMachineReview(String outcome) { }
        };
    }
}
