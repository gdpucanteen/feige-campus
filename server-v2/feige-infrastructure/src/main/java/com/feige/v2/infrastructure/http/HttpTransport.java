package com.feige.v2.infrastructure.http;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/**
 * 供应商 HTTP 出口接缝（与 {@code channel.WechatPayGateway.HttpTransport} 同一形状的独立版本，
 * 供搜索/对象存储/AI/通知等适配器共用）。
 *
 * <p>为什么是接口而不是直接传 {@code HttpClient}：适配器单测必须能覆盖超时、5xx、限流、
 * 断连这些边界而不发真网络请求；生产装配传 {@link JdkHttpTransport}。一个请求进、一个响应出，
 * 异常只可能是 {@link IOException}（含超时与连接失败）。
 */
public interface HttpTransport {

    Response send(Request request) throws IOException;

    /** 请求与响应都自带入向复制 + 出向克隆：报文正文与头部是可重放的调用事实。 */
    record Request(String method, String url, Map<String, String> headers, byte[] body,
                   Duration connectTimeout, Duration readTimeout, int maxResponseBytes) {

        public Request(String method, String url, Map<String, String> headers, byte[] body,
                       Duration connectTimeout, Duration readTimeout) {
            this(method, url, headers, body, connectTimeout, readTimeout, -1);
        }

        public Request withMaxResponseBytes(int limit) {
            if (limit < 1) throw new IllegalArgumentException("response limit");
            return new Request(method, url, headers, body, connectTimeout, readTimeout, limit);
        }

        public Request {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            body = body == null ? null : body.clone();
        }

        @Override
        public byte[] body() {
            return body == null ? null : body.clone();
        }
    }

    final class ResponseLimitExceeded extends IllegalStateException {
        public ResponseLimitExceeded() {
            super("HTTP response exceeds byte limit");
        }
    }

    record Response(int status, Map<String, String> headers, byte[] body) {

        public Response {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            body = body == null ? null : body.clone();
        }

        @Override
        public byte[] body() {
            return body == null ? null : body.clone();
        }

        public String header(String name) {
            return headers.get(name.toLowerCase(java.util.Locale.ROOT));
        }
    }
}
