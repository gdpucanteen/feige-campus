package com.feige.service.domain.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.feige.service.domain.ai.entity.AIToken;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface AITokenMapper extends BaseMapper<AIToken> {

    /**
     * 原子扣减AI积分 — 参数化SQL，防止注入
     * 修复 Sec-C3: 使用 #{param} 参数化替代字符串拼接
     * BUG-1 修复: 表名/列名与真实 schema 对齐（bbs_ai_token, 驼峰列名）
     */
    @Update("UPDATE bbs_ai_token SET tokenNum = tokenNum - #{amount}, " +
            "totalConsume = totalConsume + #{amount}, " +
            "updateTime = NOW() " +
            "WHERE userId = #{userId} AND tokenNum >= #{amount}")
    int consumeToken(@Param("userId") String userId, @Param("amount") int amount);

    /**
     * S9修复: 原子充值AI积分 — 避免 read-modify-write 竞态
     * 如果记录不存在返回0，调用方需先初始化
     * BUG-1 修复: 表名/列名与真实 schema 对齐（bbs_ai_token, 驼峰列名）
     */
    @Update("UPDATE bbs_ai_token SET tokenNum = tokenNum + #{amount}, " +
            "totalRecharge = totalRecharge + #{amount}, " +
            "updateTime = NOW() " +
            "WHERE userId = #{userId}")
    int rechargeToken(@Param("userId") String userId, @Param("amount") int amount);
}
