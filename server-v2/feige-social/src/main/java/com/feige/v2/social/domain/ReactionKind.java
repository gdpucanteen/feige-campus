package com.feige.v2.social.domain;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 反应类型（事实表的一行 = 一个 actor 对一个 target 的一种反应）。
 *
 * <p>收藏/转发会驱动下游（收藏夹、转发流），因此与纯计数型的"感谢"区分：
 * 只有 {@link #requiresFolder()} 的反应才允许携带 folderId。
 */
public enum ReactionKind {

    LIKE(true, false),
    THANKS(true, false),
    FAVORITE(false, true),
    REPOST(false, false),
    /** 举报不是"反应"，但同样是幂等事实：同一人对同一目标只能有效举报一次。 */
    REPORT(false, false);

    private final boolean publicCountable;
    private final boolean folderScoped;

    ReactionKind(boolean publicCountable, boolean folderScoped) {
        this.publicCountable = publicCountable;
        this.folderScoped = folderScoped;
    }

    /** 是否计入公开计数：收藏/转发是私人行为，不应污染"多少人点赞"。 */
    public boolean publicCountable() {
        return publicCountable;
    }

    public boolean requiresFolder() {
        return folderScoped;
    }

    public void requireFolderConsistency(boolean hasFolder) {
        if (folderScoped != hasFolder) {
            throw ErrorCode.VALIDATION_FAILED.of(this + " 与收藏夹参数不匹配");
        }
    }
}
