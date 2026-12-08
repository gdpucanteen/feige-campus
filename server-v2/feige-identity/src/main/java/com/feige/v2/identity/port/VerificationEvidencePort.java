package com.feige.v2.identity.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** 私有材料的暂存、可信冻结、短期预览和物理清理。 */
public interface VerificationEvidencePort {

    /** 申请一次性上传位；返回的 {@code uploadUrl} 只允许存在 {@code uploadWindow} 时长。 */
    StagedEvidence stage(PublicId actorId, long schoolId, VerificationType type, Instant now, Duration uploadWindow);

    /** 对已登记的暂存槽续签。 */
    SignedEvidenceUrl reissueUpload(String evidenceRef, PublicId actorId, Instant now, Duration uploadWindow);

    /** 将 H5 请求字节送入暂存槽。 */
    default void putBytes(String evidenceRef, byte[] payload) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("认证材料存储不提供字节写入能力");
    }

    record FrozenEvidence(long byteSize, String detectedMime, String sha256, Instant verifiedAt) { }

    /** Returns only after the private immutable object contains the verified image bytes. */
    default FrozenEvidence freeze(String stagingRef, String sealedRef, Instant now) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("认证材料冻结能力未配置");
    }

    default void purge(String objectRef) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("认证材料清除能力未配置");
    }

    /** 仅供 ACL 判定通过后的读取使用；TTL 越短越好，管理端预览默认按分钟计。 */
    SignedEvidenceUrl signForRead(String evidenceRef, Instant now, Duration ttl);

    record StagedEvidence(String evidenceRef, String uploadUrl, Instant uploadExpiresAt) {

        public StagedEvidence {
            DomainGuard.requireText(evidenceRef, ErrorCode.INTERNAL_ERROR, "材料引用");
            Objects.requireNonNull(uploadExpiresAt, "uploadExpiresAt");
        }

        @Override
        public String toString() {
            return "StagedEvidence{uploadUrl=***, expiresAt="
                    + uploadExpiresAt + '}';
        }
    }

    record SignedEvidenceUrl(String evidenceRef, String url, Instant expiresAt) {

        public SignedEvidenceUrl {
            DomainGuard.requireText(evidenceRef, ErrorCode.INTERNAL_ERROR, "材料引用");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }

        @Override
        public String toString() {
            return "SignedEvidenceUrl{url=***, expiresAt=" + expiresAt + '}';
        }
    }
}
