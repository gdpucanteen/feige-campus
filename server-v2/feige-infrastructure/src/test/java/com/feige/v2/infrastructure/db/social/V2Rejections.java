// 与 db.identity 测试包的同名助手同一套实现（那边是包私有不外发）：跨包复制好过改别人负责的文件。
package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 仓储层的错误码断言：与 {@code feige-identity} 测试里的同名助手同一套规则——
 * 错误码是对外契约，异常文案不是，所以两者都要锁住（文案里必须出现聚合名与 ID）。
 *
 * <p>放在基础设施测试包里是因为 {@code feige-identity} 的 test-jar 不外发：
 * 跨模块复制十行断言，好过为了一个助手改动别人负责的 pom。
 */
final class V2Rejections {

    private V2Rejections() {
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
