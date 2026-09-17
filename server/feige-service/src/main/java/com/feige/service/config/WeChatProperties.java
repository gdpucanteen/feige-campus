package com.feige.service.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 微信支付配置属性
 * 对齐旧系统 WeChatProperties
 */
@Component
@ConfigurationProperties(prefix = "wechat")
@Data
public class WeChatProperties {

    /** 小程序appId */
    private App app = new App();

    /** 商户配置 */
    private Mch mch = new Mch();

    /** 支付方式: wechat / TianQue */
    private String payway = "wechat";

    /**
     * P0-5: 微信消息推送配置（内容安全 mediaCheckAsync 回调依赖服务器消息推送）
     * 需在小程序后台"开发-服务器配置"填写推送 URL(/v1/wx/push) 并开启 JSON 格式
     */
    private Push push = new Push();

    @Data
    public static class App {
        private String id;
        private String secret;
    }

    @Data
    public static class Push {
        /** 服务器配置校验 Token（WeChat 控制台设置的 Token） */
        private String token;

        /**
         * V2复审修复(V2-5): 消息加解密 EncodingAESKey（控制台"消息加解密Key"，43位字符）。
         * 明文/兼容模式可不配置；安全(加密)模式必须配置，否则加密推送无法解密。
         */
        private String encodingAesKey;
    }

    @Data
    public static class Mch {
        private String id;
        private String apiV3Key;
        private String certPath;
        private String privateKeyPath;
        private String mchSerialNo;
        private String notifyUrl;
        private String refundNotifyUrl;
        private String transferNotifyUrl;
    }
}
