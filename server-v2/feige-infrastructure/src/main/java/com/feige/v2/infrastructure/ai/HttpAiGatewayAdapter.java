package com.feige.v2.infrastructure.ai;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.v2.platform.ai.AiGatewayPort;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

/**
 * {@link AiGatewayPort} 的 OpenAI 兼容 SSE 实现（{@code POST {base}/chat/completions}
 * + {@code stream=true}，JDK HttpClient；V2 约定不引入厂商 SDK）。
 *
 * <p>端口契约的落点：
 * <ul>
 *   <li><b>真流式</b>：响应体按行读取，一帧 {@code delta} 入队一帧；{@link Turn#poll} 非阻塞
 *       取队首帧，Web 层拿到什么转发什么——服务端不攒完整答案；</li>
 *   <li><b>终止帧必至其一</b>：{@code data: [DONE]} → done；EOF 未见到终止帧 →
 *       error("上游断流")；HTTP 非 2xx/超时/熔断 → {@link ProviderUnavailableException}。
 *       假装成功的空回合会把已扣额度吞掉，这是对账上最坏的一种故障；</li>
 *   <li><b>usage 只在终止帧后可信</b>：{@code stream_options.include_usage} 请求的末帧
 *       usage 在 done 帧之前入账，之前 {@link Turn#usage()} 恒为 0；</li>
 *   <li><b>错误映射</b>：429/5xx/超时/连接失败/熔断打开 → retryable（调用方回补额度后
 *       可重试）；401/403/404/422 → 不可重试（配置或参数错误，重投无意义）。</li>
 * </ul>
 *
 * <p>读帧线程是虚拟线程（Boot 已开 {@code spring.threads.virtual.enabled}）：每回合一条；
 * {@code close()} 关闭响应流 + 中断线程，阻塞在 {@code readLine}/{@code put} 上的读帧
 * 随之退出。队列有界（64 帧），满时读帧线程阻塞在 put 上——反压作用于供应商连接，
 * 不作用于调用方线程。
 */
public final class HttpAiGatewayAdapter implements AiGatewayPort {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<Integer> RETRYABLE_STATUSES = Set.of(408, 409, 425, 429, 500, 502, 503, 504);
    private static final int QUEUE_CAPACITY = 64;
    private static final String DONE_DATA = "[DONE]";

    private final HttpClient client;
    private final String completionsUrl;
    private final String apiKey;
    private final String defaultModel;
    private final Duration readTimeout;
    private final CircuitBreaker circuitBreaker;

    public HttpAiGatewayAdapter(String baseUrl, String apiKey, String defaultModel,
                                Duration connectTimeout, Duration readTimeout) {
        String trimmed = Objects.requireNonNull(baseUrl, "baseUrl").trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        this.completionsUrl = trimmed + "/chat/completions";
        this.apiKey = Objects.requireNonNull(apiKey, "apiKey").trim();
        this.defaultModel = Objects.requireNonNull(defaultModel, "defaultModel").trim();
        this.readTimeout = Objects.requireNonNull(readTimeout, "readTimeout");
        this.client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        this.circuitBreaker = CircuitBreaker.of("v2-adapter-ai-gateway", CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(3)
                .recordExceptions(IOException.class, TransientHttpException.class, RetryableStatusException.class)
                .build());
    }

    @Override
    public String provider() {
        return "openai-compatible";
    }

    @Override
    public boolean available() {
        // 构造即已通过配置校验（baseUrl/apiKey/model 缺一装配失败）；运行中不可用由
        // open() 的故障语义表达——AI 供应商没有廉价的探测端点，探活本身也是一次计费调用。
        return true;
    }

    @Override
    public Turn open(TurnRequest request) throws ProviderUnavailableException {
        Map<String, Object> body = Map.of(
                "model", request.model() == null || request.model().isBlank() ? defaultModel : request.model(),
                "stream", true,
                "stream_options", Map.of("include_usage", true),
                "max_tokens", request.maxTokens(),
                "messages", messagesOf(request));
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(completionsUrl))
                .timeout(readTimeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(toJson(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<InputStream> response;
        try {
            response = circuitBreaker.executeSupplier(() -> {
                try {
                    HttpResponse<InputStream> received =
                            client.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
                    if (RETRYABLE_STATUSES.contains(received.statusCode())) {
                        // 在熔断器内抛出：供应商暂时性故障要计入失败率
                        throw new RetryableStatusException(received.statusCode());
                    }
                    return received;
                } catch (IOException ex) {
                    throw new TransientHttpException(ex);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new TransientHttpException(new IOException("AI 调用被中断", ex));
                }
            });
        } catch (TransientHttpException transientFailure) {
            throw new ProviderUnavailableException(
                    "AI 供应商连接失败/超时: " + String.valueOf(transientFailure.getCause().getMessage()),
                    transientFailure.getCause());
        } catch (RetryableStatusException statusFailure) {
            throw new ProviderUnavailableException("AI 供应商暂时不可用 HTTP " + statusFailure.status, null);
        } catch (CallNotPermittedException open) {
            throw new ProviderUnavailableException("AI 供应商熔断打开（连续失败过半）", open);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String detail;
            try (InputStream errorBody = response.body()) {
                detail = new String(errorBody.readNBytes(200), StandardCharsets.UTF_8);
            } catch (IOException closeFailure) {
                detail = "";
            }
            throw new ProviderUnavailableException("AI 供应商拒绝回合 HTTP " + response.statusCode()
                    + "（requestId=" + request.requestId() + "）" + detail, false);
        }
        return new HttpTurn(response.body(), request.requestId());
    }

    private static List<Map<String, Object>> messagesOf(TurnRequest request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        for (AiGatewayPort.RagContext context : request.contexts()) {
            messages.add(Map.of("role", "system", "content",
                    "[资料 " + context.contentId() + "] " + context.excerpt()));
        }
        messages.add(Map.of("role", "user", "content", request.prompt()));
        return List.copyOf(messages);
    }

    private static String toJson(Object body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 一次流式回合：读帧虚拟线程 + 有界帧队列。 */
    private final class HttpTurn implements Turn {

        private final BlockingQueue<StreamChunk> frames = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        private final InputStream body;
        private final Thread readerThread;
        private volatile Usage usage = Usage.zero();
        private volatile boolean terminalDelivered;
        private volatile boolean closed;

        private HttpTurn(InputStream body, String requestId) {
            this.body = body;
            this.readerThread = Thread.ofVirtual().name("ai-turn-" + requestId).start(this::readFrames);
        }

        private void readFrames() {
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String line;
                while (!closed && (line = lines.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring("data:".length()).trim();
                    if (data.isEmpty()) {
                        continue;
                    }
                    if (DONE_DATA.equals(data)) {
                        enqueue(StreamChunk.done());
                        return;
                    }
                    JsonNode payload = MAPPER.readTree(data);
                    JsonNode error = payload.path("error");
                    if (error.isObject()) {
                        enqueue(StreamChunk.error(error.path("message").asText("supplier error")));
                        return;
                    }
                    JsonNode usageNode = payload.path("usage");
                    if (usageNode.isObject()) {
                        usage = new Usage(usageNode.path("prompt_tokens").asInt(0),
                                usageNode.path("completion_tokens").asInt(0));
                    }
                    for (JsonNode choice : payload.path("choices")) {
                        String delta = choice.path("delta").path("content").asText("");
                        if (!delta.isEmpty()) {
                            enqueue(StreamChunk.delta(delta));
                        }
                    }
                }
                // EOF 且没有 [DONE]：按断流失败处理，绝不伪装成功
                enqueue(StreamChunk.error("上游断流，未收到终止帧"));
            } catch (IOException readFailure) {
                if (!closed) {
                    enqueue(StreamChunk.error("读帧失败: " + readFailure.getMessage()));
                }
            }
        }

        /** 队列满时阻塞读帧线程（反压给供应商连接）；回合已关闭时静默丢弃。 */
        private void enqueue(StreamChunk chunk) {
            try {
                if (!closed) {
                    frames.put(chunk);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public List<StreamChunk> poll(int maxChunks) {
            if (maxChunks < 1) {
                throw new IllegalArgumentException("poll 的 maxChunks 必须 >= 1");
            }
            List<StreamChunk> drained = new ArrayList<>(Math.min(maxChunks, QUEUE_CAPACITY));
            frames.drainTo(drained, maxChunks);
            if (drained.stream().anyMatch(StreamChunk::terminal)) {
                terminalDelivered = true;
            }
            return drained;
        }

        @Override
        public Usage usage() {
            return usage;
        }

        @Override
        public boolean finished() {
            return terminalDelivered;
        }

        @Override
        public void close() {
            closed = true;
            try {
                body.close();
            } catch (IOException ignored) {
                // 流已在供应商侧断开：中断读帧线程兜底
            }
            readerThread.interrupt();
        }
    }

    private static final class TransientHttpException extends RuntimeException {

        private TransientHttpException(IOException cause) {
            super(cause);
        }
    }

    private static final class RetryableStatusException extends RuntimeException {

        private final int status;

        private RetryableStatusException(int status) {
            super("AI 供应商可重试状态 " + status);
            this.status = status;
        }
    }
}
