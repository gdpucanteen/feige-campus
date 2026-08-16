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
}
