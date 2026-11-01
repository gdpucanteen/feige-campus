package com.feige.v2.content.application;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * 对外的作者呈现结果。
 *
 * @param exposedAuthorId 公开标识：正常内容为真实作者 ID，匿名内容为稳定别名，无权读取时为 null
 * @param masked          是否已被脱敏（匿名内容或被策略拒绝）
 * @param verification    发布时固化的作者认证状态（无权读取时为 null）
 */
public record AuthorPresentation(PublicId exposedAuthorId, String handle, boolean masked,
                                 VerificationStatus verification, com.feige.v2.kernel.anon.AnonymousPersona persona,
                                 boolean anonymousAuthor) {

    /** 拒绝读取时连作者身份都不披露：被拒正文 + 作者署名一起返回会直接泄露"谁写了什么"。 */
    public static AuthorPresentation undisclosed() {
        return new AuthorPresentation(null, null, true, null, null, false);
    }

    public static AuthorPresentation of(PublicId exposedAuthorId, String handle, boolean masked,
                                        VerificationStatus verification) {
        return new AuthorPresentation(exposedAuthorId, handle, masked, verification, null, false);
    }

    /** 匿名 persona 口径（V138）：handle = persona 昵称，persona 随行下发；persona 不可得回落"认证用户"。 */
    public static AuthorPresentation ofPersona(PublicId exposedAuthorId,
                                               com.feige.v2.kernel.anon.AnonymousPersona persona,
                                               VerificationStatus verification) {
        return new AuthorPresentation(exposedAuthorId,
                persona == null ? MASKED : persona.alias(), true, verification, persona, true);
    }

    /** 匿名但 persona 不可得（能力未装配切片/存量旧行）时的展示名回落。 */
    private static final String MASKED = "认证用户";

    public boolean disclosesRealAuthor() {
        return !masked && exposedAuthorId != null;
    }
}
