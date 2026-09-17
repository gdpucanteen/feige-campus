package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.service.domain.user.entity.LoginRecord;
import com.feige.service.domain.user.mapper.LoginRecordMapper;
import com.feige.service.domain.user.service.LoginRecordService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 登录记录服务实现
 * 重构: 将 UserController 中的登录记录查询逻辑全部下沉至此
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginRecordServiceImpl implements LoginRecordService {

    private final LoginRecordMapper loginRecordMapper;

    @Override
    public int getConsecutiveLoginDays(String userId) {
        Set<LocalDate> loginDates = getLoginDateSet(userId, 7);

        int consecutiveDays = 0;
        LocalDate checkDate = LocalDate.now();
        while (loginDates.contains(checkDate)) {
            consecutiveDays++;
            checkDate = checkDate.minusDays(1);
        }
        return consecutiveDays;
    }

    @Override
    public boolean isFirstLoginToday(String userId) {
        Set<LocalDate> loginDates = getLoginDateSet(userId, 1);
        return loginDates.size() == 1 && loginDates.contains(LocalDate.now());
    }

    @Override
    public List<LoginRecord> getRecentLogins(String userId, int days) {
        LocalDateTime since = LocalDateTime.now().minusDays(days);
        return loginRecordMapper.selectList(
                new LambdaQueryWrapper<LoginRecord>()
                        .eq(LoginRecord::getUserId, userId)
                        .ge(LoginRecord::getCreateTime, since)
                        .orderByDesc(LoginRecord::getCreateTime));
    }

    /**
     * 获取用户最近N天的登录日期集合
     */
    private Set<LocalDate> getLoginDateSet(String userId, int days) {
        List<LoginRecord> records = getRecentLogins(userId, days);
        Set<LocalDate> dates = new HashSet<>();
        for (LoginRecord record : records) {
            if (record.getCreateTime() != null) {
                dates.add(record.getCreateTime().toLocalDate());
            }
        }
        return dates;
    }
}
