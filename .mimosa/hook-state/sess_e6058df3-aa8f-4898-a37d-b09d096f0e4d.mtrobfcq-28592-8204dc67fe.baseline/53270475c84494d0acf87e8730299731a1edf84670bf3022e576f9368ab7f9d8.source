package com.feige.service.domain.ai.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.ai.entity.AIToken;

/**
 * AI Token服务
 * 管理用户AI积分余额
 */
public interface AITokenService extends IService<AIToken> {

    /**
     * 获取用户AI积分
     */
    AIToken getAITokenByUserId(String userId);

    /**
     * 消耗AI积分
     */
    boolean consumeToken(String userId, int amount);

    /**
     * Bug #222: 带幂等key的扣分方法，防止重试导致重复扣分
     * @param userId 用户ID
     * @param amount 扣分数量
     * @param idempotencyKey 幂等键（如订单号/请求ID）
     * @return 是否扣分成功
     */
    boolean consumeTokenIdempotent(String userId, int amount, String idempotencyKey);

    /**
     * 充值AI积分
     */
    AIToken rechargeToken(String userId, int amount, String orderNum);

    /**
     * BUG-002/协调点4: 获取AI Token统计数据
     * @return 包含总用户数、总充值、总消耗、活跃用户数等统计信息
     */
    java.util.Map<String, Object> getStats();
}
