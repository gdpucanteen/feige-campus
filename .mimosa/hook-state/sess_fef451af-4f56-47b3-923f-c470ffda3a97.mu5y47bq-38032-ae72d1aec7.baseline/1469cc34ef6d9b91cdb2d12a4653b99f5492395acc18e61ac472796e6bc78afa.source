package com.feige.service.domain.payment.service;

import com.feige.service.domain.payment.entity.PayRecord;

/**
 * 支付记录服务（payment 限界上下文）
 * 对外暴露支付记录的查询与关联标记能力，供其他限界上下文（如 user 会员激活）通过服务调用，
 * 避免跨上下文直接访问 PayRecordMapper。
 */
public interface PayRecordService {

    /**
     * 按订单号与用户查询支付记录
     */
    PayRecord getByOrderNum(String orderNum, String userId);

    /**
     * 原子抢占订单：仅当 relatedId 为空时将其设置为 claimMark（CAS，防止重复使用）
     *
     * @return 抢占成功返回 true，订单已被使用或不存在返回 false
     */
    boolean claimIfUnused(String orderNum, String userId, String claimMark);

    /**
     * 持久化支付记录的关联ID（relatedId）与更新时间
     */
    void saveRelatedId(PayRecord payRecord);

    /**
     * 是否存在指定用户对某订单类型/关联对象的已支付(PAID)记录。
     * V2复审修复: 供跨限界上下文（如 social 付费活动报名校验）通过服务门面调用，
     * 避免直接依赖 PayRecordMapper 破坏 payment 限界。
     *
     * @param userId    支付用户
     * @param orderType 订单类型（如 SIGNUP）
     * @param relatedId 关联对象ID（如活动id）
     * @return 存在PAID记录返回 true
     */
    boolean hasPaidRecord(String userId, String orderType, String relatedId);

    /**
     * 是否存在指定用户对某订单类型/关联对象的已支付(PAID)记录，且金额与 expectedAmount 等额。
     * F-1修复(dim-consistency): 付费报名活动仅凭"存在 PAID 记录"放行会被历史低价单
     * （如 0.01 元攻击单）绕过押金校验锁名额，报名侧必须同时匹配金额。
     * 金额比较使用 BigDecimal.compareTo（等额即可，不要求 scale 一致）。
     *
     * @param userId         支付用户
     * @param orderType      订单类型（如 SIGNUP）
     * @param relatedId      关联对象ID（如活动id）
     * @param expectedAmount 期望金额（业务侧服务端定价，如活动押金）
     * @return 存在PAID且金额等额的记录返回 true
     */
    boolean hasPaidRecordWithAmount(String userId, String orderType, String relatedId,
                                    java.math.BigDecimal expectedAmount);
}
