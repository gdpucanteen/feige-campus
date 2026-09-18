package com.feige.v2.contracts.access;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 访问策略判定结果。所有出口（详情、列表、搜索、ES、缓存、分享、通知、WS、AI、评论）
 * 必须返回同一结构，避免出现"某条出口忘了过滤"的旁路。
 *
 * @param maskAuthor 是否用匿名/认证快照替换真实作者信息
 * @param excerpt    被拒绝时允许展示的占位文案；{@code null} 表示连摘要都不得出现
 */
public record AccessDecision(boolean allowed, ErrorCode denial, boolean maskAuthor, String excerpt) {

    public static final String MASKED_EXCERPT = "[内容因学生认证策略不可见]";

    public static AccessDecision allow() {
        return new AccessDecision(true, null, false, null);
    }

    public static AccessDecision allowWithMask() {
        return new AccessDecision(true, null, true, null);
    }

    public static AccessDecision deny(ErrorCode code) {
        return new AccessDecision(false, code, true, MASKED_EXCERPT);
    }

    public ErrorCode errorCodeOrDefault() {
        return denial == null ? ErrorCode.CONTENT_VISIBILITY_DENIED : denial;
    }
}
