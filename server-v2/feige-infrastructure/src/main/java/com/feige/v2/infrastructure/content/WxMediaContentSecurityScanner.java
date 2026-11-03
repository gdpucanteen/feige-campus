package com.feige.v2.infrastructure.content;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.MediaMachineScanPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 微信小程序图片机审（imgSecCheck 同步接口）适配器 —— 台账 CP-04。
 *
 * <p>纪律与 {@link WxContentSecurityScanner} 同一条：appid/secret 未配置时
 * {@link #available()} = false，装配层据此决定是否把本端口注入媒体域——
 * 未接入机审 = 媒体全部进人工审核队列，不是静默失败。
 *
 * <p>结论映射：errcode 0 → {@link Verdict#PASS}（应用服务据此自动过审）；
 * errcode 87014（内容违规）→ {@link Verdict#RISKY}（留人工队列，机器不替人做最终决定）；
 * 其余 errcode / 网络失败 → {@link Verdict#ERROR}（显式降级人工）。
 * imgSecCheck 不需要 openid（与 msg_sec_check v2 不同），凭据与文本链是同一对
 * app-id/app-secret，access_token 同机制按调用即取（缓存与限频治理留到有量再上）。
 *
 * <p>能力边界（调用方 MediaApplicationService 依此降级，本类不做二次拦截）：
 * 单图 ≤1M、格式 PNG/JPEG/JPG/GIF/BMP；超限图片与视频/PDF 不发同步请求。
 * mediaCheckAsync（视频异步机审）需要回调契约端点，本期禁入——绝不把"没扫"说成"干净"。
 */
public final class WxMediaContentSecurityScanner implements MediaMachineScanPort {

    /** 微信违规判定码（imgSecCheck）：命中即 RISKY，其余非 0 errcode 都按通道故障处理。 */
    static final int WX_ERRCODE_RISKY = 87014;

    private final HttpTransport transport;
    private final String appId;
    private final String appSecret;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public WxMediaContentSecurityScanner(HttpTransport transport, String appId, String appSecret) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.appId = appId == null || appId.isBlank() ? null : appId.trim();
        this.appSecret = appSecret == null || appSecret.isBlank() ? null : appSecret.trim();
    }

    @Override
    public boolean available() {
        return appId != null && appSecret != null;
    }

    @Override
    public ScanResult scanImage(PublicId mediaId, byte[] image) {
        Objects.requireNonNull(mediaId, "mediaId");
        Objects.requireNonNull(image, "image");
        if (!available()) {
            return ScanResult.error("wechat-not-configured");
        }
        if (image.length == 0) {
            return ScanResult.error("empty-image");
        }
        try {
            JsonNode node = postImgSecCheck(image);
            int errcode = node.path("errcode").asInt(-1);
            return switch (errcode) {
                case 0 -> ScanResult.pass("img-ok");
                case WX_ERRCODE_RISKY -> ScanResult.risky("wx-img-" + WX_ERRCODE_RISKY);
                default -> ScanResult.error("wx-errcode-" + errcode);
            };
        } catch (IOException failure) {
            return ScanResult.error("scan-failed");
        }
    }

    /** imgSecCheck：图片原始字节直接作为请求体 POST（微信文档口径），无需 openid。 */
    private JsonNode postImgSecCheck(byte[] image) throws IOException {
        String token = accessToken();
        HttpTransport.Response response = transport.send(new HttpTransport.Request(
                "POST",
                "https://api.weixin.qq.com/wxa/img_sec_check?access_token=" + urlEncode(token),
                Map.of("Content-Type", "application/octet-stream"), image,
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
