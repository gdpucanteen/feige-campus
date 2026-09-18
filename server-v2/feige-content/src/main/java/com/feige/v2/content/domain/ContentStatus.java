package com.feige.v2.content.domain;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 内容状态机。删除是软删事实（保留 id 与审计链），因此 DELETED 是终态：
 * 任何"复活"都必须作为新引用记录，避免旧链接指向被清理后再写入的不同正文。
 */
public enum ContentStatus {

    DRAFT,
    UNDER_REVIEW,
    PUBLISHED,
    HIDDEN,
    DELETED,
    ARCHIVED;

    public boolean canTransitionTo(ContentStatus target) {
        return switch (this) {
            case DRAFT -> target == UNDER_REVIEW || target == PUBLISHED || target == ARCHIVED || target == DELETED;
            case UNDER_REVIEW -> target == PUBLISHED || target == DRAFT || target == HIDDEN
                    || target == ARCHIVED || target == DELETED;
            case PUBLISHED -> target == UNDER_REVIEW || target == HIDDEN || target == ARCHIVED || target == DELETED;
            case HIDDEN -> target == PUBLISHED || target == UNDER_REVIEW || target == ARCHIVED || target == DELETED;
            // 归档件允许作者二次编辑后重新提交，但不允许直接回到公开态。
            case ARCHIVED -> target == DRAFT || target == DELETED;
            case DELETED -> false;
        };
    }

    /** 非法迁移必须抛出稳定错误码，方便前端区分"重试可成功"与"必须换状态源"。 */
    public ContentStatus requireCanTransitionTo(ContentStatus target) {
        if (!canTransitionTo(target)) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of(
                    "内容状态不允许从 " + this + " 迁移到 " + target);
        }
        return target;
    }

    /** 面向普通读者的公开可读态；UNDER_REVIEW/HIDDEN/ARCHIVED 只对作者与审核视角可见。 */
    public boolean published() {
        return this == PUBLISHED;
    }

    public boolean deleted() {
        return this == DELETED;
    }

    public boolean authorEditable() {
        return this == DRAFT || this == UNDER_REVIEW || this == PUBLISHED || this == ARCHIVED || this == HIDDEN;
    }

    public boolean indexable() {
        return this == PUBLISHED;
    }
}
