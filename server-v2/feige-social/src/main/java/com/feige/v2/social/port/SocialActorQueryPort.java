package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 社交侧的账号事实查询端口（身份上下文）。
 *
 * <p>评论/私信写入时用它取<b>当时</b>的认证状态并固化，读取路径不得再用它反推作者现在的状态，
 * 否则作者掉认证会让历史评论的可见性口径漂移。
 */
public interface SocialActorQueryPort {

    Optional<AuthorSnapshot> findActor(PublicId actorId);

    /** 匿名评论/发帖使用的稳定别名：按 (用户, 学校) 稳定，服务端生成，客户端不可自选。 */
    PublicId pseudonymFor(PublicId actorId, long schoolId);

    /** 被封禁/注销的账号不能继续产生社交事实。 */
    default boolean active(PublicId actorId) {
        return findActor(actorId).map(AuthorSnapshot::active).orElse(false);
    }

    /**
     * 按昵称前缀搜索同校 ACTIVE 账号（新消息选人）：排除 {@code excludeId}（调用方本人），
     * (display_name, id) 键集升序分页；cursor 由实现方编码（编码"昵称+ID"复合键的不透明串）。
     * 前缀匹配按字符前缀（LIKE 转义后），仅 ACTIVE、归属 {@code tenantId} 的账号参与。
     */
    default CursorPage<AuthorSnapshot> searchByDisplayName(long tenantId, String prefix, PublicId excludeId,
                                                           String cursor, int limit) {
        throw new UnsupportedOperationException("该实现未提供用户目录搜索");
    }
}
