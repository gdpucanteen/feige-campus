package com.feige.v2.infrastructure.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.port.ContentCachePort.CachedProjection;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 拒绝式缓存的契约：读写在未配置 Redis 时显式 CAPABILITY_NOT_CONFIGURED(10_008)，
 * 驱逐是安全空操作（缓存从未写入过，驱逐不该阻断策略变更）。
 */
class UnconfiguredContentCacheAdapterTest {

    private final UnconfiguredContentCacheAdapter adapter = new UnconfiguredContentCacheAdapter();

    private V2Exception refuse(Runnable call) {
        return org.assertj.core.api.Assertions.catchThrowableOfType(call::run, V2Exception.class);
    }

    @Test
    @DisplayName("get/put 显式拒绝：稳定错误码 10_008，不假装未命中")
    void readAndWriteRefuseWithStableCode() {
        V2Exception getError = refuse(() -> adapter.get("any:key"));
        V2Exception putError = refuse(() -> adapter.put("any:key", new CachedProjection(PublicId.random(),
                1L, "VERIFIED", true, false, "文本", PublicId.random(), "作者", "VERIFIED",
                java.time.Instant.now()), Duration.ofMinutes(5)));

        assertThat(getError.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThat(getError.httpStatus()).isEqualTo(503);
        assertThat(getError.detail()).contains("get");
        assertThat(putError.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThat(putError.detail()).contains("put");
    }

    @Test
    @DisplayName("evict 安全空操作：不抛（策略变更流程不能被未配置的缓存卡住）")
    void evictIsSafeNoOp() {
        assertThatCode(() -> adapter.evict(List.of("a", "b"))).doesNotThrowAnyException();
    }
}
