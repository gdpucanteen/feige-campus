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

    /**
     * 批量解析展示名（读取路径的 N+1 收口，评论列表/楼中楼预览用）：
     * 返回的 Map 只含"按账号 ID 读到行"的作者——注销/读不到的账号不进 Map，
     * 由调用方按自己的缺席口径兜底（评论面为 authorId 前 8 位占位）。
     *
     * <p>default 空 Map = 未实现批量能力的替身（测试切片）零感知；生产实现必须提供，
     * 否则评论列表每条实名评论一次单查，整页退化成 N+1。
     */
    default java.util.Map<PublicId, String> handlesOf(java.util.Collection<PublicId> actorIds) {
        return java.util.Map.of();
    }

    /** 匿名评论/发帖使用的稳定别名：按 (用户, 学校) 稳定，服务端生成，客户端不可自选。 */
    PublicId pseudonymFor(PublicId actorId, long schoolId);

    /**
     * 帖内作用域稳定别名（G6 防跨帖关联，V138）：按 (用户, 学校, 作用域=contentId) 稳定——
     * 同一用户跨帖得到不同别名，任何人比对接口返回的 authorId 无法跨帖锁定同一匿名者。
     * default 退化为 (用户, 学校) 别名，仅为存量测试替身兜底；生产实现必须真正掺入 scopeId。
     */
    default PublicId pseudonymForScope(PublicId actorId, long schoolId, PublicId scopeId) {
        return pseudonymFor(actorId, schoolId);
    }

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
