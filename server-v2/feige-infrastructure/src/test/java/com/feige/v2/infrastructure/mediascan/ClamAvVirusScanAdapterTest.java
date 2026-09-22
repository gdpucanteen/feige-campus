package com.feige.v2.infrastructure.mediascan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.VirusScanGateway;

/**
 * clamd INSTREAM 协议单测：本地假 clamd 按协议应答，验证 verdict 映射与
 * fail-closed 边界（连接失败 ≠ CLEAN）。真引擎的端到端由 ClamAV 容器 IT 兜底。
 */
class ClamAvVirusScanAdapterTest {

    private ServerSocket fakeClamd;
    private volatile String scriptedResponse = "stream: OK\0";
    private Thread acceptThread;

    @BeforeEach
    void startFakeClamd() throws IOException {
        fakeClamd = new ServerSocket(0);
        acceptThread = new Thread(() -> {
            while (!fakeClamd.isClosed()) {
                try (Socket socket = fakeClamd.accept()) {
                    drainInstream(socket.getInputStream());
                    OutputStream out = socket.getOutputStream();
                    out.write(scriptedResponse.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (IOException closed) {
                    return;
                }
            }
        }, "fake-clamd");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    @AfterEach
    void stopFakeClamd() throws IOException {
        fakeClamd.close();
    }

    /** 按 INSTREAM 协议读完数据流：长度前缀块 + 零长块终结，不读就写会把对端写挂。 */
    private static void drainInstream(InputStream in) throws IOException {
        byte[] header = new byte[4];
        // 跳过命令行 "zINSTREAM\0"
        int command;
        while ((command = in.read()) != 0) {
            if (command < 0) {
                return;
            }
        }
        while (true) {
            int read = in.readNBytes(header, 0, 4);
            if (read < 4) {
                return;
            }
            int length = ((header[0] & 0xFF) << 24) | ((header[1] & 0xFF) << 16)
                    | ((header[2] & 0xFF) << 8) | (header[3] & 0xFF);
            if (length == 0) {
                return;
            }
            // skipNBytes 不足时抛 EOFException，等价于"流被截断"
            in.skipNBytes(length);
        }
    }

    private ClamAvVirusScanAdapter adapter() {
        return new ClamAvVirusScanAdapter("127.0.0.1", fakeClamd.getLocalPort(),
                Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("stream: OK → CLEAN")
    void cleanPayloadMapsToClean() {
        scriptedResponse = "stream: OK\0";
        assertThat(adapter().scan(PublicId.random(), "hello".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(VirusScanGateway.Verdict.CLEAN);
    }

    @Test
    @DisplayName("stream: Eicar-Test-Signature FOUND → INFECTED，绝不放行")
    void infectedPayloadMapsToInfected() {
        scriptedResponse = "stream: Eicar-Test-Signature FOUND\0";
        assertThat(adapter().scan(PublicId.random(), "X5O!P%@AP".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(VirusScanGateway.Verdict.INFECTED);
    }

    @Test
    @DisplayName("无法解读的应答按扫描不可用处理（fail-closed），不是 CLEAN")
    void unintelligibleResponseFailsClosed() {
        scriptedResponse = "UNKNOWN PROTOCOL ERROR\0";
        VirusScanGateway.ScannerUnavailableException failure = catchThrowableOfType(
                () -> adapter().scan(PublicId.random(), new byte[1]),
                VirusScanGateway.ScannerUnavailableException.class);
        assertThat(failure.getMessage()).contains("无法解读");
    }

    @Test
    @DisplayName("引擎不可达：ScannerUnavailableException（调用方置隔离态），绝不伪装干净")
    void unreachableEngineFailsClosed() throws Exception {
        int deadPort = fakeClamd.getLocalPort();
        fakeClamd.close();
        acceptThread.join(5_000);
        ClamAvVirusScanAdapter adapter = new ClamAvVirusScanAdapter("127.0.0.1", deadPort,
                Duration.ofMillis(300), Duration.ofMillis(300));
        VirusScanGateway.ScannerUnavailableException failure = catchThrowableOfType(
                () -> adapter.scan(PublicId.random(), new byte[1]),
                VirusScanGateway.ScannerUnavailableException.class);
        assertThat(failure.getMessage()).contains("不可用");
    }
}
