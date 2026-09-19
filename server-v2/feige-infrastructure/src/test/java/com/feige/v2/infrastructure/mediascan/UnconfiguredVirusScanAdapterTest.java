package com.feige.v2.infrastructure.mediascan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.VirusScanGateway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link UnconfiguredVirusScanAdapter} 的 fail-closed 断言（计划 11.2 硬要求）：
 * 未接入扫描引擎时必须抛 ScannerUnavailableException——与真实引擎宕机同一失败语义，
 * 媒体侧据此把对象锁进隔离态；绝不返回 CLEAN/PENDING 冒充"可放行"。
 */
class UnconfiguredVirusScanAdapterTest {

    private final VirusScanGateway gateway = new UnconfiguredVirusScanAdapter();

    @Test
    @DisplayName("scan 抛 ScannerUnavailableException（不是返回 PENDING 冒充异步处理中）")
    void scanFailsClosed() {
        PublicId mediaId = PublicId.random();
        assertThatThrownBy(() -> gateway.scan(mediaId, new byte[] {1, 2, 3}))
                .isInstanceOf(VirusScanGateway.ScannerUnavailableException.class)
                .hasMessageContaining("fail-closed")
                .hasMessageContaining(mediaId.value());
    }

    @Test
    @DisplayName("失败原因链上保留 CAPABILITY_NOT_CONFIGURED(10_008)，运维可一眼定位能力缺口")
    void causeCarriesStableCapabilityCode() {
        assertThatThrownBy(() -> gateway.scan(PublicId.random(), new byte[] {1}))
                .cause()
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThat(ErrorCode.CAPABILITY_NOT_CONFIGURED.number()).isEqualTo(10_008);
    }

    @Test
    @DisplayName("ScannerUnavailableException 是 RuntimeException：调用方既有 catch 分支无需感知本适配器")
    void exceptionTypeIsUnchecked() {
        assertThat(RuntimeException.class).isAssignableFrom(VirusScanGateway.ScannerUnavailableException.class);
    }
}
