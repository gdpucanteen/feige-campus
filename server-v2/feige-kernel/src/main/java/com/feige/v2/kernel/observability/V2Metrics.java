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

    /** 二手 360° 档案查看（查看即审计的观测面，与访问审计表同源）。 */
    void secondhandProfileAccessed();

    /** 发帖结果（result：success / failure）。 */
    void contentPublish(String result);

    /** 跑腿下单结果（result：success / failure）。 */
    void errandOrderCreate(String result);

    /** 登录结果（method：wechat / password；result：success / failure）。 */
    void authLogin(String method, String result);

    /** 骑手认证审批结果（result：approved / denied）。 */
    void riderApproval(String result);

    /** 支付回调业务处理结果（channel：wechat；result：success / failure）。 */
    void paymentCallbackResult(String channel, String result);

    /** 内容人工审核结论（result：approved / rejected）；未下结论（权限/CAS冲突）不计入。 */
    void contentReview(String result);

    /** 评论/楼中楼发表结果（result：success / failure）；幂等重放早退不计新成功。 */
    void commentCreate(String result);

    /** 表态成功次数（kind：like / bookmark / other；result：success）。 */
    void reaction(String kind, String result);

    /** 二手退款申请结果（result：success / failure）。 */
    void refundRequest(String result);

    /** 通知落库成功次数（type：通知动作名如 COMMENT/LIKE/FOLLOW；result：success）。 */
    void notificationSend(String type, String result);

    /** 关注/取关成功次数（action：follow / unfollow；result：success）。 */
    void followAction(String action, String result);

    /** 搜索请求次数（scope：content）。 */
    void search(String scope);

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
            @Override public void secondhandProfileAccessed() { }
            @Override public void contentPublish(String result) { }
            @Override public void errandOrderCreate(String result) { }
            @Override public void authLogin(String method, String result) { }
            @Override public void riderApproval(String result) { }
            @Override public void paymentCallbackResult(String channel, String result) { }
            @Override public void contentReview(String result) { }
            @Override public void commentCreate(String result) { }
            @Override public void reaction(String kind, String result) { }
            @Override public void refundRequest(String result) { }
            @Override public void notificationSend(String type, String result) { }
            @Override public void followAction(String action, String result) { }
            @Override public void search(String scope) { }
        };
    }
}
