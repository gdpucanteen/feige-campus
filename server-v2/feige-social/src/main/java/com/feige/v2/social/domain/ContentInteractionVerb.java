package com.feige.v2.social.domain;

/**
 * 社交侧对内容的交互动词。
 *
 * <p>社交上下文只认识"内容 ID + 动词"，不认识内容聚合：跨上下文只经端口协作（架构门禁
 * contextsStayIsolated）。判定实现在 feige-content 的 ContentAccessPolicy，由 infrastructure
 * 适配成 {@code ContentAccessQueryPort} 的实现，保证两侧不会各写一套规则。
 */
public enum ContentInteractionVerb {

    READ,
    COMMENT,
    REPLY,
    REACT,
    COLLECT,
    REPOST,
    SHARE,
    REPORT
}
