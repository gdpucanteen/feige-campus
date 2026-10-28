package com.feige.v2.infrastructure.identity;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.identity.port.WechatGateway;
import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.error.ErrorCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 微信官方开放能力网关（小程序 code2session + 手机号授权）。
 *
 * <p><b>fail-closed</b>：appid/secret 未配置（null/空白）时构造成功但每次调用抛
 * {@link ErrorCode#CAPABILITY_NOT_CONFIGURED}——与支付渠道 merchantIdOf 同一条纪律：
 * 绝不允许"没有微信凭据就当登陆成功"。配置齐备后直连 api.weixin.qq.com：
 * <ul>
 *   <li>jscode2session：code 换 openid（session_key 只用于服务端解密，不落库不外发）；</li>
 *   <li>getuserphonenumber：手机号授权码换用户手机号（微信侧已完成实名校验）。</li>
 * </ul>
 * errcode 非 0：40001/42001（凭据失效）→ 刷新 access_token 重试一次由实现内部收敛；
 * code 无效（40163/40029 等）→ 401 AUTH_INVALID_CREDENTIALS。
 */
public final class WxOfficialWechatGateway implements WechatGateway {

    private final HttpTransport transport;
    private final String appId;
    private final String appSecret;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public WxOfficialWechatGateway(HttpTransport transport, String appId, String appSecret) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.appId = appId == null || appId.isBlank() ? null : appId.trim();
        this.appSecret = appSecret == null || appSecret.isBlank() ? null : appSecret.trim();
    }

    /** 渠道是否已配置（装配与探针用；未配置时调用一律 503 fail-closed）。 */
    public boolean configured() {
        return appId != null && appSecret != null;
    }

    @Override
    public WechatOpenId codeToSession(String jsCode) {
        Objects.requireNonNull(jsCode, "jsCode");
        requireConfigured();
        String url = "https://api.weixin.qq.com/sns/jscode2session?appid=" + urlEncode(appId)
                + "&secret=" + urlEncode(appSecret)
                + "&js_code=" + urlEncode(jsCode)
                + "&grant_type=authorization_code";
        JsonNode node = getJson(url);
        int errcode = node.path("errcode").asInt(0);
        if (errcode != 0) {
            if (errcode == 40029 || errcode == 40163 || errcode == 40013) {
                throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("微信 code 无效或已使用（" + errcode + "）");
            }
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信 jscode2session 失败（" + errcode + "）");
        }
        String openid = node.path("openid").asText("");
        if (openid.isBlank()) {
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("微信未返回 openid");
        }
        return new WechatOpenId(openid);
    }

    @Override
    public String phoneNumber(String phoneCode) {
        Objects.requireNonNull(phoneCode, "phoneCode");
        requireConfigured();
        String token = getAccessToken();
        JsonNode node = postJson(
                "https://api.weixin.qq.com/wxa/business/getuserphonenumber?access_token=" + urlEncode(token),
                Map.of("code", phoneCode));
        int errcode = node.path("errcode").asInt(0);
        if (errcode != 0) {
            throw ErrorCode.VALIDATION_FAILED.of("微信手机号授权失败（" + errcode + "）");
        }
        String phone = node.path("phone_info").path("purePhoneNumber").asText(
                node.path("phone_info").path("phoneNumber").asText(""));
        if (phone.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("微信手机号授权未返回手机号");
        }
        return phone;
    }

    @Override
    public byte[] miniProgramQrCode(String page, String scene) {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(scene, "scene");
        requireConfigured();
        String token = getAccessToken();
        try {
            byte[] body = mapper.writeValueAsBytes(Map.of("scene", scene, "page", page));
            HttpTransport.Response response = transport.send(new HttpTransport.Request(
                    "POST", "https://api.weixin.qq.com/wxa/getwxacodeunlimit?access_token=" + urlEncode(token),
                    Map.of("Content-Type", "application/json"), body,
                    Duration.ofSeconds(5), Duration.ofSeconds(15)));
            byte[] payload = response.body();
            if (payload == null || payload.length == 0) {
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信小程序码返回空报文");
            }
            // 成功返回 PNG 二进制；失败返回 JSON（errcode/errmsg）——按首字节判型，
            // 绝不对二进制报文做 JSON 解析，也绝不把错误报文当图片下发。
            if (payload[0] == '{' || payload[0] == '[') {
                JsonNode node = mapper.readTree(payload);
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信小程序码生成失败（"
                        + node.path("errcode").asInt(-1) + " " + node.path("errmsg").asText("") + "）");
            }
            return payload;
        } catch (IOException failure) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信小程序码连接失败：" + failure.getMessage());
        }
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 接口调用凭据（access_token）：供同进程的微信订阅消息渠道复用（{@code WechatSubscribeMessageChannelAdapter}）。
     *
     * <p>当前不缓存——v1 频次极低（仅新客注册/授权/订阅消息下发时），缓存留二期；
     * 若未来订阅消息量上来，应在此处加 token 桶缓存（微信 access_token 有效期 7200s，
     * 提前 5 分钟刷新）而不是让每个调用方各自缓存。
     */
    public String getAccessToken() {
        String url = "https://api.weixin.qq.com/cgi-bin/token?grant_type=client_credential&appid="
                + urlEncode(appId) + "&secret=" + urlEncode(appSecret);
        JsonNode node = getJson(url);
        if (node.has("errcode")) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信 access_token 获取失败（" + node.path("errcode").asInt() + "）");
        }
        String token = node.path("access_token").asText("");
        if (token.isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信 access_token 为空");
        }
        return token;
    }

    private JsonNode getJson(String url) {
        try {
            HttpTransport.Response response = transport.send(new HttpTransport.Request(
                    "GET", url, Map.of(), null, Duration.ofSeconds(5), Duration.ofSeconds(10)));
            return parse(response);
        } catch (IOException failure) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信网关连接失败：" + failure.getMessage());
        }
    }

    private JsonNode postJson(String url, Map<String, Object> payload) {
        try {
            byte[] body = mapper.writeValueAsBytes(payload);
            HttpTransport.Response response = transport.send(new HttpTransport.Request(
                    "POST", url, Map.of("Content-Type", "application/json"), body,
                    Duration.ofSeconds(5), Duration.ofSeconds(10)));
            return parse(response);
        } catch (IOException failure) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信网关连接失败：" + failure.getMessage());
        }
    }

    private JsonNode parse(HttpTransport.Response response) {
        JsonNode node = mapper.readTree(response.body());
        if (node.isMissingNode() || node.isNull()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信网关返回空报文");
        }
        return node;
    }

    private void requireConfigured() {
        if (!configured()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信登陆渠道未配置（appid/secret 缺失）");
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
