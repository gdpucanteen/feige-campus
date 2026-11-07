package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.id.PublicId;

/**
 * 作者状态快照端口（commerce 侧，P0-5 留言三闸，2026-11-06）。
 *
 * <p>形状与 content 侧 {@code AuthorQueryPort.findAuthor} 同源——返回同一契约类型
 * {@link AuthorSnapshot}（含 active/mutedNow 写闸事实）。commerce 不依赖 content 模块，
 * 由 bootstrap 装配层把基础设施的同一实现桥过来（实例转发，不是复制查询）。
 *
 * <p>留言写闸用它做：账号停用拒言（{@code active()}）、禁言中拒言（{@code mutedNow}）——
 * 此前被禁言/停用账号可在商品页持续刷公开留言（审查 P0-5）。
 */
public interface AuthorStandingPort {

    /** 作者快照；账号不存在返回 empty（由调用方裁决 404/放行口径）。 */
    Optional<AuthorSnapshot> find(PublicId accountId);
}
