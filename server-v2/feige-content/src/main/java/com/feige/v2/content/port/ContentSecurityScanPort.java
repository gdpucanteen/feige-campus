package com.feige.v2.content.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容文本机审端口（微信小程序 msg_sec_check）：发布/转发提交正文前调用。
 *
 * <p>实现方约定：
 * <ul>
 *   <li>{@link #available()} = false 表示微信内容安全能力未配置（appid/secret 缺失），
 *       应用服务跳过扫描、内容照常进入人工队列——这是<b>显式降级</b>，
 *       不伪装"已机审通过"；</li>
 *   <li>调用失败（网络/微信 errcode）实现方抛出异常由应用服务兜底记 ERROR，
 *       绝不让"扫描挂了"阻断发布主链路，更不能静默放行。</li>
 * </ul>
 */
public interface ContentSecurityScanPort {

    /** 微信内容安全能力是否已配置（装配探针）。 */
    boolean available();

    /**
     * 扫描一段将随内容公开的文本。
     *
     * @param tenantId 作者当前学校（定位 openid 绑定与租户隔离）
     * @param authorId 作者账号（msg_sec_check v2 必须携带该用户的 openid）
     * @param text     待检文本（标题 + 正文拼接）
     */
    ScanResult scanText(long tenantId, PublicId authorId, String text);

    enum Verdict {
        /** 微信判定 pass：可自动发布。 */
        PASS,
        /** 微信判定 suggest/risky：疑似违规，转人工队列。 */
        RISKY,
        /** 本侧扫描未执行/失败：显式降级进人工队列。 */
        ERROR
    }

    /**
     * @param detail 微信侧标签/降级原因（如 "label=200" 或 "wechat-unbound"），
     *               只含分类事实，不含被检正文
     */
    record ScanResult(Verdict verdict, String detail) {

        public ScanResult {
            java.util.Objects.requireNonNull(verdict, "verdict");
            detail = detail == null || detail.isBlank() ? null : detail.trim();
        }

        public static ScanResult pass(String detail) {
            return new ScanResult(Verdict.PASS, detail);
        }

        public static ScanResult risky(String detail) {
            return new ScanResult(Verdict.RISKY, detail);
        }

        public static ScanResult error(String detail) {
            return new ScanResult(Verdict.ERROR, detail);
        }
    }
}
