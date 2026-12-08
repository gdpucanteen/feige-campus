package com.feige.v2.bootstrap.e2e;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 台架用的<b>对象存储替身</b>，只为把学生认证这条路打通到 HTTP 层。
 *
 * <p>为什么需要它：装配里 {@code VerificationEvidencePort} 的唯一实现是
 * {@code UnconfiguredVerificationEvidenceAdapter}（对象存储未接入，任何调用显式 503），
 * 而两条自助认证方式（学生证 / 在读证明）都 {@code requiresUploadedEvidence()} —— 于是
 * {@code POST /api/v2/verifications} 在真环境里恒 503，管理端审核队列永远空，
 * {@code VERIFIED_ONLY} 这条产品门槛在 HTTP 面上<b>零真进程证据</b>（就是 §39 登记的 W8-E2E-P0-6）。
 *
 * <p>替身的边界划得很窄：只替"材料落到 OSS"这一件事（stage 给一个一次性引用 + 假上传 URL，
 * seal/signForRead 记录状态），加密、幂等、乐观锁、审计、状态机、访问策略、缓存分桶
 * 一律走真身。生产代码里那个拒绝式实现由 {@code V2EvidencePortFailClosedTest} 单独钉住，
 * 所以本类的存在不会让"线上能自助认证"这个错觉进文档。
 *
 * <p>注册方式刻意写进 {@code @SpringBootTest(classes = …)}：嵌套 {@code @TestConfiguration}
 * 在抽象父类里能否被子类自动捡走是 Spring Boot 的实现细节，不拿测试的成立去赌它。
 */
@TestConfiguration
public class V2E2EObjectStorageDouble {

    @Bean
    @Primary
    VerificationEvidencePort e2eObjectStorageDouble() {
        return new InMemoryEvidence();
    }

    /** 内存实现：evidenceRef → 封存状态。进程内可见，跨用例共享（每所学校的记录本来就各不相同）。 */
    static final class InMemoryEvidence implements VerificationEvidencePort {

        final Map<Long, Runnable> afterStage = new ConcurrentHashMap<>();
        private final Map<String, byte[]> images = new ConcurrentHashMap<>();
        @Override public void putBytes(String key, byte[] payload) {
            if (!stagedUntil.containsKey(key)) throw ErrorCode.CONFLICT.of("材料槽不存在");
            images.put(key, payload.clone());
        }
        @Override public FrozenEvidence freeze(String staging, String destination, Instant now) {
            byte[] image = images.get(staging);
            if (image == null) throw ErrorCode.CONFLICT.of("材料尚未上传");
            byte[] previous = images.putIfAbsent(destination, image.clone());
            if (previous != null && !java.util.Arrays.equals(previous, image)) throw ErrorCode.CONFLICT.of("材料已经冻结");
            sealedAt.put(destination, now);
            try {
                return new FrozenEvidence(image.length, "image/png", java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(image)), now);
            } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
        }
        @Override public void purge(String key) {
            stagedUntil.remove(key);
            sealedAt.remove(key);
            images.remove(key);
        }
        private final Map<String, Instant> sealedAt = new ConcurrentHashMap<>();
        private final Map<String, Instant> stagedUntil = new ConcurrentHashMap<>();

        @Override
        public StagedEvidence stage(PublicId actorId, long schoolId, VerificationType type, Instant now,
                                    Duration uploadWindow) {
            if (uploadWindow == null || uploadWindow.isZero() || uploadWindow.isNegative()) {
                throw ErrorCode.VALIDATION_FAILED.of("上传窗口必须为正（策略配置漂移？）");
            }
            String ref = "e2e-evidence/" + schoolId + "/" + actorId.value() + "/" + PublicId.random().value();
            stagedUntil.put(ref, now.plus(uploadWindow));
            var hook = afterStage.remove(schoolId);
            if (hook != null) hook.run();
            return new StagedEvidence(ref, "https://e2e.invalid/upload/" + ref, now.plus(uploadWindow));
        }

        @Override
        public SignedEvidenceUrl reissueUpload(String evidenceRef, PublicId actorId, Instant now,
                                               Duration uploadWindow) {
            if (uploadWindow == null || uploadWindow.isZero() || uploadWindow.isNegative()) {
                throw ErrorCode.VALIDATION_FAILED.of("上传窗口必须为正（策略配置漂移？）");
            }
            if (!stagedUntil.containsKey(evidenceRef)) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("未 stage 过的材料引用: " + evidenceRef);
            }
            return new SignedEvidenceUrl(evidenceRef, "https://e2e.invalid/upload/" + evidenceRef,
                    now.plus(uploadWindow));
        }

        @Override
        public SignedEvidenceUrl signForRead(String evidenceRef, Instant now, Duration ttl) {
            if (!sealedAt.containsKey(evidenceRef)) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("材料尚未封存: " + evidenceRef);
            }
            return new SignedEvidenceUrl(evidenceRef, "https://e2e.invalid/read/" + evidenceRef, now.plus(ttl));
        }

    }
}
