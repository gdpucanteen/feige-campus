package com.feige.service.domain.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.feige.service.domain.ai.entity.AIToken;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface AITokenMapper extends BaseMapper<AIToken> {

    /**
     * 原子扣减AI积分 — 参数化SQL，防止注入
     * 修复 Sec-C3: 使用 #{param} 参数化替代字符串拼接
     */
    @Update("UPDATE ai_token SET token_num = token_num - #{amount}, " +
            "total_consume = total_consume + #{amount}, " +
            "update_time = NOW() " +
            "WHERE user_id = #{userId} AND token_num >= #{amount}")
    int consumeToken(@Param("userId") String userId, @Param("amount") int amount);

    /**
     * S9修复: 原子充值AI积分 — 避免 read-modify-write 竞态
     * 如果记录不存在返回0，调用方需先初始化
     */
    @Update("UPDATE ai_token SET token_num = token_num + #{amount}, " +
            "total_recharge = total_recharge + #{amount}, " +
            "update_time = NOW() " +
            "WHERE user_id = #{userId}")
    int rechargeToken(@Param("userId") String userId, @Param("amount") int amount);
}
