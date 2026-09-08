package com.feige.service.domain.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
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
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Service
public class AITokenServiceImpl extends ServiceImpl<AITokenMapper, AIToken> implements AITokenService {

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;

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
            token.setId(IdUtils.generateOrderedId());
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
        // Bug #223: 校验userId不为空
        if (userId == null || userId.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        // Bug #222: 幂等性校验 — 同一用户同一请求不重复扣分
        // 使用Redis的setIfAbsent实现幂等，key为 userId + amount + 时间窗口
        // 但由于consumeToken可能被不同业务调用，这里采用原子CAS扣分确保不重复
        // consumeToken Mapper内部使用 WHERE token_num >= amount 条件，保证不会超扣
        
        // 修复 Sec-C3: 使用自定义Mapper方法参数化SQL，避免字符串拼接
        int affected = baseMapper.consumeToken(userId, amount);
        if (affected == 0) {
            // 影响行数=0 说明积分不足或记录不存在
            throw new BusinessException(ErrorCode.AI_TOKEN_INSUFFICIENT, "AI积分不足，请充值");
        }
        log.info("AI积分消耗: userId={}, amount={}", userId, amount);
        return true;
    }

    /**
     * Bug #222: 带幂等key的扣分方法，防止重试导致重复扣分
     * @param userId 用户ID
     * @param amount 扣分数量
     * @param idempotencyKey 幂等键（如订单号/请求ID）
     * @return 是否扣分成功
     */
    @Override
    public boolean consumeTokenIdempotent(String userId, int amount, String idempotencyKey) {
        // Bug #223: 校验userId不为空
        if (userId == null || userId.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "幂等键不能为空");
        }
        // Bug #222: 使用Redis幂等键防止重复扣分
        String idemKey = "ai:token:consume:" + userId + ":" + idempotencyKey;
        Boolean firstCall = redisTemplate.opsForValue().setIfAbsent(idemKey, "1", java.time.Duration.ofHours(24));
        if (Boolean.FALSE.equals(firstCall)) {
            log.info("AI积分扣分幂等拦截(重复请求): userId={}, key={}", userId, idempotencyKey);
            return true; // 幂等返回成功
        }
        try {
            return consumeToken(userId, amount);
        } catch (Exception e) {
            // 扣分失败，删除幂等键允许重试
            redisTemplate.delete(idemKey);
            throw e;
        }
    }

    @Override
    public AIToken rechargeToken(String userId, int amount, String orderNum) {
        // BUG-12 修复: 以 orderNum 为幂等键 — 同一订单号重复提交（网络重试/双击）直接返回当前余额，
        // 防止重复执行 tokenNum + amount / totalRecharge + amount 导致积分虚增、账目失真。
        // orderNum 为空时退化为无幂等充值（保持向后兼容）。
        boolean useIdempotency = orderNum != null && !orderNum.trim().isEmpty();
        String idemKey = null;
        if (useIdempotency) {
            idemKey = "ai:token:recharge:" + orderNum.trim();
            Boolean firstCall = redisTemplate.opsForValue().setIfAbsent(idemKey, "1", java.time.Duration.ofHours(24));
            if (Boolean.FALSE.equals(firstCall)) {
                log.info("AI积分充值幂等拦截(重复订单): userId={}, orderNum={}", userId, orderNum);
                return getAITokenByUserId(userId);
            }
        }
        try {
            // S9修复: 使用原子UPDATE替代 read-modify-write 竞态
            // 先确保记录存在
            AIToken token = getAITokenByUserId(userId);
            if (token == null) {
                token = new AIToken();
                token.setId(IdUtils.generateOrderedId());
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
            log.info("AI积分充值: userId={}, amount={}, orderNum={}", userId, amount, orderNum);
            // 返回最新状态
            return getAITokenByUserId(userId);
        } catch (Exception e) {
            // 充值失败，删除幂等键允许重试
            if (idemKey != null) {
                redisTemplate.delete(idemKey);
            }
            throw e;
        }
    }

    /**
     * BUG-002/协调点4: 获取AI Token统计数据
     * 返回真实的统计数据, 替代 AdminMonitorController 中的硬编码 0
     */
    @Override
    public Map<String, Object> getStats() {
        Map<String, Object> stats = new HashMap<>();
        try {
            // 总用户数
            long totalUsers = count();
            stats.put("totalUsers", totalUsers);

            // 总充值金额
            // BUG-1 修复: 列名为驼峰 totalRecharge（与 bbs_ai_token 真实 schema 一致）
            Map<String, Object> queryMap = getMap(new QueryWrapper<AIToken>()
                    .select("IFNULL(SUM(totalRecharge),0) as totalRecharge"));
            BigDecimal totalRecharge = queryMap != null && queryMap.get("totalRecharge") != null
                    ? new BigDecimal(queryMap.get("totalRecharge").toString()) : BigDecimal.ZERO;
            stats.put("totalRecharge", totalRecharge);

            // 总消耗金额
            Map<String, Object> consumeMap = getMap(new QueryWrapper<AIToken>()
                    .select("IFNULL(SUM(totalConsume),0) as totalConsume"));
            BigDecimal totalConsume = consumeMap != null && consumeMap.get("totalConsume") != null
                    ? new BigDecimal(consumeMap.get("totalConsume").toString()) : BigDecimal.ZERO;
            stats.put("totalConsume", totalConsume);

            // 活跃用户数 (有消耗记录的用户)
            long activeUsers = count(new LambdaQueryWrapper<AIToken>()
                    .gt(AIToken::getTotalConsume, BigDecimal.ZERO));
            stats.put("activeUsers", activeUsers);

            // 总剩余积分
            Map<String, Object> tokenMap = getMap(new QueryWrapper<AIToken>()
                    .select("IFNULL(SUM(tokenNum),0) as tokenNum"));
            long totalTokens = tokenMap != null && tokenMap.get("tokenNum") != null
                    ? Long.parseLong(tokenMap.get("tokenNum").toString()) : 0;
            stats.put("totalTokens", totalTokens);

            log.info("AI Token统计: totalUsers={}, totalRecharge={}, totalConsume={}, activeUsers={}",
                    totalUsers, totalRecharge, totalConsume, activeUsers);
        } catch (Exception e) {
            // Bug #224: 不向客户端泄露异常信息
            log.error("获取AI Token统计数据失败: {}", e.getMessage(), e);
            stats.put("error", "统计数据获取失败");
        }
        return stats;
    }
}
