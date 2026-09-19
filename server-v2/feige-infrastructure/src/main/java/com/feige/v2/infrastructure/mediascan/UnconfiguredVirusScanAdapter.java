package com.feige.v2.infrastructure.mediascan;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.VirusScanGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link VirusScanGateway} 的**拒绝式**实现：当前环境没有接入扫描引擎时，
 * 每次扫描都抛 {@link ScannerUnavailableException}。
 *
 * <p><b>fail-closed 是计划 11.2 的硬要求</b>：扫描器不可用绝不能等价于"干净"。
 * 本实现的失败语义与真实引擎宕机完全一致——调用方（媒体上下文）收到异常后把对象置为
 * 隔离态（{@code quarantine=true}）并投递复检任务（{@code media.virusScanRetry}），
 * 对象在复检结论出来之前拿不到任何签名 URL。如果这里返回 {@code CLEAN}，
 * "未扫描即公读"就成了默认行为，病毒文件会直接进入分发链路。
 *
 * <p>接入方式：实现 ClamAV INSTREAM 协议适配器（或云厂商内容安全 API），
 * {@code scan} 同步返回 CLEAN/INFECTED，引擎异步处理时返回 {@code PENDING}；
 * 连接失败/超时抛 {@link ScannerUnavailableException}（带原因），在装配处用
 * {@code @Primary} 替换本类并删除注册。
 */
public final class UnconfiguredVirusScanAdapter implements VirusScanGateway {

    private static final Logger log = LoggerFactory.getLogger(UnconfiguredVirusScanAdapter.class);
    private static final String WHY = "病毒扫描需要扫描引擎（ClamAV/云内容安全）；当前环境未配置，"
            + "按 fail-closed 返回扫描不可用，媒体保持隔离直到引擎接入并完成复检";

    static {
        log.warn("VirusScanGateway 使用拒绝式实现：所有扫描返回 ScannerUnavailableException，"
                + "媒体对象将保持隔离态。接入扫描引擎后请用真实适配器替换。");
    }

    @Override
    public Verdict scan(PublicId mediaId, byte[] payload) {
        throw new ScannerUnavailableException("病毒扫描不可用（mediaId=" + mediaId + "）：" + WHY,
                ErrorCode.CAPABILITY_NOT_CONFIGURED.of(WHY));
    }
}
