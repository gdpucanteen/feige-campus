package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.user.entity.Sign;
import com.feige.service.domain.user.mapper.SignMapper;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.service.SignService;
import com.feige.service.domain.user.service.UserLevelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 签到打卡服务实现
 * 修复Bug#20: 业务逻辑从Controller提取至Service层
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SignServiceImpl extends ServiceImpl<SignMapper, Sign> implements SignService {

    private final ScoreRecordService scoreRecordService;
    private final UserLevelService userLevelService; // P2-11: 成长值
    private final StringRedisTemplate redisTemplate; // BUG-6修复: 当日签到原子标记

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> dailySign(String userId) {
        // 检查今日是否已签到
        // BUG-P2-16修复: 使用Asia/Shanghai时区，确保签到天数边界一致
        // INFRA-023修复: 使用范围查询替代DATE()函数，使索引生效
        java.time.ZoneId shanghaiZone = java.time.ZoneId.of("Asia/Shanghai");
        java.time.LocalDateTime startOfDay = java.time.LocalDate.now(shanghaiZone).atStartOfDay();
        java.time.LocalDateTime endOfDay = startOfDay.plusDays(1);

        // BUG-6修复第一层: 当日签到原子标记（SET NX EX）。
        // bbs_sign 唯一键是 (user_id, sign_time) 完整时间戳，两个并发请求的 signTime 必然不同，
        // DuplicateKeyException 兜底永远不触发；以"用户+自然日(Asia/Shanghai)"为粒度原子占位，
        // 并发的当日签到请求只有一个能通过，从源头阻止重复签到与重复发放积分。
        java.time.LocalDate today = startOfDay.toLocalDate();
        String dayMarkerKey = "feige:sign:day:" + userId + ":" + today;
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(dayMarkerKey, "1", Duration.ofHours(25));
        if (Boolean.FALSE.equals(acquired)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已签到");
        }
        // BUG-6修复第三层: 事务回滚时清除当日标记，防止"签到流程失败后当天无法重试"
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        try {
                            redisTemplate.delete(dayMarkerKey);
                        } catch (Exception ex) {
                            log.warn("清除签到当日标记失败: key={}, error={}", dayMarkerKey, ex.getMessage());
                        }
                    }
                }
            });
        }

        // BUG-6修复第二层: DB 权威校验（兼容 Redis 标记丢失/被清空的场景）
        Sign todaySign = getOne(new LambdaQueryWrapper<Sign>()
                .eq(Sign::getUserId, userId)
                .ge(Sign::getSignTime, startOfDay)
                .lt(Sign::getSignTime, endOfDay));
        if (todaySign != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已签到");
        }

        // 查询昨日签到记录，计算连续天数
        // BUG-P2-16修复: 使用Asia/Shanghai时区，确保签到天数边界一致
        // INFRA-023修复: 使用范围查询替代DATE()函数
        java.time.LocalDateTime startOfYesterday = java.time.LocalDate.now(shanghaiZone).minusDays(1).atStartOfDay();
        java.time.LocalDateTime endOfYesterday = startOfYesterday.plusDays(1);
        Sign yesterdaySign = getOne(new LambdaQueryWrapper<Sign>()
                .eq(Sign::getUserId, userId)
                .ge(Sign::getSignTime, startOfYesterday)
                .lt(Sign::getSignTime, endOfYesterday));
        int consecutiveDays = yesterdaySign != null
                ? (yesterdaySign.getConsecutiveDays() != null ? yesterdaySign.getConsecutiveDays() + 1 : 1)
                : 1;

        // 计算奖励积分: 基础1分 + 连续签到加成
        int rewardScore = 1;
        if (consecutiveDays >= 7) rewardScore = 3;
        else if (consecutiveDays >= 3) rewardScore = 2;

        // 写签到记录
        // 修复Bug#10: 并发请求可能同时通过"今日已签到"检查，使用try-catch捕获唯一约束冲突
        Sign sign = new Sign();
        sign.setId(IdUtils.generateOrderedId());
        sign.setUserId(userId);
        sign.setSignTime(LocalDateTime.now());
        sign.setConsecutiveDays(consecutiveDays);
        sign.setRewardScore(rewardScore);
        sign.setCreateTime(LocalDateTime.now());
        try {
            save(sign);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // BUG-6修复: 唯一约束兜底保留（防御 Redis 标记失效场景）；当日并发由上方 SET NX 标记拦截
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已签到");
        }

        // 发放积分 (actionType=6 表示签到)
        scoreRecordService.addScore(userId, 6, null, rewardScore);

        // P2-11: 签到增加成长值(签到+3成长值, 统计+1)
        try {
            userLevelService.addGrowth(userId, 3, "signin", 1);
        } catch (Exception e) {
            log.warn("签到成长值发放失败: userId={}, error={}", userId, e.getMessage());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("consecutiveDays", consecutiveDays);
        result.put("rewardScore", rewardScore);
        result.put("signTime", sign.getSignTime());

        log.info("用户签到: userId={}, consecutiveDays={}, reward={}", userId, consecutiveDays, rewardScore);
        return result;
    }

    @Override
    public Map<String, Object> getSignStatus(String userId) {
        // BUG-P2-16修复: 使用Asia/Shanghai时区，确保签到天数边界一致
        // INFRA-023修复: 使用范围查询替代DATE()函数
        java.time.ZoneId shanghaiZone = java.time.ZoneId.of("Asia/Shanghai");
        java.time.LocalDateTime startOfDay = java.time.LocalDate.now(shanghaiZone).atStartOfDay();
        java.time.LocalDateTime endOfDay = startOfDay.plusDays(1);
        Sign todaySign = getOne(new LambdaQueryWrapper<Sign>()
                .eq(Sign::getUserId, userId)
                .ge(Sign::getSignTime, startOfDay)
                .lt(Sign::getSignTime, endOfDay));

        Sign latestSign = getOne(new LambdaQueryWrapper<Sign>()
                .eq(Sign::getUserId, userId)
                .orderByDesc(Sign::getSignTime)
                .last("LIMIT 1"));

        Map<String, Object> result = new HashMap<>();
        result.put("signedToday", todaySign != null);
        result.put("consecutiveDays", latestSign != null ? latestSign.getConsecutiveDays() : 0);
        return result;
    }

    @Override
    public Page<Sign> pageSignRecords(int page, int pageSize, String userId) {
        var p = new Page<Sign>(page, pageSize);
        return page(p, new LambdaQueryWrapper<Sign>()
                .eq(Sign::getUserId, userId)
                .orderByDesc(Sign::getSignTime));
    }
}
