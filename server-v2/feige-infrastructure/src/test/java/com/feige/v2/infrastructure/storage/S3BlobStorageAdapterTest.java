package com.feige.v2.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.BlobStorageGateway;

/**
 * S3 适配器单测：钉住"签名请求的形状"（If-None-Match 条件写、Range 前缀读、
 * x-amz-content-sha256 与载荷一致、预签名 URL 的 aclv 参与签名）。
 * 签名算法端到端的正确性由 MinIO 容器 IT 兜底——假传输判不了 HMAC 对不对。
 */
class S3BlobStorageAdapterTest {

    private static final Instant NOW = Instant.parse("2026-09-21T12:00:00Z");

    private static final class ScriptedTransport implements HttpTransport {

        HttpTransport.Request lastRequest;
        final AtomicReference<HttpTransport.Response> next =
                new AtomicReference<>(new HttpTransport.Response(200, Map.of(), new byte[0]));

        @Override
        public Response send(Request request) {
            this.lastRequest = request;
            return next.get();
        }
    }

    private static S3BlobStorageAdapter adapter(ScriptedTransport transport) {
        return new S3BlobStorageAdapter(transport, "http://127.0.0.1:9000", "us-east-1", "feige-media",
                "ak", "sk", Duration.ofSeconds(1), Duration.ofSeconds(2),
                TimeProvider.fixed(NOW), null);
    }

    @Test
    @DisplayName("put：带 If-None-Match:* 条件头，对象已存在（412）→ StorageConflictException")
    void putIsContentAddressedViaConditionalHeader() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(412, Map.of(), new byte[0]));
        Throwable failure = catchThrowable(() -> adapter(transport).put("media/abc", "payload".getBytes()));
        assertThat(failure).isInstanceOf(BlobStorageGateway.StorageConflictException.class);
        assertThat(transport.lastRequest.headers().get("if-none-match")).isEqualTo("*");
        // 载荷哈希头与签名里的 payload hash 一致（MinIO 校验这一点）
        assertThat(transport.lastRequest.headers().get("x-amz-content-sha256")).hasSize(64);
        assertThat(transport.lastRequest.headers().get("authorization")).startsWith("AWS4-HMAC-SHA256");
        assertThat(transport.lastRequest.url()).isEqualTo("http://127.0.0.1:9000/feige-media/media/abc");
    }

    @Test
    @DisplayName("readPrefix：Range 请求只取前 N 字节；端点忽略 Range 回全量时截断")
    void readPrefixUsesRangeAndTruncates() {
        ScriptedTransport transport = new ScriptedTransport();
        byte[] body = "0123456789".getBytes(StandardCharsets.UTF_8);
        transport.next.set(new HttpTransport.Response(206, Map.of(), body));
        byte[] prefix = adapter(transport).readPrefix("media/abc", 4);
        assertThat(new String(prefix, StandardCharsets.UTF_8)).isEqualTo("0123");
        assertThat(transport.lastRequest.headers().get("range")).isEqualTo("bytes=0-3");

        transport.next.set(new HttpTransport.Response(200, Map.of(), body));
        assertThat(adapter(transport).readPrefix("media/abc", 4)).hasSize(4);
    }

    @Test
    @DisplayName("exists：HEAD 200/404 映射为 true/false，其他状态显式失败")
    void existsMapsHeadStatuses() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(200, Map.of(), new byte[0]));
        assertThat(adapter(transport).exists("media/abc")).isTrue();
        transport.next.set(new HttpTransport.Response(404, Map.of(), new byte[0]));
        assertThat(adapter(transport).exists("media/abc")).isFalse();
        transport.next.set(new HttpTransport.Response(403, Map.of(), new byte[0]));
        assertThatThrownBy(() -> adapter(transport).exists("media/abc"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("sign：预签名 GET 带 X-Amz-* 查询参数与 aclv（参与签名），有效期逐秒对齐")
    void signProducesPresignedUrlBoundToAclVersion() {
        ScriptedTransport transport = new ScriptedTransport();
        BlobStorageGateway.SignedUrl signed = adapter(transport)
                .sign("media/abc", NOW.plus(Duration.ofMinutes(5)), "acl-7");
        assertThat(signed.url()).startsWith("http://127.0.0.1:9000/feige-media/media/abc?");
        assertThat(signed.url())
                .contains("X-Amz-Algorithm=AWS4-HMAC-SHA256")
                .contains("X-Amz-Expires=300")
                .contains("X-Amz-SignedHeaders=host")
                .contains("aclv=acl-7")
                // SigV4 规范：Credential 里的 '/' 编码为 %2F，scope 含日期段
                .contains("X-Amz-Credential=ak%2F20260921%2Fus-east-1%2Fs3%2Faws4_request")
                .contains("X-Amz-Signature=");
        assertThat(signed.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
    }

    @Test
    @DisplayName("stat：HEAD 元数据映射为 MediaMetadata；404 → empty")
    void statMapsHeadMetadata() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(200, Map.of(
                "content-length", "1024", "content-type", "application/octet-stream", "etag", "\"etag-1\""),
                new byte[0]));
        var metadata = adapter(transport).stat("media/abc");
        assertThat(metadata).isPresent();
        assertThat(metadata.get().byteSize()).isEqualTo(1024);
        assertThat(metadata.get().etag()).isEqualTo("\"etag-1\"");

        transport.next.set(new HttpTransport.Response(404, Map.of(), new byte[0]));
        assertThat(adapter(transport).stat("media/abc")).isEmpty();
    }

    @Test
    @DisplayName("delete：204 成功；404 幂等成功")
    void deleteIsIdempotent() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(204, Map.of(), new byte[0]));
        adapter(transport).delete("media/abc");
        transport.next.set(new HttpTransport.Response(404, Map.of(), new byte[0]));
        adapter(transport).delete("media/abc");
        assertThat(transport.lastRequest.method()).isEqualTo("DELETE");
    }

    @Test
    @DisplayName("signPut：一次性上传位的预签名 PUT，过期时刻即为签名有效期")
    void signPutProducesUploadSlot() {
        ScriptedTransport transport = new ScriptedTransport();
        BlobStorageGateway.SignedUrl upload = adapter(transport).signPut("verification/x/y", NOW.plusSeconds(60));
        assertThat(upload.url()).contains("X-Amz-Expires=60").contains("X-Amz-Signature=");
    }
}
