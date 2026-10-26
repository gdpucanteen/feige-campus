package com.feige.v2.web.rest;

import java.util.LinkedHashMap;
import java.util.Map;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 供应商支付回调交付面（契约 {@code wechatPayCallback} / {@code tianquePayCallback}，
 * {@code security: []}）。
 *
 * <p>三条与业务 Controller 不同的硬约束：
 * <ol>
 *   <li><b>公开路径由验签保护，不由登录态保护</b>——{@code /api/v2/callbacks/} 在发布闸门
 *       （停写/版本）与认证过滤器里都是豁免路径（渠道通知不能拒收，供应商也不发
 *       {@code X-Client-Version}）；资金侧的准入是 {@link CallbackSignatureVerifier} 的验签结论。</li>
 *   <li><b>请求体保持原始字节。</b>签名串基于原始报文计算，Controller 只把它当字符串透传，
 *       不做任何字段绑定或反序列化；协议解析是 infrastructure 验签适配器的职责。</li>
 *   <li><b>错误语义按契约</b>：验签/一致性失败 {@code PAYMENT_CALLBACK_*} → 400（V2 错误信封），
 *       处理中的意外 → 500，供应商按非 2xx 自动重试；只有确认受理才回 200 应答体。
 *       重复通知同样返回 200（应用层收件箱判重，走 EVENT_ALREADY_CONSUMED 语义）。</li>
 * </ol>
 *
 * <h2>天阙历史协议入口</h2>
 * <p>天阙与微信走<b>独立端口</b> {@link TianqueCallbackHandler}，绝不复用微信验签器，也不把
 * 天阙报文解析成微信 DTO（契约 {@code x-provider-verification: tianque-md5-signature}）。
 * 交付层只做路由、原始透传与供应商应答协议；MD5 验签、报文翻译与回调 Inbox 的复用都在
 * 端口实现（money/infrastructure 侧）内完成。端口未装配时 fail-closed 503——供应商按非 2xx
 * 自动重试，绝不假装受理（假装受理 = 通知丢失）。
 */
@RestController
@RequestMapping("/api/v2/callbacks")
public class PaymentCallbackController {

    private final PaymentCallbackApplicationService callbacks;
    private final ObjectProvider<TianqueCallbackHandler> tianque;

    public PaymentCallbackController(PaymentCallbackApplicationService callbacks,
                                     ObjectProvider<TianqueCallbackHandler> tianque) {
        this.callbacks = callbacks;
        this.tianque = tianque;
    }

    @PostMapping(value = "/wechat/pay", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CallbackAck wechatPay(@RequestBody String rawBody, HttpServletRequest request) {
        PaymentApplicationService.CallbackResult result = callbacks.handlePayNotification(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.WECHAT,
                        collectHeaders(request), rawBody));
        return new CallbackAck("SUCCESS", result.status().name());
    }

    /**
     * 天阙校园支付回调（契约 {@code tianquePayCallback}）。原始报文透传给独立端口，
     * 验签/幂等/收件箱全在端口实现内，与微信同一套 Inbox 但不同验签协议。
     *
     * <p>应答按天阙协议钉死 {@code {"code":"success","msg":"成功"}}（PaaS 文档要求，
     * 未正确应答会重试 10 次）：本路由走到这里就意味着验签/归属/收件箱都已受理，
     * 业务结论（首收/重复/忽略）对渠道无差别，都回同一句成功应答。
     */
    @PostMapping(value = "/tianque/pay", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TianqueCallbackAck tianquePay(@RequestBody String rawBody, HttpServletRequest request) {
        TianqueCallbackHandler handler = tianque.getIfAvailable();
        if (handler == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("天阙回调通道未装配");
        }
        handler.handleTianquePayNotification(collectHeaders(request), rawBody);
        return new TianqueCallbackAck("success", "成功");
    }

    private static Map<String, String> collectHeaders(HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        var headerNames = request.getHeaderNames();
        if (headerNames != null) {
            while (headerNames.hasMoreElements()) {
                String name = headerNames.nextElement();
                headers.put(name, request.getHeader(name));
            }
        }
        return headers;
    }

    /**
     * 天阙回调端口：实现在 money/infrastructure（渠道协议适配器职责）。
     *
     * <p>实现方契约：入参 headers + 原始报文；内部完成 MD5 验签（签名基于原文）、报文翻译、
     * 商户归属与 {@code PaymentCallbackApplicationService} 收件箱判重；验签失败抛
     * {@code PAYMENT_CALLBACK_*} V2Exception 由交付层按契约映射 400/409。端口实现被 bootstrap
     * 装配前，本路由按 fail-closed 503 应答。
     */
    public interface TianqueCallbackHandler {

        PaymentApplicationService.CallbackResult handleTianquePayNotification(Map<String, String> headers,
                                                                              String rawBody);
    }

    /** 契约 {@code ProviderCallbackAck}：供应商协议应答码，与 V2 错误码无关。 */
    public record CallbackAck(String code, String message) {
    }

    /**
     * 契约 {@code TianqueCallbackAck}：天阙协议的受理应答（字段名 {@code msg}、code 小写
     * success，均为渠道文档钉死的字面量；与 {@link CallbackAck} 的 code/message 形状不同，
     * 不能复用——字段名对不上渠道就当未受理，重试 10 次）。
     */
    public record TianqueCallbackAck(String code, String msg) {
    }
}
