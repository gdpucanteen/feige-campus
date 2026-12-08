package com.feige.v2.infrastructure.storage;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.BlobStorageGateway;

/** 仅允许已核验的独立私有快照进入审核预览。 */
public final class S3VerificationEvidenceAdapter implements VerificationEvidencePort {

    private final S3BlobStorageAdapter storage;

    public S3VerificationEvidenceAdapter(S3BlobStorageAdapter storage) {
        this.storage = Objects.requireNonNull(storage, "storage");
    }

    @Override
    public StagedEvidence stage(PublicId actorId, long schoolId, VerificationType type,
                                Instant now, Duration uploadWindow) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(type, "type");
        if (uploadWindow == null || uploadWindow.isZero() || uploadWindow.isNegative()) {
            throw new IllegalArgumentException("上传窗口必须为正");
        }
        String evidenceRef = "verification/" + schoolId + "/" + actorId.value() + "/"
                + type.name().toLowerCase(java.util.Locale.ROOT) + "/" + java.util.UUID.randomUUID();
        Instant expiresAt = now.plus(uploadWindow);
        BlobStorageGateway.SignedUrl upload = storage.signPut(evidenceRef, expiresAt);
        return new StagedEvidence(evidenceRef, upload.url(), expiresAt);
    }

    /**
     * 为既有引用重签上传位：指向<b>同一个</b>对象 key（认证记录落库时已固定 {@code evidenceRef}，
     * 换新引用会让审核侧读到旧对象），过期时刻顺延一个上传窗口。旧 URL 不召回——预签名自带过期，
     * 并存期内写的是同一 key；已排程清除的材料拒绝重签（重签不能成为绕过清除的通道）。
     */
    @Override
    public SignedEvidenceUrl reissueUpload(String evidenceRef, PublicId actorId, Instant now, Duration uploadWindow) {
        requireRef(evidenceRef);
        if (uploadWindow == null || uploadWindow.isZero() || uploadWindow.isNegative()) {
            throw new IllegalArgumentException("上传窗口必须为正");
        }
        if (storage.exists(purgeMarkerOf(evidenceRef))) {
            throw ErrorCode.ACCESS_DENIED.of("材料已排程清除，拒绝重签上传 URL");
        }
        Instant expiresAt = now.plus(uploadWindow);
        BlobStorageGateway.SignedUrl upload = storage.signPut(evidenceRef, expiresAt);
        return new SignedEvidenceUrl(evidenceRef, upload.url(), expiresAt);
    }

    /**
     * 同源代理写入（H5）：把字节写进既有 evidenceRef 对象。
     *
     * <p>用 {@code overwrite}（不带 if-none-match）而不是 {@code put}：直传的预签名 PUT 允许覆盖，
     * "补传写同一 key、后传覆盖先传"是端口既定语义；{@code put} 的内容寻址不可覆盖会把补传挡死。
     * 已排程清除的引用拒绝写入，与 {@code reissueUpload} 一致，杜绝绕过清除。
     */
    @Override
    public void putBytes(String evidenceRef, byte[] payload) {
        requireRef(evidenceRef);
        if (payload == null || payload.length == 0) {
            throw ErrorCode.VALIDATION_FAILED.of("材料内容为空");
        }
        if (storage.exists(purgeMarkerOf(evidenceRef))) {
            throw ErrorCode.ACCESS_DENIED.of("材料已排程清除，拒绝写入");
        }
        storage.overwrite(evidenceRef, payload);
    }

    @Override
    public FrozenEvidence freeze(String stagingRef, String sealedRef, Instant now) {
        requireRef(stagingRef);
        requireRef(sealedRef);
        if (stagingRef.equals(sealedRef)) throw new IllegalArgumentException("distinct evidence keys required");
        int limit = com.feige.v2.identity.application.StudentVerificationApplicationService.MAX_PROXIED_EVIDENCE_BYTES;
        var metadata = storage.stat(stagingRef).orElseThrow(() -> ErrorCode.CONFLICT.of("尚未收到图片"));
        if (metadata.byteSize() < 1 || metadata.byteSize() > limit) {
            throw ErrorCode.VALIDATION_FAILED.of("认证材料尺寸不符合要求");
        }
        byte[] bytes;
        try {
            bytes = storage.readAll(stagingRef, limit);
        } catch (com.feige.v2.infrastructure.http.HttpTransport.ResponseLimitExceeded oversized) {
            throw ErrorCode.VALIDATION_FAILED.of("认证材料超过上传限制");
        }
        String mime = VerificationImage.inspect(bytes);
        String digest = VerificationImage.digest(bytes);
        try {
            storage.put(sealedRef, bytes, mime);
        } catch (BlobStorageGateway.StorageConflictException existing) {
            var frozen = storage.stat(sealedRef).orElseThrow(() -> ErrorCode.CONFLICT.of("请重试材料确认"));
            if (frozen.byteSize() != bytes.length || !mime.equals(frozen.contentType())
                    || !digest.equals(VerificationImage.digest(storage.readAll(sealedRef, limit)))) {
                throw ErrorCode.CONFLICT.of("材料槽已冻结其他内容，请新建材料版本");
            }
        }
        return new FrozenEvidence(bytes.length, mime, digest, now);
    }

    @Override
    public void purge(String objectRef) {
        purgeNow(objectRef);
    }

    @Override
    public SignedEvidenceUrl signForRead(String evidenceRef, Instant now, Duration ttl) {
        requireRef(evidenceRef);
        if (!evidenceRef.startsWith("verification-sealed/") || !storage.exists(evidenceRef)) {
            throw ErrorCode.CONFLICT.of("冻结材料不存在");
        }
        BlobStorageGateway.SignedUrl signed = storage.sign(evidenceRef, now.plus(ttl), "frozen");
        return new SignedEvidenceUrl(evidenceRef, signed.url(), signed.expiresAt());
    }

    /** 到期材料的物理回收：对象与 seal/purge 标记一起删除。保留期扫描任务可直接调用。 */
    public void purgeNow(String evidenceRef) {
        requireRef(evidenceRef);
        storage.delete(evidenceRef);
        storage.delete(sealMarkerOf(evidenceRef));
        storage.delete(purgeMarkerOf(evidenceRef));
    }

    private static void requireRef(String evidenceRef) {
        if (evidenceRef == null || evidenceRef.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("材料引用不能为空");
        }
    }

    private static String sealMarkerOf(String evidenceRef) {
        return evidenceRef + ".sealed";
    }

    private static String purgeMarkerOf(String evidenceRef) {
        return evidenceRef + ".purge";
    }
}
