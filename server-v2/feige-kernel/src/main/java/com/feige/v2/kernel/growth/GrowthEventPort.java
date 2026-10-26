package com.feige.v2.kernel.growth;

import com.feige.v2.kernel.id.PublicId;

/**
 * 业务点 → 成长体系（积分）的跨模块接线端口。
 *
 * <p>内容 / 社交 / 订单模块不直接依赖 {@code feige-identity}；bootstrap 在装配期注入一个吞异常的
 * 适配器，把调用委派给 {@code GrowthApplicationService}。端口方法的实现方必须吞掉所有
 * {@link RuntimeException}——积分是主业务的附属动作，失败绝不回滚主业务事务。
 *
 * <p>业务方在"事实首次成立"的成功路径调用本端口（发帖落库、评论落库、点赞事实插入、订单完结
 * 状态迁移）。重复调用由业务侧幂等键 / 状态机裁决：同一业务事实不会重复进入这里。
 *
 * <p>{@code reason} 字符串与 {@code GrowthApplicationService.PointReason} 枚举名一一对应；
 * 新增动作时两侧必须同步，适配器用 {@code valueOf} 解析。
 *
 * <p>注：原 {@code adjustCredit}（信用分）随 V115 整体下线，本端口只保留积分接线。
 */
public interface GrowthEventPort {

    /** 空实现：纯业务单测环境零感知；未装配成长能力的部署形态也走这里。 */
    GrowthEventPort NOOP = new GrowthEventPort() {
        @Override
        public void awardPoints(PublicId accountId, String reason, String refType) {
        }
    };

    /**
     * 发放积分。
     *
     * @param accountId 积分归属账号
     * @param reason    动作名，对应 {@code PointReason}（POST/COMMENT/LIKE_GIVEN/LIKE_RECEIVED/...）
     * @param refType   业务引用，形如 {@code content:<contentId>} / {@code errand:<orderId>}，便于溯源
     */
    void awardPoints(PublicId accountId, String reason, String refType);
}
