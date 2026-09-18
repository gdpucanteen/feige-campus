package com.feige.v2.content.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.id.PublicId;

/**
 * 作者信息查询端口（身份上下文）。
 *
 * <p>内容聚合只保存写入时的 {@code ContentVisibilitySnapshot}；本端口用于<b>写入时</b>取事实，
 * 读取路径不得用它反推作者当前状态，否则作者掉认证会让历史内容的可见性口径漂移。
 */
public interface AuthorQueryPort {

    Optional<AuthorSnapshot> findAuthor(PublicId authorId);

    /**
     * 匿名发布使用的稳定别名：按 (用户, 学校) 稳定，重复调用结果一致。
     * 必须由服务端生成，客户端不得自选（防冒充）。
     */
    PublicId pseudonymFor(PublicId authorId, long schoolId);

    /** 关系查询：FRIENDS_ONLY 内容的判定输入，服务端事实。 */
    boolean connected(PublicId left, PublicId right);

    default List<AuthorSnapshot> findAuthors(List<PublicId> authorIds) {
        return authorIds.stream().map(this::findAuthor).flatMap(Optional::stream).toList();
    }
}
