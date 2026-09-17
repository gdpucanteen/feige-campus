package com.feige.service.domain.user.service;

import com.feige.service.domain.user.entity.LoginRecord;

import java.util.List;

/**
 * 登录记录服务接口
 * 重构: 将 UserController 中的登录记录查询逻辑下沉到 Service 层
 */
public interface LoginRecordService {

    /**
     * 获取连续登录天数和弹窗状态
     * @param userId 用户ID
     * @return 连续登录天数
     */
    int getConsecutiveLoginDays(String userId);

    /**
     * 今日是否首次登录
     */
    boolean isFirstLoginToday(String userId);

    /**
     * 获取最近N天的登录记录
     */
    List<LoginRecord> getRecentLogins(String userId, int days);
}
