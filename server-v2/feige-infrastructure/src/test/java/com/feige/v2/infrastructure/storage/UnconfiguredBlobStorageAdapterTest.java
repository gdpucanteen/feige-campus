package com.feige.v2.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.port.BlobStorageGateway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link UnconfiguredBlobStorageAdapter} 的 fail-closed 断言：未接入对象存储时每一条路径
 * （包括"无害"的 exists/stat）都必须显式失败，绝不假装成功。
 */
class UnconfiguredBlobStorageAdapterTest {

    private final BlobStorageGateway gateway = new UnconfiguredBlobStorageAdapter();

    private static void assertCapabilityNotConfigured(ThrowingCall call) {
        assertThatThrownBy(call::invoke)
                .as("未接入对象存储的路径必须 fail-closed")
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
    }

    private interface ThrowingCall {
        void invoke();
    }

    @Test
    @DisplayName("写/读/删/签名/探测全部拒绝，错误码固定 CAPABILITY_NOT_CONFIGURED(10_008)")
    void everyPathFailsClosed() {
        assertThat(ErrorCode.CAPABILITY_NOT_CONFIGURED.number()).isEqualTo(10_008);
        assertThat(ErrorCode.CAPABILITY_NOT_CONFIGURED.httpStatus()).isEqualTo(503);

        assertCapabilityNotConfigured(() -> gateway.put("1/key", new byte[] {1}));
        assertCapabilityNotConfigured(() -> gateway.readPrefix("1/key", 16));
        assertCapabilityNotConfigured(() -> gateway.exists("1/key"));
        assertCapabilityNotConfigured(() -> gateway.delete("1/key"));
        assertCapabilityNotConfigured(() -> gateway.sign("1/key", Instant.parse("2026-09-19T03:00:00Z"), "v1"));
        assertCapabilityNotConfigured(() -> gateway.stat("1/key"));
    }

    @Test
    @DisplayName("拒绝原因必须点名能力未配置与 fail-closed 理由，而不是含糊的 5xx")
    void refusalExplainsCapabilityGap() {
        try {
            gateway.put("1/key", new byte[] {1});
            org.assertj.core.api.Assertions.fail("必须拒绝");
        } catch (V2Exception error) {
            assertThat(error.httpStatus()).isEqualTo(503);
            assertThat(error.detail()).contains("对象存储").contains("fail-closed");
        }
    }

    @Test
    @DisplayName("SignedUrl 的过期判定保持端口语义（真实适配器复用同一 record）")
    void signedUrlSemanticsUnchanged() {
        BlobStorageGateway.SignedUrl url = new BlobStorageGateway.SignedUrl("https://oss/x",
                Instant.parse("2026-09-19T03:00:00Z"), "acl-v2", "sig");
        assertThat(url.expiredAt(Instant.parse("2026-09-19T02:59:59Z"))).isFalse();
        assertThat(url.expiredAt(Instant.parse("2026-09-19T03:00:00Z"))).isTrue();
        assertThat(url.aclVersion()).isEqualTo("acl-v2");
    }
}
