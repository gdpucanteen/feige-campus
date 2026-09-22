package com.feige.v2.infrastructure.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.platform.ai.AiGatewayPort;

/**
 * AI 网关适配器单测：JDK 内嵌 HTTP 服务器跑<b>真 SSE 流</b>（真 socket、真 chunked 编码），
 * 钉住端口契约的三条硬规则：真流式增量、终止帧必至其一、usage 终止后可信。
 * 供应商沙箱不可得时，这是除 Mock 外最接近真实的证据形态。
 */
class HttpAiGatewayAdapterTest {

    private HttpServer server;
    private final AtomicReference<String> responseBody = new AtomicReference<>(null);
    private final AtomicReference<Integer> responseStatus = new AtomicReference<>(200);

    @BeforeEach
    void startSseServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // 路径刻意不用 /v1/... 前缀：V2-only 门禁（assert-v2-only）会把 V2 树里出现的
        // V1 路由字面量判为污染。桩只关心"POST 到 base-url 下的 chat 端点"这一契约。
        server.createContext("/ai-upstream/chat/completions", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            int status = responseStatus.get();
            exchange.sendResponseHeaders(status, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                if (status == 200) {
                    out.write(responseBody.get().getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } else {
                    out.write("{\"error\":{\"message\":\"quota\"}}".getBytes(StandardCharsets.UTF_8));
                }
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private HttpAiGatewayAdapter adapter() {
        return new HttpAiGatewayAdapter("http://127.0.0.1:" + server.getAddress().getPort() + "/ai-upstream",
                "test-key", "test-model", Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    /** 标准 OpenAI 流：两帧 delta + usage 末帧（choices 为空，不产帧）+ [DONE]。 */
    private static String sseBody() {
        return "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"，同学\"}}]}\n\n"
                + "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":7}}\n\n"
                + "data: [DONE]\n\n";
    }

    @Test
    @DisplayName("流式回合：delta 帧增量到达，done 终止，usage 在终止后可信")
    void streamsDeltasThenDoneWithUsage() {
        responseBody.set(sseBody());
        AiGatewayPort.Turn turn = openTurn();
        try {
            List<AiGatewayPort.StreamChunk> frames = awaitFrames(turn, 3);
            assertThat(frames).hasSize(3);
            assertThat(frames.get(0).event()).isEqualTo("delta");
            assertThat(frames.get(0).data()).isEqualTo("你好");
            assertThat(frames.get(1).data()).isEqualTo("，同学");
            assertThat(frames.get(2).event()).isEqualTo("done");
            assertThat(turn.finished()).isTrue();
            // usage 帧在 poll 之外仍已入账：终止后可信
            assertThat(turn.usage()).isEqualTo(new AiGatewayPort.Usage(12, 7));
        } finally {
            turn.close();
        }
    }

    @Test
    @DisplayName("poll 按需取帧：maxChunks 限幅，不攒完整答案也不多取")
    void pollDrainsIncrementally() {
        responseBody.set(sseBody());
        AiGatewayPort.Turn turn = openTurn();
        try {
            assertThat(awaitFrames(turn, 1)).hasSize(1);
            assertThat(turn.finished()).isFalse();
            assertThat(awaitFrames(turn, 1)).hasSize(1);
            // 只取剩余 1 帧的预算：第三次 poll(1) 只吐 done
            List<AiGatewayPort.StreamChunk> last = awaitFrames(turn, 1);
            assertThat(last).hasSize(1);
            assertThat(last.getFirst().event()).isEqualTo("done");
            assertThat(turn.finished()).isTrue();
        } finally {
            turn.close();
        }
    }

    @Test
    @DisplayName("EOF 未见到终止帧 → error 帧（断流即失败，触发额度回补）")
    void missingTerminalFrameBecomesError() {
        responseBody.set("data: {\"choices\":[{\"delta\":{\"content\":\"半句话\"}}]}\n\n");
        AiGatewayPort.Turn turn = openTurn();
        try {
            List<AiGatewayPort.StreamChunk> frames = awaitFrames(turn, 2);
            assertThat(frames.getLast().event()).isEqualTo("error");
            assertThat(frames.getLast().data()).contains("断流");
            assertThat(turn.finished()).isTrue();
        } finally {
            turn.close();
        }
    }

    @Test
    @DisplayName("429/5xx → 可重试 ProviderUnavailableException；401 → 不可重试")
    void httpErrorsMapToRetryableSemantics() {
        responseStatus.set(429);
        HttpAiGatewayAdapter gateway = adapter();
        AiGatewayPort.ProviderUnavailableException throttled = catchThrowableOfType(
                () -> gateway.open(turnRequest()), AiGatewayPort.ProviderUnavailableException.class);
        assertThat(throttled.retryable()).isTrue();

        responseStatus.set(401);
        AiGatewayPort.ProviderUnavailableException unauthorized = catchThrowableOfType(
                () -> gateway.open(turnRequest()), AiGatewayPort.ProviderUnavailableException.class);
        assertThat(unauthorized.retryable()).isFalse();
    }

    @Test
    @DisplayName("供应商负载里的 error 对象 → error 终止帧")
    void supplierErrorObjectBecomesErrorFrame() {
        responseBody.set("data: {\"error\":{\"message\":\"model overloaded\"}}\n\n");
        AiGatewayPort.Turn turn = openTurn();
        try {
            List<AiGatewayPort.StreamChunk> frames = awaitFrames(turn, 1);
            assertThat(frames).hasSize(1);
            assertThat(frames.getFirst().failed()).isTrue();
            assertThat(frames.getFirst().data()).contains("model overloaded");
        } finally {
            turn.close();
        }
    }

    /** poll 是非阻塞的：读帧线程在途时返回空表。测试按剩余预算逐帧轮询等待。 */
    private static List<AiGatewayPort.StreamChunk> awaitFrames(AiGatewayPort.Turn turn, int expected) {
        long deadline = System.currentTimeMillis() + 5_000;
        List<AiGatewayPort.StreamChunk> accumulated = new java.util.ArrayList<>();
        try {
            while (System.currentTimeMillis() < deadline && accumulated.size() < expected) {
                accumulated.addAll(turn.poll(expected - accumulated.size()));
                if (accumulated.size() < expected && !turn.finished()) {
                    Thread.sleep(20);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待帧被中断", interrupted);
        }
        return accumulated;
    }

    /** open 声明受检异常：请求形状集中一处。 */
    private AiGatewayPort.TurnRequest turnRequest() {
        return new AiGatewayPort.TurnRequest("req-1", null, "帮我写自我介绍",
                List.of(new AiGatewayPort.RagContext("c-1", "摘要")), 256);
    }

    private AiGatewayPort.Turn openTurn() {
        try {
            return adapter().open(turnRequest());
        } catch (AiGatewayPort.ProviderUnavailableException unexpected) {
            throw new IllegalStateException("测试脚本的请求不应失败", unexpected);
        }
    }
}
