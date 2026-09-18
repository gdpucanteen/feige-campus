package com.feige.v2.platform.ai;

import java.util.List;
import java.util.Objects;

/**
 * AI 供应商端口（SSE 流式）。实现在 infrastructure（java.net.http / 官方 SDK）。
 *
 * <p>端口形状约束：
 * <ul>
 *   <li>{@link Turn#poll(int)} 非阻塞增量取帧，Web 层按 SSE 帧原样转发，
 *       不在服务端攒完整答案再吐（那样"流式"只是话术）；</li>
 *   <li>终止帧 {@code event: done} 或 {@code event: error} 必至其一；
 *       没拿到终止帧就断流，应用层一律按失败处理并触发自动回补；</li>
 *   <li>{@link Turn#usage()} 只在终止帧后可信。</li>
 * </ul>
 *
 * <p>{@link TurnRequest#contexts()} 是 RAG 上下文，只能来自调用方已按策略过滤的内容摘要 ——
 * 端口本身不做授权。
 */
public interface AiGatewayPort {

    String provider();

    boolean available();

    /** 打开一个流式回合。供应商不可用时抛 {@link ProviderUnavailableException}（可重试）。 */
    Turn open(TurnRequest request) throws ProviderUnavailableException;

    /**
     * @param requestId 端到端追踪与幂等定位
     * @param contexts  已授权的 RAG 上下文（contentId + 摘要）
     * @param maxTokens 上限，防止单回合打爆额度
     */
    record TurnRequest(String requestId, String model, String prompt, List<RagContext> contexts, int maxTokens) {

        public TurnRequest {
            contexts = List.copyOf(Objects.requireNonNull(contexts, "contexts"));
            if (requestId == null || requestId.isBlank()) {
                throw new IllegalArgumentException("AI 回合必须携带 requestId");
            }
            if (maxTokens < 1) {
                throw new IllegalArgumentException("maxTokens 必须为正");
            }
        }
    }

    record RagContext(String contentId, String excerpt) {
    }

    /** 一次流式回合。必须 {@link #close()}，无论成功失败。 */
    interface Turn {

        /** @return 至多 {@code maxChunks} 条增量帧；空列表表示暂时没数据 */
        List<StreamChunk> poll(int maxChunks);

        /** 累计用量；终止帧之前为 0。 */
        Usage usage();

        boolean finished();

        /** 释放连接；必须在 finally 中调用。 */
        void close();
    }

    /**
     * 一帧 SSE 事件。
     *
     * @param event {@code delta} / {@code done} / {@code error}
     * @param data  帧负载；{@code done} 固定为 {@code [DONE]}
     */
    record StreamChunk(String event, String data) {

        public static final String EVENT_DELTA = "delta";
        public static final String EVENT_DONE = "done";
        public static final String EVENT_ERROR = "error";
        public static final String DONE_PAYLOAD = "[DONE]";

        public StreamChunk {
            Objects.requireNonNull(event, "event");
            data = data == null ? "" : data;
        }

        public static StreamChunk delta(String text) {
            return new StreamChunk(EVENT_DELTA, text == null ? "" : text);
        }

        public static StreamChunk done() {
            return new StreamChunk(EVENT_DONE, DONE_PAYLOAD);
        }

        public static StreamChunk error(String reason) {
            return new StreamChunk(EVENT_ERROR, reason == null ? "unknown" : reason);
        }

        public boolean terminal() {
            return EVENT_DONE.equals(event) || EVENT_ERROR.equals(event);
        }

        public boolean failed() {
            return EVENT_ERROR.equals(event);
        }

        /** 转 SSE 线格式（Web 层直接写入响应流）。 */
        public String sseFrame() {
            return "event: " + event + "\ndata: " + data + "\n\n";
        }
    }

    record Usage(int promptTokens, int completionTokens) {

        public Usage {
            if (promptTokens < 0 || completionTokens < 0) {
                throw new IllegalArgumentException("token 用量不得为负");
            }
        }

        public int totalTokens() {
            return Math.addExact(promptTokens, completionTokens);
        }

        public Usage plus(Usage other) {
            return new Usage(Math.addExact(promptTokens, other.promptTokens),
                    Math.addExact(completionTokens, other.completionTokens));
        }

        public static Usage zero() {
            return new Usage(0, 0);
        }
    }

    /** 供应商不可用：可重试；调用方必须回补已扣额度。 */
    class ProviderUnavailableException extends Exception {

        private final boolean retryable;

        public ProviderUnavailableException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }

        public ProviderUnavailableException(String message, Throwable cause) {
            super(message, cause);
            this.retryable = true;
        }

        public boolean retryable() {
            return retryable;
        }
    }
}
