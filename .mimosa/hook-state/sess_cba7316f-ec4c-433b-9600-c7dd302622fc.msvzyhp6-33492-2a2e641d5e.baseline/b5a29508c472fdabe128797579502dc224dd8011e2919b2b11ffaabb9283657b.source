package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.Sign;

import java.util.Map;

/**
 * 签到打卡服务接口
 * 修复Bug#20: 从SignController提取业务逻辑到Service层
 */
public interface SignService extends IService<Sign> {

    /**
     * 每日签到
     * @param userId 用户ID
     * @return 签到结果 {consecutiveDays, rewardScore, signTime}
     */
    Map<String, Object> dailySign(String userId);

    /**
     * 查询签到状态
     * @param userId 用户ID
     * @return {signedToday, consecutiveDays}
     */
    Map<String, Object> getSignStatus(String userId);

    /**
     * 分页查询签到记录
     * @param page 页码
     * @param pageSize 每页条数
     * @param userId 用户ID
     * @return 分页结果
     */
    Page<Sign> pageSignRecords(int page, int pageSize, String userId);
}
