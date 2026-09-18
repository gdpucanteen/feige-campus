package com.feige.v2.identity.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 证明材料端口：签名 URL 与对象存储 ACL 都在 infrastructure 落地，本接口只描述能力。
 *
 * <p>调用顺序是硬性的：{@code stage → seal}（提交后不可替换），读取必须先过
 * {@code EvidenceAccessRule} 再 {@link #signForRead}。签名 URL 本身就是bearer 凭证，
 * 因此所有返回值的 {@code toString()} 都做了掩码。
 */
public interface VerificationEvidencePort {

    /** 申请一次性上传位；返回的 {@code uploadUrl} 只允许存在 {@code uploadWindow} 时长。 */
    StagedEvidence stage(PublicId actorId, long schoolId, VerificationType type, Instant now, Duration uploadWindow);

    /** 封存：认证记录落库后调用，之后对象不可覆盖，防止"审核通过后再换图"。 */
    void seal(String evidenceRef, PublicId sealedBy, Instant now);

    /** 仅供 ACL 判定通过后的读取使用；TTL 越短越好，管理端预览默认按分钟计。 */
    SignedEvidenceUrl signForRead(String evidenceRef, Instant now, Duration ttl);

    /** 驳回/撤销后按保留周期排程清除（法律保留期内不得物理删除）。 */
    void schedulePurge(String evidenceRef, Instant purgeAt, String reason);

    record StagedEvidence(String evidenceRef, String uploadUrl, Instant uploadExpiresAt) {

        public StagedEvidence {
            DomainGuard.requireText(evidenceRef, ErrorCode.INTERNAL_ERROR, "材料引用");
            Objects.requireNonNull(uploadExpiresAt, "uploadExpiresAt");
        }

        @Override
        public String toString() {
            return "StagedEvidence{evidenceRef=" + evidenceRef + ", uploadUrl=***, expiresAt="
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
            return "SignedEvidenceUrl{evidenceRef=" + evidenceRef + ", url=***, expiresAt=" + expiresAt + '}';
        }
    }
}
