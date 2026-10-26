package com.feige.v2.infrastructure.channel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.SplittableRandom;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.PaymentGatewayPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 天阙 PaaS 开放平台出站网关（协议见 {@link TianquePaaSCodec} 类注释）。
 *
 * <p>覆盖统一下单（{@code /order/jsapiScan}，微信小程序 payWay=03）、支付查询
 * （{@code /query/tradeQuery}）、申请退款（{@code /order/refund}）与退款查询
 * （{@code /query/refundQuery}）。账单文件下载是独立交付面（文件投递/解析与
 * {@code StatementPage} 的行模型不同构），在它落地前 {@link #fetchStatement} 显式拒绝，
 * 不假装支持。
 *
 * <p>纪律（与 {@link WechatPayGateway} 同一口径）：
 * <ul>
 *   <li>HTTP 走可注入 {@link WechatPayGateway.HttpTransport} 接缝，测试绝不发真网络；</li>
 *   <li>进程内只对 5xx/429 重试；IOException/读超时按「渠道可能已受理」抛
 *       {@link GatewayUnavailableException}，调用方只能改排查询，绝不重发资金请求；</li>
 *   <li>出站 URL 每次请求前过 {@link GatewayUrlGuard}（https/公网双闸，防 DNS 重绑定）；</li>
 *   <li>金额只在边界换算：域内 long 分 ↔ 协议元字符串（{@link TianquePaaSCodec#yuanOf}）。</li>
 * </ul>
 */
public final class TianquePaaSGateway implements PaymentGatewayPort {

    /** 回调验签入口钉过的 RSA 事实标记（{@link TianquePaaSCallbackVerifier} 同款常量）。 */
    public static final String VERIFIED_MARKER = "tianque-paas-rsa-verified";

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private final WechatPayGateway.HttpTransport transport;
    private final TimeProvider time;
    private final JsonMapper mapper = new JsonMapper();
    private final String orgId;
    private final String gatewayUrl;
    private final String appid;
    private final String notifyUrl;
    private final String trmIp;
    private final PrivateKey merchantPrivateKey;
    private final PublicKey platformPublicKey;
    private final GatewayUrlGuard.DnsResolver dns;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final int maxRetries;
    private final SplittableRandom random = new SplittableRandom();

    public TianquePaaSGateway(WechatPayGateway.HttpTransport transport, TimeProvider time,
                              String orgId, String gatewayUrl, String appid, String notifyUrl, String trmIp,
                              String merchantPrivateKeyPem, String platformPublicKeyPem,
                              Duration connectTimeout, Duration readTimeout, int maxRetries) {
        this(transport, time, orgId, gatewayUrl, appid, notifyUrl, trmIp,
                merchantPrivateKeyPem, platformPublicKeyPem, GatewayUrlGuard.JDK_DNS,
                connectTimeout, readTimeout, maxRetries);
    }

    TianquePaaSGateway(WechatPayGateway.HttpTransport transport, TimeProvider time,
                       String orgId, String gatewayUrl, String appid, String notifyUrl, String trmIp,
                       String merchantPrivateKeyPem, String platformPublicKeyPem,
                       GatewayUrlGuard.DnsResolver dns,
                       Duration connectTimeout, Duration readTimeout, int maxRetries) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.time = Objects.requireNonNull(time, "time");
        this.orgId = requireText(orgId, "orgId");
        this.gatewayUrl = requireText(gatewayUrl, "gatewayUrl").replaceAll("/+$", "");
        this.appid = requireText(appid, "appid");
        this.notifyUrl = requireText(notifyUrl, "notifyUrl");
        this.trmIp = requireText(trmIp, "trmIp");
        this.merchantPrivateKey = TianquePaaSCodec.parsePrivateKey(merchantPrivateKeyPem);
        this.platformPublicKey = TianquePaaSCodec.parsePublicKey(platformPublicKeyPem);
        this.dns = Objects.requireNonNull(dns, "dns");
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        Objects.requireNonNull(readTimeout, "readTimeout");
        if (connectTimeout.isNegative() || connectTimeout.isZero() || readTimeout.isNegative()
                || readTimeout.isZero()) {
            throw new IllegalArgumentException("连接/读取超时必须为正");
        }
        if (maxRetries < 0 || maxRetries > 5) {
            throw new IllegalArgumentException("进程内重试上限必须在 0..5 之间");
        }
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.maxRetries = maxRetries;
        // 装配期只做语法闸（本地/内部域名、非 http(s) 让上下文起不来）；
        // DNS 解析挪到每次外呼前：解析器不可用或记录漂移都在出站瞬间裁决。
        GatewayUrlGuard.requireWellFormedHttpUrl(this.gatewayUrl);
    }

    @Override
    public boolean supports(PaymentChannel channel) {
        return channel == PaymentChannel.TIANQUE;
    }

    /**
     * 回调资金事实的网关二次确认：核对验签入口（{@link TianquePaaSCallbackVerifier}）
     * 钉过的 RSA 标记——PaaS 报文没有证书序列号可比对，这一步确认的是
     * "事实来自验签入口"而不是再做一次验签（与历史 MD5 渠道同构）。
     */
    @Override
    public boolean verifySignature(ChannelCallback callback) {
        Objects.requireNonNull(callback, "callback");
        if (!supports(callback.channel())) {
            return false;
        }
        return VERIFIED_MARKER.equals(callback.signature());
    }

    // ------------------------------------------------------------------ 统一下单

    @Override
    public CheckoutTicket createPayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        String openid = requirePayerChannelId(order);
        String ordNo = order.orderId().value();
        Map<String, Object> reqData = new LinkedHashMap<>();
        reqData.put("mno", requireText(order.merchantId(), "merchantId"));
        reqData.put("ordNo", ordNo);
        reqData.put("amt", TianquePaaSCodec.yuanOf(order.amount().minor()));
        reqData.put("payType", "WECHAT");
        // 03 = 微信小程序（聚合支付-统一下单的 payWay 枚举）。
        reqData.put("payWay", "03");
        reqData.put("subject", "飞鸽校园订单 " + ordNo);
        reqData.put("trmIp", trmIp);
        reqData.put("subAppid", appid);
        reqData.put("userId", openid);
        reqData.put("notifyUrl", notifyUrl);
        reqData.put("timeExpire", String.valueOf(expireMinutes(order)));

        JsonNode respData = postVerified("/order/jsapiScan", reqData, "统一下单");
        requireBizAccepted(respData, "统一下单");
        String uuid = TianquePaaSCodec.text(respData.path("uuid").asText(null));
        if (uuid.isBlank()) {
            // 渠道 0000 但无平台单号：协议漂移，不能把无号订单当受理成功。
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙统一下单响应缺少 uuid（平台订单号），拒绝采信");
        }
        Map<String, String> clientParams = checkoutParamsOf(respData);
        return new CheckoutTicket(uuid, order.expiresAt(), clientParams);
    }

    /**
     * 收银台调起参数：PaaS 的 {@code pay*} 前缀翻译为微信
     * {@code Taro.requestPayment} 五要素（timeStamp/nonceStr/package/signType/paySign）。
     * 任一要素缺失即协议漂移——宁可让 worker 重试，也不下发永远拉不起收银台的参数。
     */
    private static Map<String, String> checkoutParamsOf(JsonNode respData) {
        String timeStamp = respData.path("payTimeStamp").asText("");
        String nonceStr = respData.path("paynonceStr").asText("");
        String payPackage = respData.path("payPackage").asText("");
        String signType = respData.path("paySignType").asText("");
        String paySign = respData.path("paySign").asText("");
        if (timeStamp.isBlank() || nonceStr.isBlank() || payPackage.isBlank() || paySign.isBlank()) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of(
                    "天阙统一下单响应缺少收银台参数（payTimeStamp/paynonceStr/payPackage/paySign）");
        }
        return Map.of("timeStamp", timeStamp, "nonceStr", nonceStr, "package", payPackage,
                "signType", signType.isBlank() ? "MD5" : signType, "paySign", paySign);
    }

    // ------------------------------------------------------------------ 支付查询

    @Override
    public PaymentStatus queryPayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        Map<String, Object> reqData = new LinkedHashMap<>();
        reqData.put("mno", requireText(order.merchantId(), "merchantId"));
        reqData.put("ordNo", order.orderId().value());
        JsonNode respData;
        try {
            respData = postVerified("/query/tradeQuery", reqData, "支付查询");
        } catch (com.feige.v2.kernel.error.V2Exception ex) {
            // 渠道拒答/协议漂移：查询是只读动作，未知即返回未知，本地状态不因它改变。
            return PaymentStatus.unknown();
        }
        if (!isBizAccepted(respData)) {
            // 单不存在或未受理（bizCode != 0000）：等回调或下轮查询，不判失败。
            return PaymentStatus.unknown();
        }
        String tranSts = TianquePaaSCodec.text(respData.path("tranSts").asText(""));
        return switch (tranSts) {
            case "SUCCESS" -> new PaymentStatus(ChannelPayOutcome.PAID,
                    channelTxnOf(respData),
                    MoneyOf.minorOf(respData.path("amt").asText("")),
                    paidAtOf(respData));
            case "FAIL", "FAILED", "CLOSED", "REVOKED" -> new PaymentStatus(ChannelPayOutcome.FAILED,
                    channelTxnOf(respData), null, null);
            // 用户支付中是明确的中间态：PENDING 让关单/对账任务知道"还得再查"。
            case "PAYING" -> new PaymentStatus(ChannelPayOutcome.PENDING, channelTxnOf(respData),
                    null, null);
            // 其余未知字串：渠道协议漂移，只能等。
            default -> PaymentStatus.unknown();
        };
    }

    // ------------------------------------------------------------------ 退款

    @Override
    public RefundReceipt refund(RefundOrder refund) {
        Objects.requireNonNull(refund, "refund");
        return postRefund(refund.merchantId(), refund.refundId().value(),
                refund.paymentOrderId().value(), refund.amount().minor(), "校园订单退款");
    }

    @Override
    public RefundReceipt queryRefund(RefundOrder refund) {
        Objects.requireNonNull(refund, "refund");
        Map<String, Object> reqData = new LinkedHashMap<>();
        reqData.put("mno", requireText(refund.merchantId(), "merchantId"));
        reqData.put("ordNo", refund.refundId().value());
        JsonNode respData = postVerified("/query/refundQuery", reqData, "退款查询");
        return refundReceiptOf(respData);
    }

    @Override
    public RefundReceipt queryRefund(String outRefundNo) {
        // 渠道退款查询必须带商户号（mno）：只有退款单号无法定位收单主体，
        // 多渠道路由下统一要求走 queryRefund(RefundOrder)。
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "天阙退款查询必须携带退款单聚合（queryRefund(RefundOrder)）：单号缺少商户号无法定位收单主体");
    }

    /** 晚付退款：全额原路退回，退款单号沿用端口的确定性派生（{@code latepay-<orderId>}）。 */
    @Override
    public RefundReceipt refundLatePayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        return postRefund(order.merchantId(), PaymentGatewayPort.latePaymentRefundNo(order.orderId()),
                order.orderId().value(), order.amount().minor(), "晚到账全额退款");
    }

    private RefundReceipt postRefund(String mno, String outRefundNo, String origOrderNo, long amountMinor,
                                     String reason) {
        Map<String, Object> reqData = new LinkedHashMap<>();
        reqData.put("mno", requireText(mno, "merchantId"));
        reqData.put("ordNo", outRefundNo);
        reqData.put("origOrderNo", origOrderNo);
        reqData.put("amt", TianquePaaSCodec.yuanOf(amountMinor));
        reqData.put("notifyUrl", notifyUrl);
        reqData.put("refundReason", reason);
        JsonNode respData = postVerified("/order/refund", reqData, "申请退款");
        return refundReceiptOf(respData);
    }

    /** {@code tranSts} → 退款结论：REFUNDSUC/REFUNDING/REFUNDFAIL，其余按未知退回。 */
    private static RefundReceipt refundReceiptOf(JsonNode respData) {
        String tranSts = TianquePaaSCodec.text(respData.path("tranSts").asText(""));
        String uuid = TianquePaaSCodec.text(respData.path("uuid").asText(""));
        String amt = respData.path("amt").asText("");
        return switch (tranSts) {
            case "REFUNDSUC" -> new RefundReceipt(uuid, ChannelRefundOutcome.SUCCEEDED,
                    amt.isBlank() ? null : MoneyOf.minorOf(amt), tranSts);
            case "REFUNDING" -> new RefundReceipt(uuid, ChannelRefundOutcome.PROCESSING, null, tranSts);
            case "REFUNDFAIL" -> new RefundReceipt(uuid, ChannelRefundOutcome.FAILED, null, tranSts);
            default -> new RefundReceipt(uuid, ChannelRefundOutcome.UNKNOWN, null, tranSts);
        };
    }

    // ------------------------------------------------------------------ 账单（独立交付面）

    @Override
    public StatementPage fetchStatement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                        String cursor) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "天阙 PaaS 账单文件下载未接入（/capital/fileDownload/getFileUrl 的文件投递与行模型解析"
                        + "是独立交付面），当前渠道对账以支付/退款查询与回调事实为准");
    }

    @Override
    public boolean canImportStatements() {
        return false;
    }

    // ------------------------------------------------------------------ 出站交换

    /**
     * 签名请求 + 验签响应的完整交换；仅对 5xx/429 进程内重试。
     *
     * @throws GatewayUnavailableException 渠道不可达/读超时（渠道可能已受理）
     */
    private JsonNode postVerified(String path, Map<String, Object> reqData, String action) {
        String url = gatewayUrl + path;
        Map<String, String> headers = Map.of("Content-Type", "application/json");
        int attempt = 0;
        WechatPayGateway.HttpTransport.Response last;
        while (true) {
            // 每次外呼前重闸 URL：DNS 记录可能在启动后被改指向内网。
            GatewayUrlGuard.requirePublicHttpUrl(url, dns);
            String body = TianquePaaSCodec.signedRequest(orgId, TianquePaaSCodec.newReqId(), reqData,
                    beijingTimestamp(), merchantPrivateKey);
            try {
                last = transport.send(new WechatPayGateway.HttpTransport.Request(
                        "POST", url, headers, body.getBytes(StandardCharsets.UTF_8),
                        connectTimeout, readTimeout));
            } catch (IOException ex) {
                throw new GatewayUnavailableException(
                        action + " 渠道不可达（渠道可能已受理）：" + ex.getMessage(), ex, true);
            }
            if ((last.status() >= 500 || last.status() == 429) && attempt < maxRetries) {
                attempt++;
                continue;
            }
            break;
        }
        if (last.status() < 200 || last.status() >= 300) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of(
                    action + " 渠道应答 " + last.status() + "（非 2xx 按未受理处理）");
        }
        String responseBody = new String(last.body() == null ? new byte[0] : last.body(), StandardCharsets.UTF_8);
        // verifyResponse 验签通过后返回的就是 respData（业务数据本体），直接树化。
        Map<String, Object> respData = TianquePaaSCodec.verifyResponse(responseBody, platformPublicKey);
        return mapper.valueToTree(respData);
    }

    private String beijingTimestamp() {
        return LocalDateTime.ofInstant(time.now(), BEIJING)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
    }

    private int expireMinutes(PaymentOrder order) {
        long minutes = Duration.between(time.now(), order.expiresAt()).toMinutes();
        // 协议取值 1..1440；本地过期不足 1 分钟也按 1 分钟给渠道，超出按封顶。
        return (int) Math.max(1, Math.min(1440, minutes));
    }

    private static String requirePayerChannelId(PaymentOrder order) {
        String openid = order.payerChannelId();
        if (openid == null || openid.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "订单 " + order.orderId() + " 缺少付款人渠道标识（openid）：天阙 JSAPI 下单必传 userId，"
                            + "请确认下单入口已解析微信绑定");
        }
        return openid;
    }

    private static void requireBizAccepted(JsonNode respData, String action) {
        if (!isBizAccepted(respData)) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙" + action + "业务未受理: bizCode="
                    + respData.path("bizCode").asText("") + " bizMsg=" + respData.path("bizMsg").asText(""));
        }
    }

    private static boolean isBizAccepted(JsonNode respData) {
        return TianquePaaSCodec.CODE_OK.equals(respData.path("bizCode").asText(""));
    }

    private static String channelTxnOf(JsonNode respData) {
        String transactionId = respData.path("transactionId").asText("");
        return transactionId.isBlank() ? respData.path("uuid").asText("") : transactionId;
    }

    private static Instant paidAtOf(JsonNode respData) {
        String payTime = respData.path("payTime").asText("");
        if (payTime.length() == 14) {
            try {
                LocalDateTime local = LocalDateTime.parse(payTime,
                        java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
                return local.atZone(BEIJING).toInstant();
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙 PaaS 配置 " + field + " 不得为空");
        }
        return value.trim();
    }

    /** 金额仅出现在边界换算处：元字符串 → long 分（转 {@code Money.ofMinor} 的中转）。 */
    private static final class MoneyOf {
        static com.feige.v2.kernel.money.Money minorOf(String yuan) {
            return com.feige.v2.kernel.money.Money.ofMinor(TianquePaaSCodec.minorOf(yuan), "CNY");
        }
    }
}
