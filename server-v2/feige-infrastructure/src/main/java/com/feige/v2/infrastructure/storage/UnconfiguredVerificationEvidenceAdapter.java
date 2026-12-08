package com.feige.v2.infrastructure.storage;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link VerificationEvidencePort} 的**拒绝式**实现：当前环境没有接入对象存储时，
 * 认证材料的每一条读写路径都显式失败。
 *
 * <p>为什么不是"先落本地盘/内存 Map，等接了 OSS 再换"：学生认证材料是纠纷与合规核查的依据。
 * 假装受理成功会让申请人以为自己已提交、让审核队列出现空白工单，而这两者都不可事后补救——
 * 学生可能已经因此错过了选课窗口。宁可在提交那一刻返回 503 并说明能力未配置。
 *
 * <p>注册这个 Bean 的装配位置必须同时打印一条 WARN，避免"看起来已启用认证"的错觉。
 * 接入真实对象存储后，用带 {@code @Primary} 的真实适配器替换本类，并删除本类的注册。
 */
public final class UnconfiguredVerificationEvidenceAdapter implements VerificationEvidencePort {

    private static final Logger log = LoggerFactory.getLogger(UnconfiguredVerificationEvidenceAdapter.class);
    private static final String WHY = "学生认证材料需要对象存储（OSS/S3）与独立 ACL；当前环境未配置，"
            + "拒绝受理而不是静默降级，避免学生与审核员各看到一份不存在或一片空白的材料";

    static {
        log.warn("VerificationEvidencePort 使用拒绝式实现：学生认证材料上传/读取均返回 CAPABILITY_NOT_CONFIGURED。"
                + "接入对象存储后请替换为真实适配器。");
    }

    @Override
    public StagedEvidence stage(PublicId actorId, long schoolId, com.feige.v2.identity.domain.VerificationType type,
                                Instant now, Duration uploadWindow) {
        throw refuse("stage");
    }

    @Override
    public SignedEvidenceUrl reissueUpload(String evidenceRef, PublicId actorId, Instant now, Duration uploadWindow) {
        throw refuse("reissueUpload");
    }

    @Override
    public SignedEvidenceUrl signForRead(String evidenceRef, Instant now, Duration ttl) {
        throw refuse("signForRead");
    }

    private com.feige.v2.kernel.error.V2Exception refuse(String operation) {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of("认证材料存储不可用（" + operation + "）：" + WHY);
    }
}
