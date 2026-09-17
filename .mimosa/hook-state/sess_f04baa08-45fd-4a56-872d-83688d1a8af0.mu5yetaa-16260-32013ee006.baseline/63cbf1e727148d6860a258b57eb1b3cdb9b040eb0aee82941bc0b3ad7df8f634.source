package com.feige.service.domain.user.service;

/**
 * 短信发送服务接口
 * <p>
 * INFRA-051: 生产环境 SMS 短信服务接入
 * 支持阿里云短信服务商，开发环境可降级为日志输出
 */
public interface SmsService {

    /**
     * 发送短信验证码
     *
     * @param phone 手机号（明文）
     * @param code  验证码
     * @return 发送是否成功
     */
    boolean sendVerifyCode(String phone, String code);
}
