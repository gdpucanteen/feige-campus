package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.id.PublicId;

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
}
