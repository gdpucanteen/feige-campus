package com.feige.v2.content.application;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.content.domain.ContentOutlet;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 单个正文出口的投影结果。
 *
 * <p>不变式（构造期强制）：{@code allowed == false} 时文本必须等于占位文案、作者标识必须为空。
 * 这样任何出口即使写错映射逻辑，也会在构造投影时抛错，而不是把正文字节发出去。
 */
public record OutletProjection(ContentOutlet outlet, boolean allowed, ErrorCode denial, String text,
                               PublicId exposedAuthorId, String authorHandle, long policyVersion) {

    public OutletProjection {
        if (outlet == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "出口未登记");
        }
        if (!allowed) {
            if (!AccessDecision.MASKED_EXCERPT.equals(text)) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED,
                        outlet + " 出口被拒绝却携带了非占位文本，已阻断输出");
            }
            if (exposedAuthorId != null || authorHandle != null) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED,
                        outlet + " 出口被拒绝却披露了作者标识，已阻断输出");
            }
        }
        if (text == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "出口文本不得为 null");
        }
    }

    public static OutletProjection project(ContentOutlet outlet, AccessDecision decision, String textIfAllowed,
                                           AuthorPresentation author, long policyVersion) {
        if (decision != null && decision.allowed()) {
            return new OutletProjection(outlet, true, null, textIfAllowed == null ? "" : textIfAllowed,
                    author == null ? null : author.exposedAuthorId(),
                    author == null ? null : author.handle(), policyVersion);
        }
        return new OutletProjection(outlet, false, decision == null ? ErrorCode.CONTENT_VISIBILITY_DENIED
                : decision.errorCodeOrDefault(), AccessDecision.MASKED_EXCERPT, null, null, policyVersion);
    }

    public ErrorCode denialOrNone() {
        return allowed ? null : denial;
    }
}
