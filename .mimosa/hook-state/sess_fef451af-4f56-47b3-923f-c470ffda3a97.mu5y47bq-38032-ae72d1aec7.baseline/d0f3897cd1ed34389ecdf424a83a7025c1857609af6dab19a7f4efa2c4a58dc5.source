package com.feige.service.config;

import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 微信支付配置
 *
 * 改造: 委托给 DynamicPayConfigManager，支持管理后台在线配置动态生效。
 * 优先使用数据库配置（DynamicPayConfigManager），回退到 application.yml 静态配置。
 *
 * Bean注入策略:
 * - 启动时 DynamicPayConfigManager.init() 已经初始化SDK
 * - 这里通过 @Primary 让动态管理器优先于静态初始化
 */
@Slf4j
@Configuration
public class WeChatPayConfig {

    private final DynamicPayConfigManager dynamicPayConfigManager;
    private final WeChatProperties weChatProperties;

    public WeChatPayConfig(DynamicPayConfigManager dynamicPayConfigManager,
                           WeChatProperties weChatProperties) {
        this.dynamicPayConfigManager = dynamicPayConfigManager;
        this.weChatProperties = weChatProperties;
    }

    /**
     * 获取商户号（优先从动态配置获取）
     */
    public String getMerchantId() {
        String mchId = dynamicPayConfigManager.getMerchantId();
        return mchId != null ? mchId : weChatProperties.getMch().getId();
    }

    /**
     * 获取 API V3 密钥（优先从动态配置获取）
     */
    public String getApiV3Key() {
        return dynamicPayConfigManager.getApiV3Key();
    }

    /**
     * 获取 JsapiService（优先从动态配置获取）
     */
    public JsapiService getJsapiService() {
        return dynamicPayConfigManager.getJsapiService();
    }

    /**
     * 获取 JsapiServiceExtension（优先从动态配置获取）
     */
    public JsapiServiceExtension getJsapiServiceExtension() {
        return dynamicPayConfigManager.getJsapiServiceExtension();
    }

    /**
     * 获取 RefundService（优先从动态配置获取）
     */
    public com.wechat.pay.java.service.refund.RefundService getRefundService() {
        Config config = dynamicPayConfigManager.getSdkConfig();
        if (config == null) {
            return null;
        }
        return new com.wechat.pay.java.service.refund.RefundService.Builder().config(config).build();
    }

    /**
     * 获取分账服务（优先从动态配置获取）— P2: 二手闲置结算模式（微信分账）
     */
    public com.wechat.pay.java.service.profitsharing.ProfitsharingService getProfitsharingService() {
        Config config = dynamicPayConfigManager.getSdkConfig();
        if (config == null) {
            return null;
        }
        return new com.wechat.pay.java.service.profitsharing.ProfitsharingService.Builder().config(config).build();
    }

    /**
     * 获取 SDK Config
     */
    public Config getSdkConfig() {
        return dynamicPayConfigManager.getSdkConfig();
    }

    /**
     * 获取随行付商户密钥（优先从动态配置获取）
     * SVC-PAYCFG-02 修复: 使用实例字段而非 System.setProperty
     */
    public String getTianqueMerchantKey() {
        return dynamicPayConfigManager.getTianqueMerchantKey();
    }

    /**
     * Spring Bean — 委托给动态管理器
     * 注意: 返回值可能为null（配置不完整时），调用方需null检查
     */
    @Bean
    @Primary
    public JsapiService jsapiService() {
        JsapiService service = dynamicPayConfigManager.getJsapiService();
        if (service == null) {
            log.warn("JsapiService 未初始化（微信支付配置不完整），请在管理后台配置支付参数");
        }
        return service;
    }

    @Bean
    @Primary
    public JsapiServiceExtension jsapiServiceExtension() {
        return dynamicPayConfigManager.getJsapiServiceExtension();
    }
}
