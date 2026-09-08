package com.feige.service.domain.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.ai.entity.AIToken;
import com.feige.service.domain.ai.mapper.AITokenMapper;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class AITokenServiceImpl extends ServiceImpl<AITokenMapper, AIToken> implements AITokenService {

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;

    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.user.service.UserService userService;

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
        // D3-10修复: 区分"确认未执行入账"与"入账结果不明"两种失败。
        // 原先 catch-all 无条件删除幂等键：若原子 UPDATE 已在 DB 生效但后续读回抛异常（或超时但服务端已执行），
        // 键被删 + 履约侧落补偿 → 定时任务以同一 orderNum 重放 → SETNX 再次成功 → tokenNum/totalRecharge 双倍入账。
        // 现仅在确认 UPDATE 尚未执行时删除键允许重试；结果不明时保留键（补偿重放会被幂等拦截跳过），
        //宁可人工核对也不双入账。
        boolean updateExecuted = false;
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
            updateExecuted = true;
            log.info("AI积分充值: userId={}, amount={}, orderNum={}", userId, amount, orderNum);
            // 返回最新状态
            return getAITokenByUserId(userId);
        } catch (Exception e) {
            if (idemKey != null) {
                if (!updateExecuted) {
                    // 确认未执行入账（建档/前置检查失败），删除幂等键允许重试
                    redisTemplate.delete(idemKey);
                } else {
                    // 入账可能已生效（读回失败/超时结果不明），保留幂等键防止补偿重放双入账，需人工核对
                    log.error("AI积分充值结果不明(入账UPDATE已提交但后续失败)，保留幂等键防补偿重放双入账，需人工核对: "
                            + "userId={}, orderNum={}, err={}", userId, orderNum, e.getMessage(), e);
                }
            }
            throw e;
        }
    }

    /**
     * D3-04修复: 退款前原子扣回已入账资源点 — 堵住"充值资源点→原路退款→资源点保留"套现。
     * 仅扣 tokenNum 不推进 totalConsume（退款扣回不是消费）；CAS 条件与 consumeToken 一致。
     */
    @Override
    public boolean refundDeductTokens(String userId, int amount, String orderNum) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        if (amount <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "扣回资源点数必须大于0");
        }
        // 确保记录存在（新用户赠送/零记录场景），再执行条件扣减
        getAITokenByUserId(userId);
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<AIToken>()
                .eq(AIToken::getUserId, userId)
                .apply("tokenNum >= {0}", amount)
                .setSql("tokenNum = tokenNum - {0}", amount)
                .set(AIToken::getUpdateTime, LocalDateTime.now()));
        if (affected > 0) {
            log.info("AI积分退款扣回成功: userId={}, amount={}, orderNum={}", userId, amount, orderNum);
            return true;
        }
        log.warn("AI积分退款扣回失败(余额不足): userId={}, amount={}, orderNum={}", userId, amount, orderNum);
        return false;
    }

    /**
     * D3-04配套: 退款失败/发起失败时回补已扣回的资源点。
     * 只回补 tokenNum，不推进 totalRecharge（避免虚增充值统计）。
     * 幂等性由调用方（PaymentServiceImpl 退款流水粒度守卫 + 补偿记录 markCompensated CAS）保证。
     */
    @Override
    public void refundRestoreTokens(String userId, int amount, String orderNum) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        if (amount <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "回补资源点数必须大于0");
        }
        // 确保记录存在
        getAITokenByUserId(userId);
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<AIToken>()
                .eq(AIToken::getUserId, userId)
                .setSql("tokenNum = tokenNum + {0}", amount)
                .set(AIToken::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "资源点回补失败(记录不存在)");
        }
        log.info("AI积分退款回补成功: userId={}, amount={}, orderNum={}", userId, amount, orderNum);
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

    @Override
    public Page<java.util.Map<String, Object>> pageUserUsage(int page, int pageSize, String keyword, Integer schoolId) {
        LambdaQueryWrapper<AIToken> wrapper = new LambdaQueryWrapper<>();
        // 学校租户过滤: bbs_ai_token 无 school_id，经 User 表解析该校用户集合
        if (schoolId != null && schoolId > 0) {
            List<String> schoolUserIds = userService.list(new LambdaQueryWrapper<User>()
                            .select(User::getUserId)
                            .eq(User::getSchoolId, schoolId))
                    .stream()
                    .map(User::getUserId)
                    .toList();
            if (schoolUserIds.isEmpty()) {
                // 该校无用户，直接返回空页，避免无租户约束的全量查询
                return new Page<>(page, pageSize, 0);
            }
            wrapper.in(AIToken::getUserId, schoolUserIds);
        }
        // 关键词模糊搜索: userId 前缀/包含匹配 或 昵称匹配
        if (keyword != null && !keyword.isBlank()) {
            List<String> nicknameMatchedIds = userService.list(new LambdaQueryWrapper<User>()
                            .select(User::getUserId)
                            .like(User::getNickName, keyword))
                    .stream()
                    .map(User::getUserId)
                    .toList();
            wrapper.and(w -> {
                w.like(AIToken::getUserId, keyword);
                if (!nicknameMatchedIds.isEmpty()) {
                    w.or().in(AIToken::getUserId, nicknameMatchedIds);
                }
            });
        }
        wrapper.orderByDesc(AIToken::getUpdateTime);
        Page<AIToken> tokenPage = page(new Page<>(page, pageSize), wrapper);

        // 批量解析昵称，避免 N+1
        List<String> userIds = tokenPage.getRecords().stream().map(AIToken::getUserId).toList();
        Map<String, String> nicknameMap = userIds.isEmpty() ? Map.of()
                : userService.listByIds(userIds).stream()
                        .collect(java.util.stream.Collectors.toMap(
                                User::getUserId,
                                u -> u.getNickName() == null ? "" : u.getNickName(),
                                (a, b) -> a));

        Page<java.util.Map<String, Object>> result = new Page<>(page, pageSize, tokenPage.getTotal());
        result.setRecords(tokenPage.getRecords().stream().map(t -> {
            java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("userId", t.getUserId());
            row.put("nickname", nicknameMap.getOrDefault(t.getUserId(), ""));
            row.put("balance", t.getTokenNum());
            row.put("totalRecharge", t.getTotalRecharge());
            row.put("totalConsume", t.getTotalConsume());
            row.put("updateTime", t.getUpdateTime());
            return row;
        }).collect(java.util.stream.Collectors.toList()));
        return result;
    }
}
