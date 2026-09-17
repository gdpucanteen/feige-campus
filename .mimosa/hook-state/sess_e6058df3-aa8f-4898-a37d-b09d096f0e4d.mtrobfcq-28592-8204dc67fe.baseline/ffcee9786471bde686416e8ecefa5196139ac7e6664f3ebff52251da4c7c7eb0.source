package com.feige.web.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 钉钉告警服务实现
 *
 * B-7: 告警渠道对接 — 通过钉钉Webhook发送告警通知
 *
 * 设计:
 *  1. 使用共享 RestClient Bean，避免频繁创建
 *  2. 告警去重: 同一告警类型5分钟内不重复发送，防止告警风暴
 *  3. 异步发送: 不阻塞监控接口返回
 *  4. 降级: Webhook未配置或发送失败时仅记录日志，不影响主流程
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertServiceImpl implements AlertService {

    @Value("${alert.dingtalk.webhook-url:}")
    private String webhookUrl;

    @Value("${alert.dingtalk.secret:}")
    private String secret;

    @Value("${alert.dingtalk.enabled:false}")
    private boolean enabled;

    private final RestClient sharedRestClient;
    private final ObjectMapper objectMapper;

    // 告警去重: 记录上次告警时间，5分钟内不重复
    private final ConcurrentHashMap<String, Long> lastAlertTime = new ConcurrentHashMap<>();
    private static final long ALERT_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(5);

    @Override
    public void sendAlert(String alertType, String level, double value, double threshold, Map<String, Object> extraInfo) {
        if (!isWebhookConfigured()) {
            log.debug("钉钉Webhook未配置，跳过告警: type={}, level={}", alertType, level);
            return;
        }

        // 告警去重: critical级别5分钟内不重复发送
        String deduplicationKey = alertType + ":" + level;
        long now = System.currentTimeMillis();
        Long lastTime = lastAlertTime.get(deduplicationKey);
        if (lastTime != null && (now - lastTime) < ALERT_COOLDOWN_MS) {
            log.debug("告警冷却期内，跳过: key={}, remaining={}ms", deduplicationKey, ALERT_COOLDOWN_MS - (now - lastTime));
            return;
        }
        lastAlertTime.put(deduplicationKey, now);

        // 构建钉钉消息
        String message = buildAlertMessage(alertType, level, value, threshold, extraInfo);

        try {
            // 使用钉钉机器人Webhook发送
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("msgtype", "markdown");

            Map<String, Object> markdown = new HashMap<>();
            markdown.put("title", "系统告警: " + level.toUpperCase());
            markdown.put("text", message);
            requestBody.put("markdown", markdown);

            // 钉钉安全设置: 如果配置了secret，需要计算签名
            String targetUrl = webhookUrl;
            if (secret != null && !secret.isEmpty()) {
                targetUrl = signUrl(webhookUrl, secret);
            }

            sharedRestClient.post()
                    .uri(targetUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .toBodilessEntity();

            log.info("钉钉告警已发送: type={}, level={}, value={}", alertType, level, value);
        } catch (Exception e) {
            log.warn("钉钉告警发送失败(不影响主流程): type={}, level={}, error={}", alertType, level, e.getMessage());
        }
    }

    @Override
    public boolean isWebhookConfigured() {
        return enabled && webhookUrl != null && !webhookUrl.isEmpty();
    }

    /**
     * 构建钉钉Markdown格式告警消息
     */
    private String buildAlertMessage(String alertType, String level, double value, double threshold, Map<String, Object> extraInfo) {
        StringBuilder sb = new StringBuilder();
        sb.append("### 系统告警通知\n\n");
        sb.append("| 项目 | 内容 |\n");
        sb.append("|------|------|\n");
        sb.append("| 告警类型 | ").append(alertType).append(" |\n");
        sb.append("| 告警级别 | ").append(level.toUpperCase()).append(" |\n");
        sb.append("| 当前值 | ").append(String.format("%.2f%%", value)).append(" |\n");
        sb.append("| 阈值 | ").append(String.format("%.2f%%", threshold)).append(" |\n");
        sb.append("| 告警时间 | ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append(" |\n");

        if (extraInfo != null && !extraInfo.isEmpty()) {
            sb.append("\n**附加信息:**\n\n");
            for (Map.Entry<String, Object> entry : extraInfo.entrySet()) {
                sb.append("- ").append(entry.getKey()).append(": ").append(entry.getValue()).append("\n");
            }
        }

        sb.append("\n> 请及时处理系统异常");
        return sb.toString();
    }

    /**
     * 钉钉签名计算
     * 钉钉机器人安全设置使用 HmacSHA256 签名
     */
    private String signUrl(String baseUrl, String secret) {
        try {
            long timestamp = System.currentTimeMillis();
            String stringToSign = timestamp + "\n" + secret;
            java.util.Base64.Encoder encoder = java.util.Base64.getEncoder();
            javax.crypto.spec.SecretKeySpec keySpec = new javax.crypto.spec.SecretKeySpec(secret.getBytes("UTF-8"), "HmacSHA256");
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(keySpec);
            byte[] signData = mac.doFinal(stringToSign.getBytes("UTF-8"));
            String sign = encoder.encodeToString(signData);
            String encodedSign = java.net.URLEncoder.encode(sign, "UTF-8");
            String encodedTimestamp = java.net.URLEncoder.encode(String.valueOf(timestamp), "UTF-8");
            return baseUrl + "&timestamp=" + encodedTimestamp + "&sign=" + encodedSign;
        } catch (Exception e) {
            log.warn("钉钉签名计算失败: {}", e.getMessage());
            return baseUrl;
        }
    }
}
