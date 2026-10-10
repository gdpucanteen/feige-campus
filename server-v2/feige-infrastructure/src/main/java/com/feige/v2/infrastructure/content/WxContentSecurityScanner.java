package com.feige.v2.infrastructure.content;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.content.port.ContentSecurityScanPort;
import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.id.PublicId;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 微信小程序内容安全机审（msg_sec_check v2）适配器。
 *
 * <p>纪律与 {@code WxOfficialWechatGateway} 同一条：appid/secret 未配置时
 * {@link #available()} = false，装配层据此决定是否把本端口注入内容域——
 * 注入与否是<b>显式的降级决策</b>（未接入机审 = 全部进人工队列），不是静默失败。
 *
 * <p>结论映射（result.suggest）：pass → {@link Verdict#PASS}（应用服务据此自动发布）；
 * risky / suggest → {@link Verdict#RISKY}（转人工，机器不替人做最终决定）；
 * 微信侧报错/网络失败不抛穿发布主链路——由调用方兜底记 ERROR。
 *
 * <p>msg_sec_check v2 必须携带作者 openid（微信按openid维度画像），作者未绑定微信时
 * 无法扫描，同样按 ERROR 降级进人工队列，绝不因缺 openid 放行。
 * access_token 按调用即取（v1 发布频次低，缓存与 44002 限频治理留到有量再上）。
 */
public final class WxContentSecurityScanner implements ContentSecurityScanPort {

    private final HttpTransport transport;
    private final WechatBindingRepository wechatBindings;
    private final String appId;
    private final String appSecret;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public WxContentSecurityScanner(HttpTransport transport, WechatBindingRepository wechatBindings,
                                    String appId, String appSecret) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.wechatBindings = Objects.requireNonNull(wechatBindings, "wechatBindings");
        this.appId = appId == null || appId.isBlank() ? null : appId.trim();
        this.appSecret = appSecret == null || appSecret.isBlank() ? null : appSecret.trim();
    }

    @Override
    public boolean available() {
        return appId != null && appSecret != null;
    }

    @Override
    public ScanResult scanText(long tenantId, PublicId authorId, String text) {
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(text, "text");
        if (!available()) {
            return ScanResult.error("wechat-not-configured");
        }
        String openid = wechatBindings.findByAccount(tenantId, authorId)
                .map(com.feige.v2.identity.port.WechatBindingRepository.WechatBindingView::openid)
                .orElse(null);
        if (openid == null || openid.isBlank()) {
            // 无 openid 无法调用 v2 接口：显式降级人工，不伪装机审通过。
            return ScanResult.error("wechat-unbound");
        }
        try {
            JsonNode node = postMsgSecCheck(openid, text);
            int errcode = node.path("errcode").asInt(0);
            if (errcode != 0) {
                return ScanResult.error("wx-errcode-" + errcode);
            }
            String suggest = node.path("result").path("suggest").asText("").trim();
            String label = String.valueOf(node.path("result").path("label").asInt(0));
            return switch (suggest) {
                case "pass" -> ScanResult.pass("label=" + label);
                case "risky", "suggest" -> ScanResult.risky("suggest=" + suggest + ",label=" + label);
                default -> ScanResult.error("wx-suggest-" + (suggest.isEmpty() ? "missing" : suggest));
            };
        } catch (IOException failure) {
            return ScanResult.error("scan-failed");
        }
    }

    private JsonNode postMsgSecCheck(String openid, String text) throws IOException {
        String token = accessToken();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", 2);
        payload.put("scene", 2); // 评论/发帖场景
        payload.put("openid", openid);
        payload.put("content", text);
        byte[] body = mapper.writeValueAsBytes(payload);
        HttpTransport.Response response = transport.send(new HttpTransport.Request(
                "POST",
                "https://api.weixin.qq.com/wxa/msg_sec_check?access_token=" + urlEncode(token),
                Map.of("Content-Type", "application/json"), body,
                Duration.ofSeconds(5), Duration.ofSeconds(10)));
        JsonNode node = mapper.readTree(response.body());
        if (node.isMissingNode() || node.isNull()) {
            throw new IOException("empty body");
        }
        return node;
    }

    private String accessToken() throws IOException {
        String url = "https://api.weixin.qq.com/cgi-bin/token?grant_type=client_credential&appid="
                + urlEncode(appId) + "&secret=" + urlEncode(appSecret);
        HttpTransport.Response response = transport.send(new HttpTransport.Request(
                "GET", url, Map.of(), null, Duration.ofSeconds(5), Duration.ofSeconds(10)));
        JsonNode node = mapper.readTree(response.body());
        if (node.has("errcode") && node.path("errcode").asInt() != 0) {
            throw new IOException("token errcode " + node.path("errcode").asInt());
        }
        String token = node.path("access_token").asText("");
        if (token.isBlank()) {
            throw new IOException("empty access_token");
        }
        return token;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
