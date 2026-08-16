package com.feige.common.event;

/**
 * 积分兑换事件 — 由 Trade 上下文(ExchangeService)发布，由 Social 上下文(ScoreRecordService)监听
 * <p>
 * ARCH-006修复: 解决 ExchangeServiceImpl 跨上下文直接调用 ScoreRecordService 的耦合问题
 * 兑换完成后发布此事件，ScoreRecordService 监听此事件执行积分扣减
 * </p>
 *
 * @param userId      用户ID
 * @param points      扣减积分数量
 * @param reason      扣减原因
 * @param sourceId    来源ID（如兑换商品ID）
 * @param sourceType  来源类型（如 "EXCHANGE"）
 */
public class ScoreRedeemEvent extends DomainEvent {

    private final String userId;
    private final int points;
    private final String reason;
    private final String sourceId;
    private final String sourceType;

    public ScoreRedeemEvent(String userId, int points, String reason, String sourceId, String sourceType) {
        this.userId = userId;
        this.points = points;
        this.reason = reason;
        this.sourceId = sourceId;
        this.sourceType = sourceType;
    }

    public String getUserId() { return userId; }
    public int getPoints() { return points; }
    public String getReason() { return reason; }
    public String getSourceId() { return sourceId; }
    public String getSourceType() { return sourceType; }
}
