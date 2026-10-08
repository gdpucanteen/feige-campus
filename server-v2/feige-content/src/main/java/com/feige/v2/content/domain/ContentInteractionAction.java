package com.feige.v2.content.domain;

/**
 * 内容上的交互动作。所有动作都以"先能读"为前置条件：
 * 允许对被策略隐藏的内容点赞/收藏/举报，会让攻击者用副作用计数反推正文是否存在（oracle 泄漏）。
 */
public enum ContentInteractionAction {

    READ,
    COMMENT,
    REPLY,
    REPOST,
    LIKE,
    COLLECT,
    SHARE,
    REPORT,
    /** 投票（2026-10-06 投票机制重建）：与其它互动同以"先能读"为前置。 */
    VOTE,
    EDIT,
    MODERATE;

    public boolean authorOnly() {
        return this == EDIT;
    }

    public boolean moderationOnly() {
        return this == MODERATE;
    }
}
