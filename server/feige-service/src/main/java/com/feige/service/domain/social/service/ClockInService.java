package com.feige.service.domain.social.service;

import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.entity.ClockInRecord;

import java.util.List;
import java.util.Map;

/**
 * 打卡功能服务接口
 * 迁移自旧系统云函数: payClockIn + payClockInSuccess
 *
 * 本地化改造说明:
 * 原云函数流程:
 *   1. 小程序调用 payClockIn 云函数 → cloud.cloudPay.unifiedOrder 下单
 *   2. 用户支付成功 → 微信回调 payClockInSuccess 云函数
 *   3. payClockInSuccess 在云数据库创建 payed_clock_in 记录
 *   4. payClockInSuccess 回调后端 signUp/payedSignUp 更新报名状态
 *
 * 新系统流程:
 *   1. 小程序调用 /v1/clock-in/pay → ClockInService.payClockIn()
 *   2. ClockInService 调用 PaymentService.paymentByMiniApp() 创建微信支付
 *   3. 用户支付成功 → 微信回调 PaymentController → PaymentService.handlePaySuccess()
 *   4. PaymentService.fulfillBusinessOrder() 中处理 CLOCK_IN 类型，自动完成打卡
 */
public interface ClockInService {

    /** 创建打卡活动 */
    ClockInActivity createActivity(ClockInActivity activity, String creatorId);

    ClockInActivity updateActivity(String activityId, ClockInActivity update);

    boolean deleteActivity(String activityId);

    /** 获取活动列表 */
    List<ClockInActivity> getActivityList(Integer schoolId);

    /** 获取活动详情 */
    ClockInActivity getActivityDetail(String activityId);

    /** 打卡支付(创建微信支付订单) */
    Map<String, Object> payClockIn(String userId, String activityId, String appId);

    /** 确认打卡(支付成功后由PaymentService回调) */
    void confirmClockIn(String userId, String activityId, String payOrderNum);

    /** 获取用户打卡记录 */
    List<ClockInRecord> getMyRecords(String userId, String activityId);

    /** 获取活动所有打卡记录(管理员) */
    Map<String, Object> getAllRecords(String activityId, int page, int pageSize);

    /** 检查今日是否已打卡 */
    boolean hasClockedToday(String userId, String activityId);

    /** 按支付订单号查询打卡记录（供 payment 上下文回调履约时使用，避免跨上下文访问 Mapper） */
    ClockInRecord getRecordByPayOrderNum(String payOrderNum);

    /** SVC-020: 清理超过30分钟未支付的打卡记录 */
    int cancelExpiredPendingRecords();

    /** BUG-P2-37: 定时重试打卡奖励发放失败的记录 */
    void retryFailedRewardRecords();
}
