package com.feige.web.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.config.DynamicPayConfigManager;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.notification.NotificationConfig;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.service.payments.model.Transaction;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.util.HashMap;
import java.util.Map;

/**
 * 微信支付回调验签 & 响应工具类
 *
 * 安全修复（基于改善报告 S1）:
 * - 使用 wechatpay-java SDK 的 NotificationParser 做平台证书真实验签
 * - 不再仅依赖 AES 解密作为"验签"
 * - 验签失败一律 401 拒收
 * - 回调明文禁止落日志
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PayCallbackHelper {

    private final DynamicPayConfigManager dynamicPayConfigManager;
    private final ObjectMapper objectMapper;

    /**
     * S1修复: 使用 wechatpay-java SDK NotificationParser 做平台证书真实验签
     * RSAAutoCertificateConfig 会自动下载/缓存微信平台证书，并用公钥验签
     *
     * @return 解析后的对象，验签失败返回 null
     */
    public <T> T verifyAndParseNotification(HttpServletRequest request, String body, Class<T> type) {
        Config sdkConfig = dynamicPayConfigManager.getSdkConfig();
        if (sdkConfig == null) {
            log.error("微信支付SDK未初始化，无法验签。请在管理后台配置支付参数。");
            return null;
        }

        // B3/B4(可观测性审计)修复: 头部解析提前到 try 外，验签失败时 catch 可记录结构化上下文
        // （只记 serial/timestamp/bodyLen，不记 signature 等安全头原值）
        String serialNumber = request.getHeader("Wechatpay-Serial");
        String nonce = request.getHeader("Wechatpay-Nonce");
        String timestamp = request.getHeader("Wechatpay-Timestamp");
        String signature = request.getHeader("Wechatpay-Signature");

        try {
            NotificationConfig notificationConfig = (NotificationConfig) sdkConfig;
            NotificationParser parser = new NotificationParser(notificationConfig);

            // 解析+验签（SDK 内部完成非对称签名验证 + AES解密）
            com.wechat.pay.java.core.notification.RequestParam requestParam =
                    new com.wechat.pay.java.core.notification.RequestParam.Builder()
                            .serialNumber(serialNumber)
                            .nonce(nonce)
                            .timestamp(timestamp)
                            .signature(signature)
                            .body(body)
                            .build();
            return parser.parse(requestParam, type);
        } catch (Exception e) {
            log.error("微信回调验签/解析失败: serial={}, timestamp={}, bodyLen={}, err={}",
                    serialNumber, timestamp, body == null ? 0 : body.length(), e.getMessage(), e);
            return null;
        }
    }

    /**
     * 仅验签（不解析具体类型）
     */
    public boolean verifyNotification(HttpServletRequest request, String body) {
        Config sdkConfig = dynamicPayConfigManager.getSdkConfig();
        if (sdkConfig == null) {
            log.error("微信支付SDK未初始化，无法验签");
            return false;
        }

        // B3/B4(可观测性审计)修复: 同 verifyAndParseNotification，失败时带结构化上下文与堆栈
        String serialNumber = request.getHeader("Wechatpay-Serial");
        String nonce = request.getHeader("Wechatpay-Nonce");
        String timestamp = request.getHeader("Wechatpay-Timestamp");
        String signature = request.getHeader("Wechatpay-Signature");

        try {
            NotificationConfig notificationConfig = (NotificationConfig) sdkConfig;
            NotificationParser parser = new NotificationParser(notificationConfig);

            // 验签: 尝试解析，解析成功即验签通过
            com.wechat.pay.java.core.notification.RequestParam requestParam =
                    new com.wechat.pay.java.core.notification.RequestParam.Builder()
                            .serialNumber(serialNumber)
                            .nonce(nonce)
                            .timestamp(timestamp)
                            .signature(signature)
                            .body(body)
                            .build();
            parser.parse(requestParam, Transaction.class);
            return true;
        } catch (Exception e) {
            log.error("微信回调验签失败: serial={}, timestamp={}, bodyLen={}, err={}",
                    serialNumber, timestamp, body == null ? 0 : body.length(), e.getMessage(), e);
            return false;
        }
    }

    /**
     * 读取请求体
     * SEC-PAY-01修复: 添加 Content-Length 上限校验，防止恶意大 body 攻击
     */
    public String readBody(HttpServletRequest request) throws Exception {
        // SEC-PAY-01: 校验 Content-Length，防止超大请求体
        int contentLength = request.getContentLength();
        final int MAX_BODY_LENGTH = 1024 * 1024; // 1MB 上限
        if (contentLength > MAX_BODY_LENGTH) {
            throw new IllegalArgumentException("请求体过大，最大允许 " + MAX_BODY_LENGTH + " 字节");
        }
        BufferedReader reader = request.getReader();
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(line);
            // SEC-PAY-01: 额外防护：即使 Content-Length 被伪造，实际读取时也限制
            if (sb.length() > MAX_BODY_LENGTH) {
                throw new IllegalArgumentException("请求体超过最大允许长度");
            }
        }
        return sb.toString();
    }

    /**
     * 响应微信回调（固定 SUCCESS 格式）
     */
    public void responseToWeixin(HttpServletResponse response) throws Exception {
        response.setStatus(200);
        response.setHeader("Content-type", "application/json");
        Map<String, String> map = new HashMap<>();
        map.put("code", "SUCCESS");
        map.put("message", "SUCCESS");
        com.fasterxml.jackson.databind.ObjectMapper mapper = objectMapper;
        response.getOutputStream().write(mapper.writeValueAsBytes(map));
        response.flushBuffer();
    }
}
