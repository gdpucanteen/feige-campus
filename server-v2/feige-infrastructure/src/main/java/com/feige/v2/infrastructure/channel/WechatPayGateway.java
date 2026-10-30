package com.feige.v2.infrastructure.channel;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SplittableRandom;
import java.util.zip.GZIPInputStream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.ReconciliationPort;

/**
 * 微信支付 APIv3 网关适配器（{@link PaymentGatewayPort} 的真实现，V2 只用 JDK HttpClient，
 * 不引入厂商 SDK）。
 *
 * <p>结构上的关键决定：
 * <ul>
 *   <li><b>HTTP 是可注入的接缝</b>：构造器收 {@link HttpTransport}，单测用假传输覆盖
 *       成功/超时/5xx 重试边界/响应验签失败，绝不发真网络请求；生产装配传
 *       {@link #jdkTransport(Duration)}。连接与读取超时是构造参数，不使用任何默认网络值。</li>
 *   <li><b>幂等锚 = 商户单号</b>：下单 {@code out_trade_no} 与退款 {@code out_refund_no}
 *       都由本地 ID 确定性派生，与回调侧约定（{@code CallbackSignatureVerifier.Translation}）
 *       同源——超时后的补偿路径"先查询后重发"因此安全，渠道天然按单号去重。</li>
 *   <li><b>结果未知 ≠ 失败</b>：读超时/响应验签失败抛
 *       {@code GatewayUnavailableException(channelMayHaveAccepted=true)}，worker 只能排查询任务；
 *       只有 5xx（渠道明确没受理）才在进程内按 {@code maxRetries} 重试。</li>
 *   <li><b>响应同样验签</b>：微信对响应报文签名（Wechatpay-* 头）。验不过的响应一律按
 *       "未知"处理而不是采信内容——这是资金数据不信任传输层的最后一道闸。</li>
 * </ul>
 *
 * <p>已知边界（BLOCKED 项，装配前需与渠道确认）：部分退款需要原订单实付金额
 * {@code amount.total}，端口 {@code RefundOrder} 不携带它；本实现先查原订单取
 * {@code total} 再提交退款（两次渠道调用），装配组若希望省一次往返，需要在端口上补金额。
 */
public final class WechatPayGateway implements PaymentGatewayPort {

    /** HTTP 接缝：一个请求进、一个响应出，异常只可能是 IOException（含超时）。 */
    public interface HttpTransport {

        Response send(Request request) throws IOException;

        /**
         * 请求/响应都自带<b>入向复制 + 出向克隆</b>：报文正文与头部是可重放的支付事实，
         * 调用方拿到引用后改写一个字节，验签过的内容就和发出去的不是同一份。
         * 这与"不可变 record"是两件事——record 只保证引用不变，不保证引用背后的数组/Map 不变。
         */
        record Request(String method, String url, Map<String, String> headers, byte[] body,
                       Duration connectTimeout, Duration readTimeout) {

            public Request {
                headers = headers == null ? Map.of() : Map.copyOf(headers);
                body = body == null ? null : body.clone();
            }

            @Override
            public byte[] body() {
                return body == null ? null : body.clone();
            }
        }

        record Response(int status, Map<String, String> headers, byte[] body) {

            public Response {
                headers = headers == null ? Map.of() : Map.copyOf(headers);
                body = body == null ? null : body.clone();
            }

            @Override
            public byte[] body() {
                return body == null ? null : body.clone();
            }
        }
    }

    public static final String HEADER_AUTHORIZATION = "Authorization";
    public static final String HEADER_TIMESTAMP = "Wechatpay-Timestamp";
    public static final String HEADER_NONCE = "Wechatpay-Nonce";
    public static final String HEADER_SIGNATURE = "Wechatpay-Signature";
    public static final String HEADER_SERIAL = "Wechatpay-Serial";
    public static final String SCHEMA = "WECHATPAY2-SHA256-RSA2048";

    private static final DateTimeFormatter RFC3339 = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final WechatPayV3Crypto crypto;
    private final HttpTransport transport;
    private final TimeProvider time;
    private final JsonMapper mapper;
    private final String appId;
    private final String notifyUrl;
    private final String refundNotifyUrl;
    private final String baseUrl;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final int maxRetries;
    private final SplittableRandom random = new SplittableRandom();
    /**
     * 传输层熔断器：只统计"请求没拿到响应"（连接失败/读超时/中断），不把业务 4xx/5xx
     * 当作熔断信号——那两类都已经有各自的返回处理。OPEN 期间请求不会发出，按
     * {@code channelMayHaveAccepted=false} 快速失败，调用方可安全地稍后重试。
     */
    private final io.github.resilience4j.circuitbreaker.CircuitBreaker circuitBreaker;
    private com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    public WechatPayGateway(WechatPayV3Crypto crypto, HttpTransport transport, TimeProvider time,
                            String appId, String notifyUrl, String refundNotifyUrl, String baseUrl,
                            Duration connectTimeout, Duration readTimeout, int maxRetries) {
        this.crypto = Objects.requireNonNull(crypto, "crypto");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.time = Objects.requireNonNull(time, "time");
        this.mapper = new JsonMapper();
        this.appId = requireText(appId, "appId");
        this.notifyUrl = requireText(notifyUrl, "notifyUrl");
        this.refundNotifyUrl = refundNotifyUrl == null || refundNotifyUrl.isBlank() ? null : refundNotifyUrl.trim();
        this.baseUrl = requireText(baseUrl, "baseUrl").replaceAll("/+$", "");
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
        this.circuitBreaker = io.github.resilience4j.circuitbreaker.CircuitBreaker.of("wechat-pay",
                io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.custom()
                        .slidingWindowSize(20)
                        .minimumNumberOfCalls(10)
                        .failureRateThreshold(50f)
                        .waitDurationInOpenState(Duration.ofSeconds(30))
                        .permittedNumberOfCallsInHalfOpenState(2)
                        .build());
        this.circuitBreaker.getEventPublisher().onStateTransition(event ->
                metrics.externalCallCircuitOpen("wechat",
                        event.getStateTransition().getToState()
                                == io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN));
    }

    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        metrics.externalCallCircuitOpen("wechat",
                circuitBreaker.getState()
                        == io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN);
    }

    /** 生产装配用：JDK HttpClient 接缝。测试绝不调用（注入假传输）。 */
    public static HttpTransport jdkTransport(Duration connectTimeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        return request -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(request.url()))
                    .timeout(request.readTimeout())
                    .header("Accept", "application/json");
            request.headers().forEach(builder::header);
            if ("POST".equals(request.method())) {
                builder.POST(HttpRequest.BodyPublishers.ofByteArray(request.body()));
            } else {
                builder.GET();
            }
            HttpResponse<byte[]> response;
            try {
                response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException("渠道请求被中断", ex);
            }
            Map<String, String> headers = new LinkedHashMap<>();
            response.headers().map().forEach((name, values) -> {
                if (!values.isEmpty()) {
                    headers.put(name, values.get(0));
                }
            });
            return new HttpTransport.Response(response.statusCode(), headers, response.body());
        };
    }

    /** 供兄弟适配器（提现出款）读取收单侧 appId。 */
    public String appId() {
        return appId;
    }

    public boolean supports(PaymentChannel channel) {
        return channel == PaymentChannel.WECHAT || channel == PaymentChannel.WECHAT_FALLBACK;
    }

    /**
     * 回调的二次确认：验签（RSA）已在 {@code CallbackSignatureVerifier} 入口完成一次，
     * 这里的 {@code signature} 携带的是已验证的钉扎证书序列号——与当前配置一致才放行。
     */
    @Override
    public boolean verifySignature(ChannelCallback callback) {
        Objects.requireNonNull(callback, "callback");
        if (!supports(callback.channel())) {
            return false;
        }
        return crypto.certificateSerialNumber().equals(callback.signature());
    }

    // ------------------------------------------------------------------ 下单

    @Override
    public CheckoutTicket createPayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        String outTradeNo = order.orderId().value();
        // JSAPI 下单协议必传 payer.openid（微信侧会拒绝无 payer 的下单）：付款人渠道标识
        // 由下单入口解析进订单（V104 payer_channel_id），这里只做必查——缺值宁可 503，
        // 也不向渠道发送一个必败请求再让 worker 无意义重试。
        String payerOpenid = order.payerChannelId();
        if (payerOpenid == null || payerOpenid.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("订单 " + outTradeNo
                    + " 缺少付款人渠道标识（openid）：JSAPI 下单必传，请确认下单入口已解析微信绑定");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mchid", crypto.merchantId());
        body.put("appid", appId);
        body.put("description", "feige-campus order " + outTradeNo);
        body.put("out_trade_no", outTradeNo);
        body.put("time_expire", rfc3339(order.expiresAt()));
        body.put("notify_url", notifyUrl);
        body.put("payer", Map.of("openid", payerOpenid));
        body.put("amount", Map.of("total", order.amount().minor(), "currency", order.amount().currency()));

        HttpTransport.Response response = postWithRetry("/v3/pay/transactions/jsapi", body);
        String bodyText = requireVerifiedBody(response, "下单");
        JsonNode payload = parse(bodyText, "下单");
        String prepayId = payload.path("prepay_id").asText(null);
        if (prepayId == null || prepayId.isBlank()) {
            // 渠道 200 但没有预支付单号：按协议漂移处理，绝不能把空单号当成下单成功。
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("下单响应缺少 prepay_id，按渠道协议漂移拒绝");
        }
        return new CheckoutTicket(outTradeNo, order.expiresAt(),
                clientPaymentParams(prepayId, time.now()));
    }

    /**
     * 小程序调起支付五要素（timeStamp/nonceStr/package/signType/paySign）：
     * {@code wx.requestPayment} 的入参形状，paySign 由商户私钥对
     * {@code appId\ntimeStamp\nnonceStr\nprepay_id=…\n} 签出（微信 V3 客户端签名）。
     */
    private Map<String, String> clientPaymentParams(String prepayId, Instant now) {
        String timeStamp = String.valueOf(now.getEpochSecond());
        String nonceStr = nonce();
        return Map.of(
                "timeStamp", timeStamp,
                "nonceStr", nonceStr,
                "package", "prepay_id=" + prepayId,
                "signType", "RSA",
                "paySign", crypto.signClientPayment(appId, timeStamp, nonceStr, prepayId));
    }

    /**
     * 通用签名 POST（兄弟适配器如提现出款复用）：商户私钥签 Authorization → POST（5xx/429 预算内重试）
     * → 平台签名验证 → 解析 JSON。非 2xx / 验签不过按 PAYMENT_GATEWAY_UNAVAILABLE 抛出。
     */
    public JsonNode postSignedJson(String path, Map<String, Object> body, String action) {
        return parse(requireVerifiedBody(postWithRetry(path, body), action), action);
    }

    // ------------------------------------------------------------------ 查询

    @Override
    public PaymentStatus queryPayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        String outTradeNo = order.orderId().value();
        HttpTransport.Response response;
        try {
            response = exchange("GET", "/v3/pay/out-trade-no/" + outTradeNo + "?mchid=" + crypto.merchantId(),
                    null);
        } catch (IOException ex) {
            // 渠道不可达：调用方只能稍后重试，不得改本地状态。
            return PaymentStatus.unknown();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return PaymentStatus.unknown();
        }
        if (response.status() < 200 || response.status() >= 300) {
            return PaymentStatus.unknown();
        }
        if (!responseSignatureValid(response)) {
            // 验不过的响应不能采信：查询是只读操作，返回未知即可（与"渠道不可达"同一分支）。
            return PaymentStatus.unknown();
        }
        JsonNode payload = parse(new String(response.body(), UTF_8), "查询");
        return mapTradeState(payload, outTradeNo);
    }

    /** 交易状态归一；ORDERNOTEXIST 不判失败——用户可能尚未支付，只能等回调或下轮查询。 */
    private PaymentStatus mapTradeState(JsonNode payload, String outTradeNo) {
        String tradeState = payload.path("trade_state").asText("");
        return switch (tradeState.toUpperCase(Locale.ROOT)) {
            case "SUCCESS" -> new PaymentStatus(ChannelPayOutcome.PAID, outTradeNo,
                    Money.ofMinor(payload.path("amount").path("total").asLong(0L),
                            payload.path("amount").path("currency").asText(Money.CNY)),
                    parseInstant(payload.path("success_time").asText(null)));
            case "PAYERROR", "CLOSED", "REVOKED" -> new PaymentStatus(ChannelPayOutcome.FAILED, outTradeNo,
                    null, null);
            // REFUND：收款事实已发生（退款由本地退款单跟踪），支付订单侧仍按已收处理。
            case "REFUND", "NOTPAY", "USERPAYING", "ACCEPT" -> new PaymentStatus(ChannelPayOutcome.PENDING,
                    outTradeNo, null, null);
            default -> PaymentStatus.unknown();
        };
    }

    // ------------------------------------------------------------------ 退款

    @Override
    public RefundReceipt refund(RefundOrder refund) {
        Objects.requireNonNull(refund, "refund");
        long originalTotal = originalTotalOf(refund);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("out_trade_no", refund.paymentOrderId().value());
        body.put("out_refund_no", refund.refundId().value());
        if (refundNotifyUrl != null) {
            body.put("notify_url", refundNotifyUrl);
        }
        Map<String, Object> amount = new LinkedHashMap<>();
        amount.put("refund", refund.amount().minor());
        amount.put("total", originalTotal);
        amount.put("currency", refund.amount().currency());
        body.put("amount", amount);

        HttpTransport.Response response = postWithRetry("/v3/refund/domestic/refunds", body);
        String bodyText = requireVerifiedBody(response, "退款");
        JsonNode payload = parse(bodyText, "退款");
        return mapRefundStatus(payload.path("status").asText(""), payload.path("refund_id").asText(null),
                refund.amount().minor(), refund.amount().currency());
    }

    /** 部分退款需要原订单实付总额：先查询渠道原单，取不到就明确失败，绝不拿退款金额冒充 total。 */
    private long originalTotalOf(RefundOrder refund) {
        HttpTransport.Response response;
        try {
            response = exchange("GET",
                    "/v3/pay/out-trade-no/" + refund.paymentOrderId().value() + "?mchid=" + crypto.merchantId(),
                    null);
        } catch (IOException ex) {
            throw new GatewayUnavailableException("退款前查询原订单失败，退款尚未提交", ex, false);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GatewayUnavailableException("退款前查询被中断，退款尚未提交", ex, false);
        }
        if (response.status() < 200 || response.status() >= 300 || !responseSignatureValid(response)) {
            throw new GatewayUnavailableException("退款前查询原订单结果未知，退款尚未提交", null, false);
        }
        JsonNode payload = parse(new String(response.body(), UTF_8), "退款前查询");
        if (!"SUCCESS".equalsIgnoreCase(payload.path("trade_state").asText(""))) {
            throw ErrorCode.PAYMENT_ORDER_NOT_PAYABLE.of("渠道订单 " + refund.paymentOrderId()
                    + " 状态 " + payload.path("trade_state").asText("UNKNOWN") + "，不可退款");
        }
        long total = payload.path("amount").path("total").asLong(-1L);
        if (total <= 0) {
            throw new GatewayUnavailableException("渠道原订单缺少实付金额，退款尚未提交", null, false);
        }
        return total;
    }

    // ------------------------------------------------------------------ 账单与退款查询

    @Override
    public boolean canImportStatements() {
        return true;
    }

    /** 晚付原路退款的商户退款号：与端口约定同源（{@code PaymentGatewayPort#latePaymentRefundNo}）。 */
    static String latePaymentRefundNo(PublicId orderId) {
        return PaymentGatewayPort.latePaymentRefundNo(orderId);
    }

    @Override
    public RefundReceipt queryRefund(String outRefundNo) {
        if (outRefundNo == null || outRefundNo.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("查询退款必须携带商户退款号");
        }
        HttpTransport.Response response;
        try {
            response = exchange("GET", "/v3/refund/domestic/refunds/" + outRefundNo
                    + "?mchid=" + crypto.merchantId(), null);
        } catch (IOException ex) {
            return RefundReceipt.unknown();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return RefundReceipt.unknown();
        }
        if (response.status() < 200 || response.status() >= 300 || !responseSignatureValid(response)) {
            return RefundReceipt.unknown();
        }
        JsonNode payload = parse(new String(response.body(), UTF_8), "退款查询");
        return mapRefundStatus(payload.path("status").asText(""), payload.path("refund_id").asText(null),
                payload.path("amount").path("refund").asLong(0L),
                payload.path("amount").path("currency").asText(Money.CNY));
    }

    @Override
    public RefundReceipt refundLatePayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        // 原路退回必须按原交易退：先拿渠道侧的实付金额（SUCCESS 才成立），再提交退款。
        long originalTotal = channelPaidTotalOf(order.orderId().value());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("out_trade_no", order.orderId().value());
        body.put("out_refund_no", latePaymentRefundNo(order.orderId()));
        if (refundNotifyUrl != null) {
            body.put("notify_url", refundNotifyUrl);
        }
        Map<String, Object> amount = new LinkedHashMap<>();
        amount.put("refund", originalTotal);
        amount.put("total", originalTotal);
        amount.put("currency", order.amount().currency());
        body.put("amount", amount);

        HttpTransport.Response response = postWithRetry("/v3/refund/domestic/refunds", body);
        String bodyText = requireVerifiedBody(response, "晚付原路退款");
        JsonNode payload = parse(bodyText, "晚付原路退款");
        return mapRefundStatus(payload.path("status").asText(""), payload.path("refund_id").asText(null),
                payload.path("amount").path("refund").asLong(originalTotal), order.amount().currency());
    }

    @Override
    public StatementPage fetchStatement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                        String cursor) {
        Objects.requireNonNull(channel);
        Objects.requireNonNull(statementDate);
        if (!supports(channel)) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道 " + channel + " 不由微信网关受理，账单无法拉取");
        }
        if (!merchantId.equals(crypto.merchantId())) {
            // 一个网关实例只持有一份证书：请求别的商户号的账单必然签名不过，提前拒绝。
            throw ErrorCode.VALIDATION_FAILED.of("账单商户号 " + merchantId + " 与网关证书商户号 "
                    + crypto.merchantId() + " 不一致");
        }
        if (cursor != null && !cursor.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("微信交易账单单日单文件，不支持翻页游标");
        }
        String billDate = statementDate.format(DateTimeFormatter.BASIC_ISO_DATE);
        HttpTransport.Response listing;
        try {
            listing = exchange("GET", "/v3/bill/tradebill?bill_date=" + billDate
                    + "&account_type=ALL&mchid=" + crypto.merchantId(), null);
        } catch (IOException ex) {
            throw new GatewayUnavailableException("账单清单请求失败: " + billDate, ex, true);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GatewayUnavailableException("账单清单请求被中断: " + billDate, ex, false);
        }
        if (listing.status() == 404 || listing.status() == 400) {
            // 账单未生成（微信在次日 10 点后可取）：调用方按"稍后重试"处理。
            throw new GatewayUnavailableException("账单 " + billDate + " 尚未生成（HTTP " + listing.status() + "）",
                    null, true);
        }
        String listingBody = requireVerifiedBody(listing, "账单清单");
        String downloadUrl = parse(listingBody, "账单清单").path("download_url").asText(null);
        if (downloadUrl == null || downloadUrl.isBlank()) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("账单清单缺少 download_url，按渠道协议漂移拒绝");
        }
        byte[] csv = downloadBill(downloadUrl);
        return new StatementPage(parseTradeBillCsv(channel, csv, statementDate), null);
    }

    /** 下载账单文件（gzip CSV）。下载走签名请求；内容以清单里的摘要自证完整性。 */
    private byte[] downloadBill(String downloadUrl) {
        HttpTransport.Response response;
        try {
            response = exchangeAbsolute("GET", downloadUrl, null);
        } catch (IOException ex) {
            throw new GatewayUnavailableException("账单文件下载失败", ex, true);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GatewayUnavailableException("账单文件下载被中断", ex, false);
        }
        if (response.status() < 200 || response.status() >= 300) {
            throw new GatewayUnavailableException("账单文件下载失败（HTTP " + response.status() + "）", null, true);
        }
        byte[] raw = response.body() == null ? new byte[0] : response.body();
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0x1F && (raw[1] & 0xFF) == 0x8B) {
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                return gzip.readAllBytes();
            } catch (IOException ex) {
                throw new GatewayUnavailableException("账单文件解压失败", ex, true);
            }
        }
        return raw;
    }

    /**
     * 解析微信交易账单 CSV。
     *
     * <p>格式要点（与渠道确认过格式漂移时，只改这里，别动对账）：首行表头按<b>列名</b>定位
     * （列顺序渠道可调）；金额为元（十进制）；尾部汇总行首格不是日期，直接终止；
     * 单元格可能被反引号/引号包裹（Excel 兼容产物），剥掉后再用。
     */
    List<ReconciliationPort.ChannelStatementLine> parseTradeBillCsv(PaymentChannel channel, byte[] csv,
                                                                    LocalDate statementDate) {
        String text = new String(csv, UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        String[] lines = text.split("\r\n|\n|\r");
        if (lines.length == 0 || lines[0].isBlank()) {
            throw new GatewayUnavailableException("账单文件为空，按渠道协议漂移拒绝", null, true);
        }
        Map<String, Integer> header = new LinkedHashMap<>();
        String[] headers = splitCsvLine(lines[0]);
        for (int i = 0; i < headers.length; i++) {
            header.putIfAbsent(stripCell(headers[i]), i);
        }
        Integer outTradeNoIdx = requireColumn(header, "商户订单号");
        Integer channelTxnIdx = requireColumn(header, "微信支付订单号");
        Integer stateIdx = requireColumn(header, "交易状态");
        Integer amountIdx = header.containsKey("订单金额") ? header.get("订单金额") : requireColumn(header, "应结订单金额");
        Integer currencyIdx = requireColumn(header, "货币种类");

        List<ReconciliationPort.ChannelStatementLine> parsed = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            String[] cells = splitCsvLine(lines[i]);
            String first = stripCell(cells.length > 0 ? cells[0] : "");
            if (!first.matches("\\d{4}-\\d{2}-\\d{2}")) {
                // 汇总行/说明行：首格不是记账日期，其后不再有数据行。
                break;
            }
            if (cells.length <= Math.max(outTradeNoIdx, Math.max(channelTxnIdx,
                    Math.max(stateIdx, Math.max(amountIdx, currencyIdx))))) {
                throw new GatewayUnavailableException("账单第 " + (i + 1) + " 行列数不足，按渠道协议漂移拒绝", null, true);
            }
            String outTradeNo = stripCell(cells[outTradeNoIdx]);
            String channelTxn = stripCell(cells[channelTxnIdx]);
            String state = stripCell(cells[stateIdx]).toUpperCase(Locale.ROOT);
            String currency = stripCell(cells[currencyIdx]);
            Money billed;
            try {
                billed = Money.ofMinor(new BigDecimal(stripCell(cells[amountIdx]))
                        .movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact(), currency);
            } catch (ArithmeticException | NumberFormatException ex) {
                throw new GatewayUnavailableException("账单第 " + (i + 1) + " 行金额不是合法十进制元值", ex, true);
            }
            // SUCCESS=收款成功；REFUND=收款事实已发生（退款由退款单跟踪）——两者都是"渠道已收到钱"。
            boolean paid = "SUCCESS".equals(state) || "REFUND".equals(state);
            PublicId orderId = null;
            if (!outTradeNo.isBlank()) {
                try {
                    orderId = PublicId.parse(outTradeNo);
                } catch (RuntimeException ignored) {
                    // 非订单号形态的历史行：保留渠道交易号定位能力（账单行记录自身约束）。
                }
            }
            if (orderId == null && (channelTxn == null || channelTxn.isBlank())) {
                continue;
            }
            parsed.add(new ReconciliationPort.ChannelStatementLine(channel, crypto.merchantId(), statementDate,
                    orderId, channelTxn.isBlank() ? null : channelTxn, billed, paid, null));
        }
        return parsed;
    }

    private long channelPaidTotalOf(String outTradeNo) {
        HttpTransport.Response response;
        try {
            response = exchange("GET", "/v3/pay/out-trade-no/" + outTradeNo + "?mchid=" + crypto.merchantId(),
                    null);
        } catch (IOException ex) {
            throw new GatewayUnavailableException("晚付退款前查询原订单失败，退款尚未提交", ex, false);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GatewayUnavailableException("晚付退款前查询被中断，退款尚未提交", ex, false);
        }
        if (response.status() < 200 || response.status() >= 300 || !responseSignatureValid(response)) {
            throw new GatewayUnavailableException("晚付退款前查询原订单结果未知，退款尚未提交", null, false);
        }
        JsonNode payload = parse(new String(response.body(), UTF_8), "晚付退款前查询");
        if (!"SUCCESS".equalsIgnoreCase(payload.path("trade_state").asText(""))) {
            throw ErrorCode.PAYMENT_ORDER_NOT_PAYABLE.of("渠道订单 " + outTradeNo + " 状态 "
                    + payload.path("trade_state").asText("UNKNOWN") + "，晚付原路退款失去依据");
        }
        long total = payload.path("amount").path("total").asLong(-1L);
        if (total <= 0) {
            throw new GatewayUnavailableException("渠道原订单缺少实付金额，退款尚未提交", null, false);
        }
        return total;
    }

    private RefundReceipt mapRefundStatus(String status, String channelRefundId, long refundMinor,
                                          String currency) {
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "SUCCESS" -> new RefundReceipt(channelRefundId, ChannelRefundOutcome.SUCCEEDED,
                    Money.ofMinor(refundMinor, currency), status);
            case "PROCESSING" -> new RefundReceipt(channelRefundId, ChannelRefundOutcome.PROCESSING,
                    Money.ofMinor(refundMinor, currency), status);
            case "CLOSED" -> new RefundReceipt(channelRefundId, ChannelRefundOutcome.FAILED,
                    Money.ofMinor(refundMinor, currency), status);
            // ABNORMAL：退款异常需要人工介入，UNKNOWN 保证调用方"只查询不重发"。
            default -> RefundReceipt.unknown();
        };
    }

    /** 签名请求打到清单返回的绝对 URL（下载域名与 API 域名不同）。 */
    private HttpTransport.Response exchangeAbsolute(String method, String absoluteUrl, byte[] body)
            throws IOException, InterruptedException {
        long timestamp = time.now().getEpochSecond();
        String nonce = nonce();
        String pathWithQuery = URI.create(absoluteUrl).getRawPath()
                + (URI.create(absoluteUrl).getRawQuery() == null ? "" : "?" + URI.create(absoluteUrl).getRawQuery());
        String signature = crypto.signRequest(method, pathWithQuery, timestamp, nonce,
                body == null ? null : new String(body, UTF_8));
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(HEADER_AUTHORIZATION, SCHEMA + " mchid=\"" + crypto.merchantId() + "\",nonce_str=\"" + nonce
                + "\",signature=\"" + signature + "\",timestamp=\"" + timestamp + "\",serial_no=\""
                + crypto.certificateSerialNumber() + "\"");
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent", "feige-campus-v2");
        return send(new HttpTransport.Request(method, absoluteUrl, headers, body,
                connectTimeout, readTimeout));
    }

    /**
     * 统一出口：计时 + 熔断。熔断只在传输层失败时累计（连接失败/读超时/中断）；
     * OPEN 时请求根本没有发出，因此以 {@code channelMayHaveAccepted=false} 快速失败，
     * 允许调用方稍后重试而无需先查询渠道。
     */
    private HttpTransport.Response send(HttpTransport.Request request) throws IOException, InterruptedException {
        long startedNanos = System.nanoTime();
        try {
            HttpTransport.Response response = circuitBreaker.executeCallable(() -> transport.send(request));
            metrics.externalCall("wechat", "success", Duration.ofNanos(System.nanoTime() - startedNanos));
            return response;
        } catch (io.github.resilience4j.circuitbreaker.CallNotPermittedException ex) {
            metrics.externalCall("wechat", "circuit_open", Duration.ofNanos(System.nanoTime() - startedNanos));
            throw new GatewayUnavailableException("微信支付通道熔断中，请求未提交", null, false);
        } catch (IOException | InterruptedException ex) {
            metrics.externalCall("wechat", "error", Duration.ofNanos(System.nanoTime() - startedNanos));
            throw ex;
        } catch (Exception ex) {
            metrics.externalCall("wechat", "error", Duration.ofNanos(System.nanoTime() - startedNanos));
            if (ex instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new GatewayUnavailableException("渠道请求异常（结果未知，禁止直接重发）", ex, true);
        }
    }

    private static Integer requireColumn(Map<String, Integer> header, String name) {
        Integer index = header.get(name);
        if (index == null) {
            throw new GatewayUnavailableException("账单表头缺少必需列「" + name + "」，按渠道协议漂移拒绝", null, true);
        }
        return index;
    }

    /** CSV 单行切分：只处理账单里出现的两种形态——无引号单元格与整体被引号/反引号包裹的单元格。 */
    private static String[] splitCsvLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                cells.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        cells.add(current.toString());
        return cells.toArray(String[]::new);
    }

    private static String stripCell(String cell) {
        String trimmed = cell.trim();
        while (trimmed.length() >= 2
                && ((trimmed.startsWith("`") && trimmed.endsWith("`"))
                || (trimmed.startsWith("\"") && trimmed.endsWith("\"")))) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        // Excel 兼容导出常给数字/单号前加反引号防科学计数：只影响行首，逐字符剥。
        while (trimmed.startsWith("`")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed;
    }

    // ------------------------------------------------------------------ HTTP 骨架

    /**
     * 带进程内重试的提交：只有 5xx/429（渠道明确未受理）才重试，上限 {@code maxRetries}；
     * 传输异常（含读超时）绝不重试——请求可能已被渠道受理，必须走"先查询"的补偿路径。
     */
    private HttpTransport.Response postWithRetry(String path, Map<String, Object> body) {
        byte[] payload = toJson(body);
        for (int attempt = 0; ; attempt++) {
            HttpTransport.Response response;
            try {
                response = exchange("POST", path, payload);
            } catch (IOException ex) {
                throw new GatewayUnavailableException("渠道请求失败（结果未知，禁止直接重发）: " + path, ex, true);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new GatewayUnavailableException("渠道请求被中断（结果未知，禁止直接重发）: " + path, ex, true);
            }
            boolean retryableStatus = response.status() >= 500 || response.status() == 429;
            if (!retryableStatus || attempt >= maxRetries) {
                return response;
            }
        }
    }

    private HttpTransport.Response exchange(String method, String pathWithQuery, byte[] body)
            throws IOException, InterruptedException {
        long timestamp = time.now().getEpochSecond();
        String nonce = nonce();
        String signature = crypto.signRequest(method, pathWithQuery, timestamp, nonce,
                body == null ? null : new String(body, UTF_8));
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(HEADER_AUTHORIZATION, SCHEMA + " mchid=\"" + crypto.merchantId() + "\",nonce_str=\"" + nonce
                + "\",signature=\"" + signature + "\",timestamp=\"" + timestamp + "\",serial_no=\""
                + crypto.certificateSerialNumber() + "\"");
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent", "feige-campus-v2");
        return send(new HttpTransport.Request(method, baseUrl + pathWithQuery, headers, body,
                connectTimeout, readTimeout));
    }

    /**
     * 响应验签 + 2xx 校验（提交类调用共用）：签名缺失/序列不符/验签失败按"结果未知"抛出，
     * worker 只能查询收敛；4xx 是渠道明确拒绝（参数/状态/权限），转为稳定领域错误。
     */
    private String requireVerifiedBody(HttpTransport.Response response, String action) {
        if (response.status() < 200 || response.status() >= 300) {
            String code = errorCodeOf(response);
            if (response.status() >= 500 || response.status() == 429) {
                // 收到了明确的 5xx 响应：本次尝试未被受理（单号幂等保证此前尝试可被查询收敛）。
                throw new GatewayUnavailableException(action + "持续失败（HTTP " + response.status()
                        + (code == null ? "" : " " + code) + "）", null, false);
            }
            if ("ORDERPAID".equals(code)) {
                // 同一商户单号已被支付：不是失败事实，交由查询路径对齐本地状态。
                throw ErrorCode.CONFLICT.of("渠道返回 ORDERPAID：订单已支付，须以查询结果为准");
            }
            throw ErrorCode.PAYMENT_ORDER_NOT_PAYABLE.of(action + "被渠道拒绝（HTTP " + response.status()
                    + (code == null ? "" : " " + code) + "）");
        }
        if (!responseSignatureValid(response)) {
            throw new GatewayUnavailableException(action + "响应验签失败，内容不可采信", null, true);
        }
        return new String(response.body(), UTF_8);
    }

    /** 响应验签：序列号必须等于钉扎证书，签名覆盖 timestamp\nnonce\nbody\n（与回调同一套原语）。 */
    private boolean responseSignatureValid(HttpTransport.Response response) {
        String timestamp = response.headers().get(HEADER_TIMESTAMP);
        String nonce = response.headers().get(HEADER_NONCE);
        String signature = response.headers().get(HEADER_SIGNATURE);
        String serial = response.headers().get(HEADER_SERIAL);
        if (timestamp == null || nonce == null || signature == null || serial == null) {
            return false;
        }
        if (!crypto.certificateSerialNumber().equals(serial)) {
            return false;
        }
        return crypto.verifyCallback(timestamp, nonce,
                response.body() == null ? "" : new String(response.body(), UTF_8), signature);
    }

    private JsonNode parse(String bodyText, String action) {
        try {
            return mapper.readTree(bodyText);
        } catch (Exception ex) {
            throw new GatewayUnavailableException(action + "响应不是合法 JSON，内容不可采信", ex, true);
        }
    }

    private String errorCodeOf(HttpTransport.Response response) {
        try {
            JsonNode payload = mapper.readTree(response.body() == null
                    ? new byte[0] : response.body());
            return payload.path("code").asText(null);
        } catch (Exception ex) {
            return null;
        }
    }

    private byte[] toJson(Map<String, Object> body) {
        try {
            return mapper.writeValueAsBytes(body);
        } catch (Exception ex) {
            throw new IllegalStateException("渠道请求体序列化失败", ex);
        }
    }

    private Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return RFC3339.parse(value, Instant::from);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String rfc3339(Instant instant) {
        return instant == null ? null : RFC3339.format(instant.atOffset(ZoneOffset.UTC));
    }

    private String nonce() {
        return Long.toHexString(random.nextLong()) + Long.toHexString(random.nextLong());
    }

    private static String requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " 不能为空");
        }
        return value.trim();
    }
}
