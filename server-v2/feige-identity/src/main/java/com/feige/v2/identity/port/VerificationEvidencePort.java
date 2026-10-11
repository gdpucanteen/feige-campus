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

    /**
     * 为<b>已存在</b>的材料引用重签上传位（PENDING 认证的"补传"入口）。
     *
     * <p>与 {@link #stage} 的区别：不生成新引用——认证记录落库时已经固定了 {@code evidenceRef}，
     * 重签必须指向同一对象，否则审核侧读到的还是旧引用。旧的上传 URL 不召回：预签名本身
     * 有过期时刻，到点自然失效；新旧 URL 并存期内两者写同一个对象 key，后传覆盖先传，
     * 封存标记（{@code seal}，申请时已写）不受影响，读取侧的 ACL 判定不变。
     */
    SignedEvidenceUrl reissueUpload(String evidenceRef, PublicId actorId, Instant now, Duration uploadWindow);

    /**
     * 同源代理写入：把客户端字节直接写进既有 {@code evidenceRef} 对象。
     *
     * <p>为浏览器端（H5）准备：页面 CSP（{@code connect-src 'self'}）拦掉对对象存储预签名地址的
     * 直传 PUT，改由服务端经同源 {@code /api/v2} 代写。语义与直传一致：允许覆盖（补传写同一 key），
     * 已排程清除的引用拒绝写入；{@code seal} 标记是独立对象，不受影响。
     *
     * <p>默认拒绝（fail-closed）：未装配对象存储的实现不提供该能力。
     */
    default void putBytes(String evidenceRef, byte[] payload) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("认证材料存储不提供字节写入能力");
    }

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
