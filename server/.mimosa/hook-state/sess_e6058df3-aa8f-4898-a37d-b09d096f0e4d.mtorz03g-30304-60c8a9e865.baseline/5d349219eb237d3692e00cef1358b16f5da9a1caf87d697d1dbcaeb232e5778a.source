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

    @Data
    public static class App {
        private String id;
        private String secret;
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
