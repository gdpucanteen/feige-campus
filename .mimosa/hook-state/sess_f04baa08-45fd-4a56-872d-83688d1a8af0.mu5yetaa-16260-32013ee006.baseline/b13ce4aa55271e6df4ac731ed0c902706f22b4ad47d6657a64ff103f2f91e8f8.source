package com.feige.service.domain.social.service;

import java.util.Map;

/**
 * 微信订阅消息服务接口
 * 任务 #1: 迁移云函数 sendRemind + sendFinishRemind
 */
public interface WeChatSubscribeService {

    /**
     * 发送订阅消息
     * @param userId 用户ID
     * @param kind 消息类型: 1=订单 5=订单内容 7=评论 8=互动 9=活动 10=通用
     * @param data 模板数据
     * @return 是否发送成功
     */
    boolean sendSubscribeMessage(String userId, int kind, Map<String, String> data);

    /**
     * 发送完成提醒 (迁移自 sendFinishRemind 云函数)
     * 模板ID: qKU3vN8oOr8sYte2RgDAtpXJJicnIL6R0d9O9_Hvi24
     * 数据格式: thing1(订单内容), phrase2(提醒), date10(时间)
     * @param publisherId 发布者用户ID
     * @param orderContent 订单内容
     * @param remind 提醒文案
     * @param nowTime 当前时间
     * @return 是否发送成功
     */
    boolean sendFinishRemind(String publisherId, String orderContent, String remind, String nowTime);

    /**
     * 获取微信 access_token (带缓存)
     */
    String getAccessToken();

    /**
     * 记录用户订阅授权次数
     */
    void recordSubscription(String userId, int count);

    /**
     * INFRA-060/TODO-001修复: 查询用户订阅消息剩余次数
     * @param userId 用户ID
     * @param templateId 模板ID
     * @return 剩余次数
     */
    int getSubscriptionQuota(String userId, String templateId);
}
