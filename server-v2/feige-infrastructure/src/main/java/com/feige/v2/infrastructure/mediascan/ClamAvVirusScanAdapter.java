package com.feige.v2.infrastructure.mediascan;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.VirusScanGateway;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

/**
 * {@link VirusScanGateway} 的 ClamAV clamd 实现（INET 模式，{@code INSTREAM} 协议，
 * 纯 JDK socket——clamd 无官方 Java 客户端约定，协议本身就是报文级规范）。
 *
 * <p>协议（一次连接一个扫描会话）：
 * <pre>
 *   C: "zINSTREAM\0"
 *   C: [4 字节大端长度][字节块]* …  （块上限 8KB）
 *   C: [0x00000000]               （零长块 = 流结束）
 *   S: "stream: OK\0"             → CLEAN
 *   S: "stream: &lt;名称&gt; FOUND\0"   → INFECTED
 * </pre>
 *
 * <p>fail-closed 边界（与 {@link UnconfiguredVirusScanAdapter} 同一条纪律）：
 * 连接失败/超时/协议残缺/熔断打开一律抛 {@link ScannerUnavailableException}——
 * 调用方把对象置隔离态并投递复检任务，绝不把"引擎够不着"翻译成 CLEAN。
 * 熔断在扫描之外（连续失败过半快速失败）：媒体上传洪峰期间 clamd 宕机时，
 * 快速失败让请求落到复检任务队列，而不是在 connect 超时上排队耗尽线程。
 */
public final class ClamAvVirusScanAdapter implements VirusScanGateway {

    private static final byte[] COMMAND = "zINSTREAM\0".getBytes(StandardCharsets.UTF_8);
    private static final int CHUNK_SIZE = 8 * 1024;
    private static final int FOUND_SUFFIX_LENGTH = " FOUND".length();

    private final String host;
    private final int port;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final CircuitBreaker circuitBreaker;

    public ClamAvVirusScanAdapter(String host, int port, Duration connectTimeout, Duration readTimeout) {
        this.host = Objects.requireNonNull(host, "host").trim();
        if (this.host.isEmpty()) {
            throw new IllegalArgumentException("clamd host 不能为空");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("clamd 端口非法: " + port);
        }
        this.port = port;
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        this.readTimeout = Objects.requireNonNull(readTimeout, "readTimeout");
        this.circuitBreaker = CircuitBreaker.of("v2-adapter-clamav", CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(3)
                .recordExceptions(TransientScanException.class)
                .build());
    }

    @Override
    public Verdict scan(PublicId mediaId, byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        try {
            return circuitBreaker.executeSupplier(() -> {
                try {
                    return scanOnce(payload);
                } catch (IOException ex) {
                    throw new TransientScanException(ex);
                }
            });
        } catch (TransientScanException transientFailure) {
            throw new ScannerUnavailableException(
                    "病毒扫描引擎不可用 host=" + host + ":" + port + "（mediaId=" + mediaId + "）",
                    transientFailure.getCause());
        } catch (CallNotPermittedException open) {
            throw new ScannerUnavailableException("病毒扫描熔断打开（连续失败过半），媒体保持隔离", open);
        }
    }

    private Verdict scanOnce(byte[] payload) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), (int) connectTimeout.toMillis());
            socket.setSoTimeout((int) readTimeout.toMillis());
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write(COMMAND);
            out.flush();
            for (int offset = 0; offset < payload.length; offset += CHUNK_SIZE) {
                int length = Math.min(CHUNK_SIZE, payload.length - offset);
                out.writeInt(length);
                out.write(payload, offset, length);
            }
            out.writeInt(0);
            out.flush();
            return parseVerdict(readResponse(socket.getInputStream()));
        }
    }

    private Verdict parseVerdict(String response) {
        String trimmed = response.trim();
        if (trimmed.endsWith("OK")) {
            return Verdict.CLEAN;
        }
        int foundAt = trimmed.lastIndexOf(" FOUND");
        if (foundAt > 0 && foundAt + FOUND_SUFFIX_LENGTH == trimmed.length()) {
            return Verdict.INFECTED;
        }
        throw new ScannerUnavailableException("病毒扫描引擎返回无法解读的结论: " + clipped(trimmed),
                null);
    }

    private static String readResponse(InputStream in) throws IOException {
        byte[] buffer = new byte[512];
        StringBuilder response = new StringBuilder();
        int read;
        while ((read = in.read(buffer)) > 0) {
            response.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
            if (read < buffer.length || response.toString().indexOf('\0') >= 0) {
                break;
            }
        }
        return response.toString().replace("\0", "").trim();
    }

    private static String clipped(String value) {
        return value.length() > 200 ? value.substring(0, 200) + "…" : value;
    }

    /** IOException 的运行时包装：熔断器按失败计（recordExceptions 命中），循环外还原语义。 */
    private static final class TransientScanException extends RuntimeException {

        private TransientScanException(IOException cause) {
            super(cause);
        }
    }
}
