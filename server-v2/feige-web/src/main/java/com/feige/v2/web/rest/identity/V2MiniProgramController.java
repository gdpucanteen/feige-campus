package com.feige.v2.web.rest.identity;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.port.WechatGateway;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 微信小程序侧的交付面（契约 {@code GET /api/v2/mini-program/wxacode}）。
 *
 * <p><b>fail-closed</b>：小程序码生成走 {@link WechatGateway#miniProgramQrCode}——
 * appid/secret 未配置时网关抛 {@code CAPABILITY_NOT_CONFIGURED}（503），本类不加任何
 * "降级占位图"分支：没有微信凭据就如实告诉客户端不可用，绝不把假 PNG 当成小程序码下发。
 * 任何登录用户可请求（海报/分享码场景），租户身份只用于鉴权与审计，不进入微信请求体。
 */
@RestController
@RequestMapping("/api/v2/mini-program")
public class V2MiniProgramController {

    private final WechatGateway wechat;

    public V2MiniProgramController(WechatGateway wechat) {
        this.wechat = java.util.Objects.requireNonNull(wechat, "wechat");
    }

    /**
     * 不限量小程序码（{@code getwxacodeunlimit}）：按页面路径 + scene 返回 PNG。
     *
     * <p>scene 上限 32 字符（微信硬约束，超出直接 400 而不是让微信侧拒绝）；
     * path 必须是已发布小程序内的有效页面（微信侧 check_path 校验由网关透传）。
     */
    @GetMapping(value = "/wxacode", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> wxacode(@RequestParam(defaultValue = "pages/index/index") String path,
                                          @RequestParam(defaultValue = "") String scene,
                                          HttpServletRequest request) {
        V2Requests.tenant(request); // 登录态闸：上下文本身不参与后续逻辑
        if (path == null || path.isBlank() || path.length() > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("path 为已发布小程序页面路径，长度须在 1~100 之间");
        }
        if (scene == null || scene.length() > 32) {
            throw ErrorCode.VALIDATION_FAILED.of("scene 长度须在 0~32 字符之间（微信硬约束）");
        }
        byte[] png = wechat.miniProgramQrCode(path.trim(), scene);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .body(png);
    }
}
