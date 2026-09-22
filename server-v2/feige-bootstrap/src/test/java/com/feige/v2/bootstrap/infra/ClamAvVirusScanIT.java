package com.feige.v2.bootstrap.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import com.feige.v2.infrastructure.mediascan.ClamAvVirusScanAdapter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.VirusScanGateway;

/**
 * {@link ClamAvVirusScanAdapter} 在<b>真 ClamAV clamd</b>（与部署形态同款容器）上的端到端：
 * EICAR 测试样本必须判 INFECTED（隔离），普通文本判 CLEAN。
 *
 * <p>clamd 启动时要先加载特征库（镜像首次 freshclam），端口先于引擎就绪开放——
 * 因此就绪判定不是"端口通"，而是"INSTREAM 真的返回了协议应答"。超时上限 5 分钟，
 * 超出即失败（引擎装不上比测试慢更严重）。
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真 ClamAV：EICAR 样本拒绝（fail-closed 验收）")
@TestMethodOrder(OrderAnnotation.class)
class ClamAvVirusScanIT {

    private static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";

    private final GenericContainer<?> clamd = new GenericContainer<>(
            DockerImageName.parse("clamav/clamav:1.4"))
            .withExposedPorts(3310)
            .withStartupTimeout(Duration.ofMinutes(6));

    private ClamAvVirusScanAdapter adapter;

    @BeforeAll
    void start() {
        clamd.start();
        adapter = new ClamAvVirusScanAdapter(clamd.getHost(), clamd.getMappedPort(3310),
                Duration.ofSeconds(2), Duration.ofSeconds(20));
    }

    @AfterAll
    void stop() {
        clamd.stop();
    }

    /** 引擎就绪判定不走端口探测（clamd 先开端口后加载特征库）：直接以 INSTREAM 协议应答为准。 */
    private VirusScanGateway.Verdict scanWhenReady(byte[] payload) throws InterruptedException {
        long deadline = System.currentTimeMillis() + Duration.ofMinutes(5).toMillis();
        RuntimeException last = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                return adapter.scan(PublicId.random(), payload);
            } catch (VirusScanGateway.ScannerUnavailableException notReady) {
                last = notReady;
                Thread.sleep(5_000);
            }
        }
        throw new IllegalStateException("clamd 5 分钟内未就绪", last);
    }

    @Test
    @Order(1)
    @DisplayName("EICAR 测试样本 → INFECTED（病毒文件绝不进入分发链路）")
    void eicarSampleIsInfected() throws InterruptedException {
        VirusScanGateway.Verdict verdict = scanWhenReady(EICAR.getBytes(StandardCharsets.UTF_8));
        assertThat(verdict).isEqualTo(VirusScanGateway.Verdict.INFECTED);
    }

    @Test
    @Order(2)
    @DisplayName("普通文本 → CLEAN（引擎就绪后不误伤正常上传）")
    void plainTextIsClean() throws InterruptedException {
        VirusScanGateway.Verdict verdict = scanWhenReady("高数作业提交流程说明".getBytes(StandardCharsets.UTF_8));
        assertThat(verdict).isEqualTo(VirusScanGateway.Verdict.CLEAN);
    }
}
