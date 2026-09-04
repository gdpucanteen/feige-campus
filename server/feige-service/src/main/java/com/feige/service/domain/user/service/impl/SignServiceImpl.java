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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> dailySign(String userId) {
        // 检查今日是否已签到
        // BUG-P2-16修复: 使用Asia/Shanghai时区，确保签到天数边界一致
        // INFRA-023修复: 使用范围查询替代DATE()函数，使索引生效
        java.time.ZoneId shanghaiZone = java.time.ZoneId.of("Asia/Shanghai");
        java.time.LocalDateTime startOfDay = java.time.LocalDate.now(shanghaiZone).atStartOfDay();
        java.time.LocalDateTime endOfDay = startOfDay.plusDays(1);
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
            // 并发签到：唯一约束拦截，返回已签到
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
