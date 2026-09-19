package com.feige.v2.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 拒绝式媒体访问的契约：校验/签名在媒体上下文与 OSS 未接入时显式
 * CAPABILITY_NOT_CONFIGURED(10_008)，release 是安全空操作（配额从未被占用）。
 */
class UnconfiguredMediaAccessAdapterTest {

    private final UnconfiguredMediaAccessAdapter adapter = new UnconfiguredMediaAccessAdapter();

    private List<MediaRef> refs() {
        return List.of(new MediaRef(new MediaRef.PublicMediaId(PublicId.random().value()),
                MediaRef.Kind.IMAGE, 2048L, null));
    }

    @Test
    @DisplayName("requireUsable/signFor 显式拒绝：稳定错误码 10_008，不放行未验收的媒体引用")
    void usableAndSignRefuseWithStableCode() {
        V2Exception usableError = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> adapter.requireUsable(7L, PublicId.random(), refs()), V2Exception.class);
        V2Exception signError = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> adapter.signFor(refs(), AccessDecision.allow()), V2Exception.class);

        assertThat(usableError.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThat(usableError.detail()).contains("requireUsable");
        assertThat(signError.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThat(signError.httpStatus()).isEqualTo(503);
        assertThat(signError.detail()).contains("signFor");
    }

    @Test
    @DisplayName("release 安全空操作：草稿删除/编辑换图不被未配置的 OSS 阻断")
    void releaseIsSafeNoOp() {
        assertThatCode(() -> adapter.release(7L, PublicId.random(), refs())).doesNotThrowAnyException();
    }
}
