package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 仓储层的错误码断言：与 {@code db.identity} 测试里的 {@code V2Rejections} 同一套规则——
 * 错误码是对外契约，异常文案不是，所以两者都要锁住（文案里必须出现聚合名与 ID/索引）。
 * 包私有类跨包不可见，照既定先例复制十行而不是改别人负责的边界。
 */
final class ContentRejections {

    private ContentRejections() {
    }

    static void assertRejected(ErrorCode expected, String detailFragment, ThrowingCallable call) {
        assertThatExceptionOfType(V2Exception.class).isThrownBy(call).satisfies(error -> {
            assertThat(error.errorCode())
                    .as("期望错误码 %s，实际 %s（%s）", expected, error.errorCode(), error.detail())
                    .isEqualTo(expected);
            assertThat(error.detail()).as("拒绝原因应落在 %s", detailFragment).contains(detailFragment);
        });
    }
}
