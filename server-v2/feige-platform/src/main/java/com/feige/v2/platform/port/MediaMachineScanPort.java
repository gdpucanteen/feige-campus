package com.feige.v2.platform.port;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 媒体图片机审端口（微信小程序 imgSecCheck 同步通道，CP-04）：媒体受理点在送审裁决前调用。
 *
 * <p>纪律与内容文本侧 {@code ContentSecurityScanPort} 完全同一条：
 * <ul>
 *   <li>{@link #available()} = false 表示微信内容安全能力未配置（appid/secret 缺失），
 *       应用服务跳过扫描、媒体照常进入人工审核队列——这是<b>显式降级</b>，
 *       不伪装"已机审通过"；</li>
 *   <li>调用失败（网络/微信 errcode 非 0 且非违规判定）实现方返回 ERROR，由应用服务
 *       降级进人工队列；运行时异常由应用服务兜底，绝不让"扫描挂了"阻断受理主链路，
 *       更不能静默放行。</li>
 * </ul>
 *
 * <p>能力边界（由应用服务依此降级，端口实现方不必自查）：imgSecCheck 只认图片
 * （PNG/JPEG/JPG/GIF/BMP）且单图 ≤1M、同步返回；超限图片与视频/PDF 不发同步请求。
 * 视频异步机审（mediaCheckAsync）需要回调契约端点，本期禁入——该边界登记为未验证项。
 */
public interface MediaMachineScanPort {

    /** 微信内容安全能力是否已配置（装配探针）。 */
    boolean available();

    /**
     * 同步扫描一张将进入媒体审核队列的图片。
     *
     * @param mediaId 媒体标识（只用于结论追溯，不参与微信调用）
     * @param image   图片原始字节（调用方保证 ≤1M）
     */
    ScanResult scanImage(PublicId mediaId, byte[] image);

    enum Verdict {
        /** 微信判定通过：可自动过审。 */
        PASS,
        /** 微信判定违规（errcode 87014）：疑似违规，转人工队列。 */
        RISKY,
        /** 本侧扫描未执行/失败：显式降级进人工队列。 */
        ERROR
    }

    /**
     * @param detail 微信侧标签/降级原因（如 "wx-errcode-40006" 或 "scan-failed"），
     *               只含分类事实，不含图片字节
     */
    record ScanResult(Verdict verdict, String detail) {

        public ScanResult {
            Objects.requireNonNull(verdict, "verdict");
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
