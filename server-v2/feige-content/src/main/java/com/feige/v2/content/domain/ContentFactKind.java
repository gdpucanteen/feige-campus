package com.feige.v2.content.domain;

/**
 * 内容侧事实类型。计数口径写进枚举而不是散落在 SQL 里，避免出现"列表显示点赞数与详情不一致"。
 */
public enum ContentFactKind {

    VIEW(true),
    LIKE(true),
    COLLECT(true),
    REPOST(true),
    COMMENT(true),
    /** 被策略拒绝的读取留痕：用于发现绕过尝试，不参与任何计数。 */
    DENIED_READ(false),
    SHARE(true);

    private final boolean countsTowardTally;

    ContentFactKind(boolean countsTowardTally) {
        this.countsTowardTally = countsTowardTally;
    }

    public boolean countsTowardTally() {
        return countsTowardTally;
    }
}
