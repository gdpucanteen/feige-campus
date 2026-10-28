package com.feige.v2.identity.port;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 微信开放能力网关（身份域端口）：小程序 code 换会话与手机号授权码换手机号。
 *
 * <p><b>fail-closed</b>：微信渠道未配置（appid/secret 缺失）时两个方法都抛
 * {@link ErrorCode#CAPABILITY_NOT_CONFIGURED}——绝不允许"没有微信就当登陆成功"。
 * 配置齐备后实现方直连 api.weixin.qq.com（jscode2session / getuserphonenumber）。
 */
public interface WechatGateway {

    /** wx.login(code) → openid。code 无效/过期 401 AUTH_INVALID_CREDENTIALS。 */
    WechatOpenId codeToSession(String jsCode);

    /** 手机号授权码（button open-type=getPhoneNumber）→ 用户手机号（微信侧已实名录）。 */
    String phoneNumber(String phoneCode);

    /**
     * 不限量小程序码（{@code wxa/getwxacodeunlimit}）：按页面路径 + scene 生成 PNG 字节。
     *
     * <p><b>fail-closed</b>：appid/secret 未配置时抛 {@link ErrorCode#CAPABILITY_NOT_CONFIGURED}
     * （与 codeToSession 同一纪律）——绝不允许"没有微信凭据就返回一张假图/占位图"。
     * 微信侧业务失败（errcode != 0）同样按 CAPABILITY_NOT_CONFIGURED 抛出并点名 errcode。
     */
    byte[] miniProgramQrCode(String page, String scene);

    /** jscode2session 的最小事实：只有 openid 进入本域（session_key 不落库、不外发）。 */
    record WechatOpenId(String openid) {

        public WechatOpenId {
            java.util.Objects.requireNonNull(openid, "openid");
            if (openid.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("openid 为空");
            }
        }
    }
}
