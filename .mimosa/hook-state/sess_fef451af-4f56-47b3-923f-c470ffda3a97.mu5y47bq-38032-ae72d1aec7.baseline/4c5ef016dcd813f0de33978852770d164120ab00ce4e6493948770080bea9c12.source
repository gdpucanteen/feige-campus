package com.feige.service.domain.user.service.impl;

import com.aliyun.dysmsapi20170525.Client;
import com.aliyun.dysmsapi20170525.models.SendSmsRequest;
import com.aliyun.dysmsapi20170525.models.SendSmsResponse;
import com.aliyun.teaopenapi.models.Config;
import com.feige.service.domain.user.service.SmsService;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 阿里云短信服务实现
 * <p>
 * INFRA-051: 生产环境接入阿里云 SMS SDK
 * 配置项:
 *   sms.provider=aliyun
 *   sms.aliyun.access-key-id=xxx
 *   sms.aliyun.access-key-secret=xxx
 *   sms.aliyun.sign-name=肥哥校园
 *   sms.aliyun.template-code=SMS_xxxxx
 */
@Slf4j
@Service
public class AliyunSmsServiceImpl implements SmsService {

    @Value("${sms.aliyun.access-key-id:}")
    private String accessKeyId;

    @Value("${sms.aliyun.access-key-secret:}")
    private String accessKeySecret;

    @Value("${sms.aliyun.sign-name:肥哥校园}")
    private String signName;

    @Value("${sms.aliyun.template-code:}")
    private String templateCode;

    @Value("${sms.aliyun.endpoint:dysmsapi.aliyuncs.com}")
    private String endpoint;

    @Value("${spring.profiles.active:dev}")
    private String activeProfile;

    private Client client;

    @PostConstruct
    public void init() {
        // BUG-12修复: prod 下配置缺失直接 fail-fast（原实现静默降级，手机号登录瘫痪只能靠用户投诉发现）
        if (accessKeyId == null || accessKeyId.isEmpty()
                || accessKeySecret == null || accessKeySecret.isEmpty()) {
            if ("prod".equals(activeProfile)) {
                log.error("生产环境阿里云短信服务未配置 accessKeyId/accessKeySecret，启动失败(fail-fast)");
                throw new IllegalStateException(
                        "生产环境必须配置 sms.aliyun.access-key-id / sms.aliyun.access-key-secret");
            }
            log.warn("阿里云短信服务未配置 accessKeyId/accessKeySecret，短信发送将降级为日志输出");
            return;
        }

        try {
            Config config = new Config()
                    .setAccessKeyId(accessKeyId)
                    .setAccessKeySecret(accessKeySecret);
            config.endpoint = endpoint;
            client = new Client(config);
            log.info("阿里云短信服务客户端初始化成功, profile={}", activeProfile);
        } catch (Exception e) {
            // BUG-12修复: prod 下客户端初始化失败同样 fail-fast，避免生产静默降级
            if ("prod".equals(activeProfile)) {
                log.error("生产环境阿里云短信客户端初始化失败: {}", e.getMessage(), e);
                throw new IllegalStateException("阿里云短信客户端初始化失败: " + e.getMessage(), e);
            }
            log.error("阿里云短信服务客户端初始化失败: {}", e.getMessage(), e);
        }
    }

    @Override
    public boolean sendVerifyCode(String phone, String code) {
        // BUG-12修复: 未配置/初始化失败的降级语义仅限非 prod 环境；
        // prod 下必须返回 false 让上层明确感知发送失败，而不是静默丢弃验证码
        if (client == null) {
            if ("prod".equals(activeProfile)) {
                log.error("短信客户端未初始化，验证码发送失败: phone={}", maskPhone(phone));
                return false;
            }
            String maskedPhone = maskPhone(phone);
            log.info("【短信服务降级】验证码已生成: phone={}", maskedPhone);
            return true;
        }

        try {
            SendSmsRequest request = new SendSmsRequest()
                    .setPhoneNumbers(phone)
                    .setSignName(signName)
                    .setTemplateCode(templateCode)
                    .setTemplateParam("{\"code\":\"" + code + "\"}");

            SendSmsResponse response = client.sendSms(request);

            if (response.getBody() != null && "OK".equals(response.getBody().getCode())) {
                log.info("短信验证码发送成功: phone={}", maskPhone(phone));
                return true;
            } else {
                String errCode = response.getBody() != null ? response.getBody().getCode() : "null";
                String errMsg = response.getBody() != null ? response.getBody().getMessage() : "null";
                log.error("短信验证码发送失败: phone={}, errCode={}, errMsg={}",
                        maskPhone(phone), errCode, errMsg);
                return false;
            }
        } catch (Exception e) {
            log.error("短信验证码发送异常: phone={}, error={}", maskPhone(phone), e.getMessage(), e);
            return false;
        }
    }

    /** 日志脱敏: 遮掩手机号中间4位 */
    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 11) return "***";
        return phone.substring(0, 3) + "****" + phone.substring(7);
    }
}
