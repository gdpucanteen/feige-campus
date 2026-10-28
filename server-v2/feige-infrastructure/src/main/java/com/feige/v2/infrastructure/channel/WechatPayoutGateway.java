package com.feige.v2.infrastructure.channel;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.port.PayoutGateway;
import tools.jackson.databind.JsonNode;

/**
 * 微信商家转账到零钱出款适配器（API v3，POST /v3/transfer/batches）。
 *
 * <p>复用收单侧 {@link WechatPayGateway} 的同一套商户材料与安全机制：商户私钥签
 * Authorization、平台证书验响应签名、5xx/429 预算内重试、公网 https 出站闸。
 * 与收单的关键差异：
 * <ul>
 *   <li>appId 是收款人 openid 所属的公众号/小程序 appId；</li>
 *   <li>商户单号 out_batch_no 由幂等键派生——同一结算单重试同号，渠道侧防重复打款；</li>
 *   <li>受理即异步（ACCEPTED_ASYNC）：最终到账以 transfer 回调为准（回调验签路由接入侧补齐）。</li>
 * </ul>
 *
 * <p>fail-closed：渠道拒绝/超时/验签不过一律抛 {@code PAYMENT_GATEWAY_UNAVAILABLE}，
 * 调用方保持结算单 PENDING 以同一幂等键重试，绝不假装已出款。
 */
public final class WechatPayoutGateway implements PayoutGateway {

    private static final String TRANSFER_PATH = "/v3/transfer/batches";

    private final WechatPayGateway gateway;
    private final String appId;

    public WechatPayoutGateway(WechatPayGateway gateway, String appId) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.appId = requireText(appId, "appId");
    }

    @Override
    public boolean configured() {
        return true;
    }

    @Override
    public PayoutAck payout(PayoutRequest request) {
        Objects.requireNonNull(request, "request");
        Money amount = request.amount();
        if (amount == null || !amount.isPositive()) {
            throw ErrorCode.VALIDATION_FAILED.of("出款金额必须为正");
        }
        // 商户单号：幂等键派生（同一结算单重试同号），只留字母数字（渠道字符集约束），上限 36
        String digits = request.idempotencyKey().replaceAll("[^a-zA-Z0-9]", "");
        String outBatchNo = ("p" + digits).substring(0, Math.min(36, 1 + digits.length()));

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("out_detail_no", outBatchNo + "d1");
        detail.put("transfer_amount", amount.minor());
        detail.put("transfer_remark", "提现到零钱");
        detail.put("openid", requireText(request.payeeIdentifier(), "payeeIdentifier"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("appid", appId);
        body.put("out_batch_no", outBatchNo);
        body.put("batch_name", "提现出款");
        body.put("batch_remark", truncate("withdrawal " + request.withdrawalId().value(), 40));
        body.put("total_amount", amount.minor());
        body.put("total_num", 1);
        body.put("transfer_detail_list", java.util.List.of(detail));

        JsonNode resp = gateway.postSignedJson(TRANSFER_PATH, body, "提现出款");
        String batchId = resp.path("batch_id").asText("");
        if (batchId.isBlank()) {
            // 渠道 2xx 但缺 batch_id：协议漂移，拒绝采信（结算单保持 PENDING 可重试）
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of(
                    "提现出款响应缺少 batch_id，按渠道协议漂移拒绝");
        }
        return PayoutAck.acceptedAsync(batchId);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("提现出款字段 " + field + " 不得为空");
        }
        return value.trim();
    }
}
