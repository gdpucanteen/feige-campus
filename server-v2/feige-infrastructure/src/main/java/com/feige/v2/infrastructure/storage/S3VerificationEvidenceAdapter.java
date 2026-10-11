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

/**
 * {@link VerificationEvidencePort} 的对象存储实现（挂在 {@link S3BlobStorageAdapter} 上）。
 *
 * <p>端口 javadoc 的硬性顺序在对象层面落成三件事实：
 * <ul>
 *   <li><b>stage</b>：生成一次性引用 {@code verification/<校>/<学生>/<类型>/<UUID>}，返回的
 *       上传位是预签名 PUT（{@code uploadWindow} 内有效）；此时对象还不存在，签名过期未上传
 *       即自然作废；</li>
 *   <li><b>seal</b>：向 {@code <ref>.sealed} 写入封存标记（内容=封存人与时刻），标记存在后
 *       才允许 {@code signForRead}——"审核通过后再换图"被对象存储的不可覆盖性挡死；重复
 *       seal 幂等（标记已存在按成功处理）；</li>
 *   <li><b>signForRead</b>：必须已封存；ACL 版本取封存标记的 ETag——封存标记一旦变化
 *       （理论上的撤销重封），旧签名立即失效；已排程清除的材料拒绝签名；</li>
 *   <li><b>schedulePurge</b>：到期即刻物理删除（对象 + 两个标记）；未到期则把清除意图写入
 *       {@code <ref>.purge} 标记（可覆写，支持改期），物理回收由保留期扫描任务按标记执行——
 *       法律保留期内绝不误删。</li>
 * </ul>
 */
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
            throw ErrorCode.ACCESS_DENIED.of("材料已排程清除，拒绝重签上传 URL: " + evidenceRef);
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
            throw ErrorCode.ACCESS_DENIED.of("材料已排程清除，拒绝写入: " + evidenceRef);
        }
        storage.overwrite(evidenceRef, payload);
    }

    @Override
    public void seal(String evidenceRef, PublicId sealedBy, Instant now) {
        requireRef(evidenceRef);
        try {
            storage.put(sealMarkerOf(evidenceRef),
                    (sealedBy.value() + "@" + now).getBytes(StandardCharsets.UTF_8));
        } catch (BlobStorageGateway.StorageConflictException alreadySealed) {
            // 幂等：认证记录落库与材料封存在两个事务里，重试/并发触发的二次 seal 按成功处理
        }
    }

    @Override
    public SignedEvidenceUrl signForRead(String evidenceRef, Instant now, Duration ttl) {
        requireRef(evidenceRef);
        if (storage.exists(purgeMarkerOf(evidenceRef))) {
            throw ErrorCode.ACCESS_DENIED.of("材料已排程清除，拒绝签发读取 URL: " + evidenceRef);
        }
        if (!storage.exists(sealMarkerOf(evidenceRef))) {
            throw ErrorCode.CONFLICT.of("材料尚未封存，读取被拒绝: " + evidenceRef);
        }
        // ACL 版本 = 封存标记 ETag：标记变化（撤销重封）即旧签名全体失效
        String aclVersion = storage.stat(sealMarkerOf(evidenceRef))
                .map(BlobStorageGateway.MediaMetadata::etag).orElse("sealed");
        BlobStorageGateway.SignedUrl signed = storage.sign(evidenceRef, now.plus(ttl), aclVersion);
        return new SignedEvidenceUrl(evidenceRef, signed.url(), signed.expiresAt());
    }

    @Override
    public void schedulePurge(String evidenceRef, Instant purgeAt, String reason) {
        requireRef(evidenceRef);
        Objects.requireNonNull(purgeAt, "purgeAt");
        if (!purgeAt.isAfter(Instant.now())) {
            purgeNow(evidenceRef);
            return;
        }
        // 清除意图落盘（可覆写：改期/换理由），物理回收由保留期扫描按标记执行
        storage.overwrite(purgeMarkerOf(evidenceRef),
                (purgeAt + "|" + reason).getBytes(StandardCharsets.UTF_8));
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
