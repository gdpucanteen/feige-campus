package com.feige.v2.web.rest;

import java.util.LinkedHashMap;
import java.util.Map;

import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 供应商支付回调交付面（契约 {@code wechatPayCallback}，{@code security: []}）。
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
 */
@RestController
@RequestMapping("/api/v2/callbacks")
public class PaymentCallbackController {

    private final PaymentCallbackApplicationService callbacks;

    public PaymentCallbackController(PaymentCallbackApplicationService callbacks) {
        this.callbacks = callbacks;
    }

    @PostMapping(value = "/wechat/pay", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CallbackAck wechatPay(@RequestBody String rawBody, HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        var headerNames = request.getHeaderNames();
        if (headerNames != null) {
            while (headerNames.hasMoreElements()) {
                String name = headerNames.nextElement();
                headers.put(name, request.getHeader(name));
            }
        }
        PaymentApplicationService.CallbackResult result = callbacks.handleWechatPayNotification(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.WECHAT, headers, rawBody));
        return new CallbackAck("SUCCESS", result.status().name());
    }

    /** 契约 {@code ProviderCallbackAck}：供应商协议应答码，与 V2 错误码无关。 */
    public record CallbackAck(String code, String message) {
    }
}
