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
     * 充值AI积分
     */
    AIToken rechargeToken(String userId, int amount, String orderNum);
}
