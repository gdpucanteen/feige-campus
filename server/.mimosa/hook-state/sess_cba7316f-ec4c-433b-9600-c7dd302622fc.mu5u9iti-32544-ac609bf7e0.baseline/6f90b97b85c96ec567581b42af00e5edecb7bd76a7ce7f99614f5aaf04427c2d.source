package com.feige.web.service;

import java.util.Map;

/**
 * 告警服务接口
 *
 * B-7: 告警渠道对接 — 钉钉Webhook
 * 当系统监控指标达到critical级别时，通过钉钉Webhook发送告警通知
 */
public interface AlertService {

    /**
     * 发送告警通知
     *
     * @param alertType   告警类型 (cpu/memory/disk)
     * @param level       告警级别 (warning/critical)
     * @param value       当前值
     * @param threshold   阈值
     * @param extraInfo   额外信息
     */
    void sendAlert(String alertType, String level, double value, double threshold, Map<String, Object> extraInfo);

    /**
     * 检查钉钉Webhook是否已配置
     */
    boolean isWebhookConfigured();
}
