package com.feige.v2.infrastructure.storage;

import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.kernel.id.PublicId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link MediaAccessPort} 的**拒绝式**实现：媒体上下文（Task 10）与对象存储都未接入时的
 * fail-closed。照 {@code UnconfiguredVerificationEvidenceAdapter}：主路径显式返回
 * {@code CAPABILITY_NOT_CONFIGURED}(10_008)。
 *
 * <p>为什么不是"放行引用、只跳过签名"：签名 URL 只在决策放行后签发（端口 javadoc 的
 * 硬约束），而"可用性校验 + 配额占用"是媒体上下文的事实写入。两边都假装成功的话，
 * 内容会携带从未被验收过的媒体引用发布出去，封面图片成为被策略隐藏正文的重现通道。
 *
 * <p>{@link #release} 是唯一的例外（照 {@code schedulePurge} 先例）：配额从未被占用
 * （{@link #requireUsable} 恒抛），释放是安全空操作，不需要为它阻断草稿删除/编辑换图。
 *
 * <p><b>待接真媒体上下文 + OSS</b>：实现真实适配器（requireUsable 查 {@code media_object}
 * 的归属/魔数/隔离区状态并占用配额；signFor 在 {@code decision.allowed()} 后向 OSS 签
 * 短时效 URL，无权时返回空列表——连封面都不出现），装配处用带 {@code @Primary} 的真实现
 * 替换本类。启用方式：配置 OSS 凭证并在装配中按开关选择真实现（如 {@code FEIGE_V2_MEDIA=oss}）。
 */
public final class UnconfiguredMediaAccessAdapter implements MediaAccessPort {

    private static final Logger log = LoggerFactory.getLogger(UnconfiguredMediaAccessAdapter.class);
    private static final String WHY = "媒体可用性校验/配额/签名 URL 需要媒体上下文与对象存储（OSS/S3）；"
            + "当前环境未配置，拒绝受理而不是放行未经验收的媒体引用";

    static {
        log.warn("MediaAccessPort 使用拒绝式实现：requireUsable/signFor 返回 CAPABILITY_NOT_CONFIGURED。"
                + "接入媒体上下文与对象存储后请替换为真实适配器。");
    }

    @Override
    public List<MediaRef> requireAttachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds) {
        throw refuse("requireAttachableImages");
    }

    @Override
    public void requireUsable(long tenantId, PublicId actorId, List<MediaRef> refs) {
        throw refuse("requireUsable");
    }

    @Override
    public void release(long tenantId, PublicId actorId, List<MediaRef> refs) {
        // 配额从未被占用，释放是安全空操作；为它阻断草稿删除反而放大故障面。
        log.warn("跳过媒体配额释放（对象存储未配置，无占用可释放）: tenantId={}, refs={}",
                tenantId, refs.size());
    }

    /**
     * 内容删除的媒体退休级联：与 {@link #release} 同理留痕跳过，不抛错。
     *
     * <p>为什么不是拒绝：媒体上下文未接入时内容根本带不上媒体（{@link #requireAttachableImages}
     * 恒抛），走到这里只可能是历史行；为一条"字节什么时候进回收期"的收尾动作把用户删帖整笔
     * 阻断，故障面远大于收益。<b>但绝不谎报已回收</b>——日志点明"未执行"，媒体仍在原位。
     */
    @Override
    public void retireAfterContentDeletion(long tenantId, PublicId contentId, List<MediaRef> refs) {
        log.warn("跳过媒体退休级联（媒体上下文未配置，字节仍在原位）: tenantId={}, contentId={}, refs={}",
                tenantId, contentId, refs.size());
    }

    @Override
    public List<SignedMedia> signFor(List<MediaRef> refs, AccessDecision decision) {
        throw refuse("signFor");
    }

    private com.feige.v2.kernel.error.V2Exception refuse(String operation) {
        return com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED
                .of("媒体访问不可用（" + operation + "）：" + WHY);
    }
}
