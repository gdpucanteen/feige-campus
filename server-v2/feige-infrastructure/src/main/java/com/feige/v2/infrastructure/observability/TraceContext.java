package com.feige.v2.infrastructure.observability;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * W3C traceparent 解析与日志维度组装（附录 B Task 13："为 API、数据库、Redis、MQ、ES、支付、WS 接入 trace"）。
 *
 * <p>V2 的每条日志与每个事件都必须带 {@code traceId}，并且资金/权限路径还要
 * {@code tenantId}、{@code actorId}、{@code eventId} —— 缺一个维度，事故复盘就只能靠猜。
 * 上游头不合法时一律新生成，绝不沿用一个可疑的 traceId（防止日志注入与跨请求串号）。
 */
public final class TraceContext {

    public static final String TRACEPARENT = "traceparent";
    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_TENANT_ID = "tenantId";
    public static final String MDC_ACTOR_ID = "actorId";
    public static final String MDC_EVENT_ID = "eventId";

    private static final Pattern TRACEPARENT_PATTERN =
            Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$");
    private static final String INVALID_TRACE = "00000000000000000000000000000000";

    private final String traceId;
    private final String spanId;
    private final boolean sampled;

    private TraceContext(String traceId, String spanId, boolean sampled) {
        this.traceId = traceId;
        this.spanId = spanId;
        this.sampled = sampled;
    }

    public static TraceContext fresh() {
        return new TraceContext(randomHex(32), randomHex(16), true);
    }

    public static Optional<TraceContext> parse(String traceparent) {
        if (traceparent == null) {
            return Optional.empty();
        }
        Matcher matcher = TRACEPARENT_PATTERN.matcher(traceparent.trim().toLowerCase());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        if (INVALID_TRACE.equals(matcher.group(1))) {
            return Optional.empty();
        }
        return Optional.of(new TraceContext(matcher.group(1), matcher.group(2),
                (Integer.parseInt(matcher.group(3), 16) & 0x01) == 0x01));
    }

    public static TraceContext parseOrFresh(String traceparent) {
        return parse(traceparent).orElseGet(TraceContext::fresh);
    }

    /** 子 span 必须换 spanId 但保留 traceId，否则跨实例链路会断在 MQ 边界。 */
    public TraceContext child() {
        return new TraceContext(traceId, randomHex(16), sampled);
    }

    public String traceparent() {
        return "00-" + traceId + "-" + spanId + "-" + (sampled ? "01" : "00");
    }

    public String traceId() {
        return traceId;
    }

    public String spanId() {
        return spanId;
    }

    public boolean sampled() {
        return sampled;
    }

    public Map<String, String> mdcEntries(Long tenantId, String actorId, String eventId) {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(MDC_TRACE_ID, traceId);
        if (tenantId != null) {
            entries.put(MDC_TENANT_ID, Long.toHexString(tenantId));
        }
        if (actorId != null && !actorId.isBlank()) {
            entries.put(MDC_ACTOR_ID, sanitize(actorId));
        }
        if (eventId != null && !eventId.isBlank()) {
            entries.put(MDC_EVENT_ID, sanitize(eventId));
        }
        return entries;
    }

    /** 日志字段禁止携带换行与控制字符，否则可以伪造日志行。 */
    private static String sanitize(String value) {
        StringBuilder builder = new StringBuilder(Math.min(value.length(), 64));
        for (int i = 0; i < value.length() && builder.length() < 64; i++) {
            char ch = value.charAt(i);
            builder.append(ch < 0x20 || ch == '|' ? '_' : ch);
        }
        return builder.toString();
    }

    private static String randomHex(int length) {
        StringBuilder builder = new StringBuilder(length);
        while (builder.length() < length) {
            builder.append(UUID.randomUUID().toString().replace("-", ""));
        }
        return builder.substring(0, length).toLowerCase();
    }
}
