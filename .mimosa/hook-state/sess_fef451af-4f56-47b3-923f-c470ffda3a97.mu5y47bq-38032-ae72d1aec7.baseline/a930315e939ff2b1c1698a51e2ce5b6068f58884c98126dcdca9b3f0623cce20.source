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

    /**
     * BUG-4修复: 记录一次成功登录（原全链路无写入方，bbs_loginrecord 永远为空）
     *
     * @param userId     用户ID
     * @param loginType  登录类型: 1=微信 2=手机号 3=管理员
     * @param loginIp    登录IP（可为 null）
     * @param deviceInfo 设备信息（User-Agent，可为 null）
     */
    void recordLogin(String userId, int loginType, String loginIp, String deviceInfo);
}
