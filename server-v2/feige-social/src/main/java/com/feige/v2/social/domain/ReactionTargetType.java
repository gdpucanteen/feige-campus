package com.feige.v2.social.domain;

/** 反应/收藏/举报的目标类型。内容侧只有 ID 引用，不复制内容事实。 */
public enum ReactionTargetType {

    CONTENT,
    COMMENT,
    USER
}
