package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 钉住一条会让整套认证 E2E 被误读的事实：<b>默认装配里学生认证材料端口是拒绝式的</b>。
 *
 * <p>为什么要单独一条用例：W8 的 E2E 台架为了让 {@code VERIFIED_ONLY} 门槛跑到真进程，
 * 自带了一个对象存储替身（{@code V2E2EObjectStorageDouble}）。替身会把"自助认证可用"这个错觉
 * 一起带进阅读者的脑子——而线上恰恰不可用：两条自助认证方式（学生证 / 在读证明）都要上传材料，
 * 端口唯一的真实现每条方法都抛 {@code CAPABILITY_NOT_CONFIGURED}（对外 503），所以
 * {@code POST /api/v2/verifications} 恒失败、审核队列恒空、{@code VERIFIED} 认证态在 HTTP 面上到不了。
 *
 * <p>哪天有人接上真实 OSS，本用例必须变红，并提醒他同时更新
 * {@code docs/operations/V2-OPERATIONS.md} 里"自助认证未开放"一节和台架替身的说明。
 */
class V2EvidencePortFailClosedTest {

    @Test
    @DisplayName("默认装配给的就是拒绝式实现，且 stage/seal/signForRead 三条路径全部显式失败")
    void defaultAssemblyRefusesEvidenceUntilObjectStorageIsWired() {
        VerificationEvidencePort port = new V2IdentityConfiguration().verificationEvidencePort();

        assertThat(port).as("装配里的证据端口仍是 fail-closed 实现").isInstanceOf(
                com.feige.v2.infrastructure.storage.UnconfiguredVerificationEvidenceAdapter.class);

        Instant now = Instant.now();
        assertRefuses(() -> port.stage(PublicId.random(), 7301L, VerificationType.STUDENT_CARD, now,
                Duration.ofMinutes(10)));
        assertRefuses(() -> port.freeze("staging", "sealed", now));
        assertRefuses(() -> port.purge("staging"));
        assertRefuses(() -> port.signForRead("evidence/whatever", now, Duration.ofMinutes(5)));

        // 这两条是"接了 OSS 之前没有别条自助路"的依据：控制器只放行这两个类型，而它们都要上传材料。
        assertThat(VerificationType.STUDENT_CARD.requiresUploadedEvidence()).isTrue();
        assertThat(VerificationType.ENROLLMENT_PROOF.requiresUploadedEvidence()).isTrue();
    }

    private static void assertRefuses(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .as("未配置对象存储时必须显式失败，而不是静默受理")
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
    }
}
