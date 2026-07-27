package com.feige.service.domain.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.ai.entity.AIToken;
import com.feige.service.domain.ai.mapper.AITokenMapper;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Slf4j
@Service
public class AITokenServiceImpl extends ServiceImpl<AITokenMapper, AIToken> implements AITokenService {

    @Override
    public AIToken getAITokenByUserId(String userId) {
        if (userId == null) {
            return null;
        }
        AIToken token = getOne(new LambdaQueryWrapper<AIToken>()
                .eq(AIToken::getUserId, userId));
        if (token == null) {
            // 自动创建初始Token记录
            token = new AIToken();
            token.setId(IdUtils.generateId());
            token.setUserId(userId);
            token.setTokenNum(10); // 新用户赠送10积分
            token.setTotalRecharge(BigDecimal.ZERO);
            token.setTotalConsume(BigDecimal.ZERO);
            token.setCreateTime(LocalDateTime.now());
            token.setUpdateTime(LocalDateTime.now());
            try {
                save(token);
                log.info("AI Token初始化: userId={}, token={}", userId, token.getTokenNum());
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 修复并发竞态: 另一个请求已先创建，重新查询即可
                token = getOne(new LambdaQueryWrapper<AIToken>()
                        .eq(AIToken::getUserId, userId));
            }
        }
        return token;
    }

    @Override
    public boolean consumeToken(String userId, int amount) {
        // 修复 Sec-C3: 使用自定义Mapper方法参数化SQL，避免字符串拼接
        int affected = baseMapper.consumeToken(userId, amount);
        if (affected == 0) {
            // 影响行数=0 说明积分不足或记录不存在
            throw new BusinessException(ErrorCode.AI_TOKEN_INSUFFICIENT, "AI积分不足，请充值");
        }
        log.info("AI积分消耗: userId={}, amount={}", userId, amount);
        return true;
    }

    @Override
    public AIToken rechargeToken(String userId, int amount, String orderNum) {
        // S9修复: 使用原子UPDATE替代 read-modify-write 竞态
        // 先确保记录存在
        AIToken token = getAITokenByUserId(userId);
        if (token == null) {
            token = new AIToken();
            token.setId(IdUtils.generateId());
            token.setUserId(userId);
            token.setTokenNum(0);
            token.setTotalRecharge(BigDecimal.ZERO);
            token.setTotalConsume(BigDecimal.ZERO);
            token.setCreateTime(LocalDateTime.now());
            token.setUpdateTime(LocalDateTime.now());
            save(token);
        }
        // 原子加积分
        baseMapper.rechargeToken(userId, amount);
        log.info("AI积分充值: userId={}, amount={}", userId, amount);
        // 返回最新状态
        return getAITokenByUserId(userId);
    }
}
