package com.feige.v2.social.domain;

/** 评论状态。删除与举报折叠都是"可见性事实"，不删数据。 */
public enum CommentStatus {

    VISIBLE,
    DELETED,
    HIDDEN_BY_REPORT,
    POLICY_HIDDEN;

    public boolean visibleToReaders() {
        return this == VISIBLE;
    }

    public boolean canTransitionTo(CommentStatus target) {
        return switch (this) {
            case VISIBLE -> target == DELETED || target == HIDDEN_BY_REPORT || target == POLICY_HIDDEN;
            case HIDDEN_BY_REPORT -> target == VISIBLE || target == DELETED;
            case POLICY_HIDDEN -> target == DELETED;
            case DELETED -> false;
        };
    }
}
