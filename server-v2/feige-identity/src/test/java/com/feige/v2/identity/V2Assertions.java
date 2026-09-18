package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 断言"被拒绝"的唯一写法：错误码是对外契约，异常文案不是。
 *
 * <p>只断言异常类型会让"锁定了账号"和"令牌验签失败"混成同一个绿色用例，
 * 因此这里强制把 {@code ErrorCode} 一起写进断言。
 */
public final class V2Assertions {

    private V2Assertions() {
    }

    public static void assertRejected(ErrorCode expected, ThrowingCallable call) {
        assertThatExceptionOfType(V2Exception.class).isThrownBy(call).satisfies(error ->
                assertThat(error.errorCode())
                        .as("期望错误码 %s，实际 %s（%s）", expected, error.errorCode(), error.detail())
                        .isEqualTo(expected));
    }

    /** 需要锁定"拒绝发生在哪一层"时使用：错误码相同的分支靠 detail 区分。 */
    public static void assertRejectedWithDetail(ErrorCode expected, String detailFragment, ThrowingCallable call) {
        assertThatExceptionOfType(V2Exception.class).isThrownBy(call).satisfies(error -> {
            assertThat(error.errorCode())
                    .as("期望错误码 %s，实际 %s（%s）", expected, error.errorCode(), error.detail())
                    .isEqualTo(expected);
            assertThat(error.detail()).as("拒绝原因应落在 %s", detailFragment).contains(detailFragment);
        });
    }
}
