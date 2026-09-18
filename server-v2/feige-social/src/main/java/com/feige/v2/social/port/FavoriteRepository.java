package com.feige.v2.social.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.FavoriteFolder;

/**
 * 收藏夹仓储端口。
 *
 * <p>读收藏夹条目时，实现方只负责取"该用户收藏了什么"，<b>不</b>负责判断"该用户能不能看这些内容"：
 * 后者由 {@code ContentSummaryQueryPort} 逐条完成，否则收藏夹会变成绕过认证闸门的清单出口。
 */
public interface FavoriteRepository {

    void insert(FavoriteFolder folder);

    void update(FavoriteFolder folder, long expectedLockVersion);

    Optional<FavoriteFolder> findById(PublicId folderId);

    List<FavoriteFolder> ownedBy(PublicId ownerId, long tenantId);

    /** 条目移动：把 FAVORITE 反应挂到目标收藏夹；重复移动是幂等的。 */
    boolean moveToFolder(PublicId reactionId, PublicId fromFolderId, PublicId toFolderId);

    void delete(PublicId folderId);
}
