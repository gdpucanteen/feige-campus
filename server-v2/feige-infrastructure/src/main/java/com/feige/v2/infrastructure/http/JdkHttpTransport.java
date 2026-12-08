package com.feige.v2.infrastructure.http;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;

/**
 * {@link HttpTransport} 的 JDK HttpClient 实现（V2 约定：不引入厂商 SDK）。
 *
 * <p>连接超时建在 {@link HttpClient} 上，读超时是每请求的 {@code HttpRequest.timeout()}
 * ——两次超时分开配置，任一触发都以 {@link IOException} 上抛，由调用方按可重试处理。
 * {@code trustAll} 只允许出现在开发装配（application.yml 已有同名单开关的生产禁止注释），
 * 构造参数显式传入而不是读全局配置，避免某个适配器悄悄绕过。
 */
public final class JdkHttpTransport implements HttpTransport {

    private final HttpClient client;

    public JdkHttpTransport(Duration connectTimeout, boolean trustAll) {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(connectTimeout);
        if (trustAll) {
            builder.sslContext(trustAllContext());
        }
        this.client = builder.build();
    }

    @Override
    public Response send(Request request) throws IOException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(request.url()))
                .timeout(request.readTimeout());
        for (Map.Entry<String, String> header : request.headers().entrySet()) {
            // host/content-length 是 JDK HttpClient 的受限头：host 由 URI 自动生成
            // （SigV4 签的 host 与 URI authority 一致），content-length 由 BodyPublisher 推导
            String name = header.getKey();
            if (name.equalsIgnoreCase("host") || name.equalsIgnoreCase("content-length")) {
                continue;
            }
            builder.header(name, header.getValue());
        }
        byte[] body = request.body();
        if (body == null || body.length == 0) {
            builder.method(request.method(), HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(request.method(), HttpRequest.BodyPublishers.ofByteArray(body));
        }
        try {
            HttpResponse.BodyHandler<byte[]> handler = request.maxResponseBytes() < 0
                    ? HttpResponse.BodyHandlers.ofByteArray()
                    : info -> new LimitedResponseBody(request.maxResponseBytes(),
                            info.headers().firstValueAsLong("content-length").orElse(-1L));
            HttpResponse<byte[]> response;
            if (request.maxResponseBytes() < 0) {
                response = client.send(builder.build(), handler);
            } else {
                var pending = client.sendAsync(builder.build(), handler);
                try {
                    response = pending.get(request.readTimeout().toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (java.util.concurrent.TimeoutException timedOut) {
                    pending.cancel(true);
                    throw new java.net.http.HttpTimeoutException("bounded response timed out");
                } catch (java.util.concurrent.ExecutionException failed) {
                    if (failed.getCause() instanceof ResponseLimitExceeded exceeded) throw exceeded;
                    throw new IOException("bounded HTTP response failed", failed.getCause());
                } catch (InterruptedException interrupted) {
                    pending.cancel(true);
                    throw interrupted;
                }
            }
            return new Response(response.statusCode(), lowerCaseHeaders(response.headers()), response.body());
        } catch (IOException ex) {
            for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
                if (cause instanceof ResponseLimitExceeded exceeded) throw exceeded;
            }
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("HTTP 调用被中断: " + request.url(), ex);
        }
    }

    private static Map<String, String> lowerCaseHeaders(java.net.http.HttpHeaders headers) {
        Map<String, String> mapped = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.map().forEach((name, values) -> {
            if (values != null && !values.isEmpty()) {
                mapped.put(name.toLowerCase(java.util.Locale.ROOT), values.getFirst());
            }
        });
        return mapped;
    }

    private static javax.net.ssl.SSLContext trustAllContext() {
        javax.net.ssl.TrustManager[] permissive = new javax.net.ssl.TrustManager[]{
                new javax.net.ssl.X509TrustManager() {
                    @Override public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) { }
                    @Override public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) { }
                    @Override public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                        return new java.security.cert.X509Certificate[0];
                    }
                }
        };
        try {
            javax.net.ssl.SSLContext context = javax.net.ssl.SSLContext.getInstance("TLS");
            context.init(null, permissive, new java.security.SecureRandom());
            return context;
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("trust-all SSLContext 初始化失败", ex);
        }
    }
}
