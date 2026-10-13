package com.feige.v2.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 证据端口「同源代理写入」的对象层单测。只钉 {@code putBytes} 的两条不可回退语义：
 * <ul>
 *   <li><b>覆写而非内容寻址</b>：请求不得带 {@code If-None-Match}——直传的预签名 PUT 允许覆盖，
 *       "补传写同一 key、后传覆盖先传"是端口既定语义；带上条件头二次补传会被 412 挡死；</li>
 *   <li><b>排程清除是写入的硬门</b>：写入前先探 {@code <ref>.purge}，命中即拒且一个字节都不落盘，
 *       与 {@code reissueUpload} 同一口径，杜绝用补传绕过清除。</li>
 * </ul>
 * stage/seal/signForRead 的端到端正确性由 MinIO 容器 IT 兜底——假传输判不了 HMAC。
 */
class S3VerificationEvidenceAdapterTest {

    private static final Instant NOW = Instant.parse("2026-09-21T12:00:00Z");
    private static final String REF = "verification/7/actor-1/student/abc";

    /** 按脚本出队的假传输：一次请求取一个响应，出队顺序即调用顺序，请求全部留痕。 */
    private static final class ScriptedTransport implements HttpTransport {

        private final Deque<Response> script = new ArrayDeque<>();
        final List<Request> requests = new ArrayList<>();

        ScriptedTransport then(int status) {
            script.addLast(new Response(status, Map.of(), new byte[0]));
            return this;
        }

        @Override
        public Response send(Request request) {
            requests.add(request);
            if (script.isEmpty()) {
                throw new IllegalStateException("假传输脚本已耗尽，收到第 " + requests.size() + " 个请求："
                        + request.method() + " " + request.url());
            }
            return script.removeFirst();
        }
    }

    private static S3VerificationEvidenceAdapter adapter(ScriptedTransport transport) {
        return new S3VerificationEvidenceAdapter(new S3BlobStorageAdapter(transport,
                "http://127.0.0.1:9000", "us-east-1", "feige-media", "ak", "sk",
                Duration.ofSeconds(1), Duration.ofSeconds(2), TimeProvider.fixed(NOW), null));
    }

    @Test
    @DisplayName("putBytes：未排程清除 → 原 key 覆写（PUT 无 If-None-Match），先探 .purge 再写")
    void overwriteIgnoresContentAddressing() {
        ScriptedTransport transport = new ScriptedTransport()
                .then(404)   // HEAD <ref>.purge：不存在 → 允许写入
                .then(200);  // PUT <ref>：覆写成功
        adapter(transport).putBytes(REF, "fake-png-bytes".getBytes(StandardCharsets.UTF_8));

        assertThat(transport.requests).hasSize(2);
        HttpTransport.Request head = transport.requests.get(0);
        assertThat(head.method()).isEqualTo("HEAD");
        assertThat(head.url()).endsWith("/feige-media/" + REF + ".purge");

        HttpTransport.Request put = transport.requests.get(1);
        assertThat(put.method()).isEqualTo("PUT");
        // 写的是本体对象，不是标记对象
        assertThat(put.url()).endsWith("/feige-media/" + REF);
        // 覆写语义：不带条件头，否则二次补传被 412 挡死
        assertThat(put.headers()).doesNotContainKey("if-none-match");
        assertThat(put.headers().get("x-amz-content-sha256")).hasSize(64);
        assertThat(new String(put.body(), StandardCharsets.UTF_8)).isEqualTo("fake-png-bytes");
    }

    @Test
    @DisplayName("putBytes：已排程清除（.purge 命中）→ ACCESS_DENIED，一个字节都不写")
    void refusesWhenPurgeScheduled() {
        ScriptedTransport transport = new ScriptedTransport().then(200); // HEAD .purge 存在
        assertThatThrownBy(() -> adapter(transport).putBytes(REF, new byte[] {1, 2, 3}))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        // 只发了探测请求，没有 PUT
        assertThat(transport.requests).hasSize(1);
        assertThat(transport.requests.get(0).method()).isEqualTo("HEAD");
    }

    @Test
    @DisplayName("putBytes：空载荷/空引用在出网前就拒，不发任何请求")
    void validatesBeforeAnyHttpCall() {
        ScriptedTransport transport = new ScriptedTransport();
        S3VerificationEvidenceAdapter adapter = adapter(transport);

        assertThatThrownBy(() -> adapter.putBytes(REF, new byte[0]))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> adapter.putBytes(REF, null))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> adapter.putBytes("   ", new byte[] {1}))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        assertThat(transport.requests).isEmpty();
    }
}
