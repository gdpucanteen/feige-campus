package com.feige.v2.web.error;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * advice 够不到的交付面出口（servlet 过滤器、ws 握手拒绝、流式端点的同步错误段）共用的
 * 错误信封写出器。{@code RestErrorHandler} 管不到过滤链，也管不到 Accept 被钉在
 * {@code text/event-stream} 上的流式请求——这些出口必须写出<b>同一个</b>
 * {@link ApiErrorEnvelope} 形状，集中在这里，禁止各出口自己拼 JSON。
 *
 * <p>信封各字段都是线格式原子值（字符串/数字/布尔/映射），独立 writer 即可，
 * 不需要 V2 值类型模块。
 */
public final class ErrorEnvelopeWriter {

    private static final JsonMapper WRITER = new JsonMapper();

    private ErrorEnvelopeWriter() {
    }

    /** servlet 响应出口：置状态码 + JSON 信封；响应已提交时静默放弃。 */
    public static void write(HttpServletResponse response, ErrorCode code, String detail, String traceId) {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(code.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        try {
            writeTo(response.getOutputStream(), code, detail, traceId);
        } catch (IOException ignored) {
            // 错误体写不出去时状态码已置位；无第二出口
        }
    }

    /** 流出口（ServerHttpResponse#getBody 等）：只写信封，状态码由调用方置位。 */
    public static void writeTo(OutputStream out, ErrorCode code, String detail, String traceId) {
        try {
            WRITER.writeValue(out, ApiErrorEnvelope.of(code, detail, traceId));
        } catch (JacksonException ignored) {
            // 错误体写不出去时状态码已置位；无第二出口
        }
    }
}
