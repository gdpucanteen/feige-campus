package com.feige.v2.web.rest;

import java.util.Map;

import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 支付回调端口的装配：天阙历史协议入口（{@link PaymentCallbackController} 内嵌端口
 * {@code TianqueCallbackHandler}）的生产适配。
 *
 * <p>适配只有一行职责：把 HTTP 交付面收到的原始头 + 原始报文按<b>天阙渠道</b>交给
 * {@link PaymentCallbackApplicationService}——验签（infrastructure 的
 * {@code TianqueCallbackVerifier}，经 bootstrap 按渠道路由进应用服务）、收件箱幂等、
 * 商户归属、状态机迁移与事件发布全部复用微信回调的同一条链路，这是契约
 * {@code tianquePayCallback} 描述"与微信回调同一套 Inbox/幂等/校验规则，仅供应商报文
 * 与验签方式不同"的直接实现。
 *
 * <p>装配条件 {@code feige.v2.payment.tianque.enabled=true}；未装配时控制器按
 * ObjectProvider 判空 fail-closed 503（供应商自动重试，配置补齐后自愈）。
 * 渠道验签器/网关的对应条件装配在 bootstrap（与微信验签器同一批配置键的校验口径）；
 * 天阙商户号必须登记进 {@code feige.v2.payment.wechat.merchant-tenants}，否则回调在
 * 商户归属门口被拒（装配期校验见 V2MoneyConfiguration）。
 */
@Configuration(proxyBeanMethods = false)
public class PaymentCallbackConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "feige.v2.payment.tianque", name = "enabled", havingValue = "true")
    public PaymentCallbackController.TianqueCallbackHandler tianqueCallbackHandler(
            PaymentCallbackApplicationService callbacks) {
        return (Map<String, String> headers, String rawBody) -> callbacks.handlePayNotification(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, headers, rawBody));
    }
}
